package dev.omalauncher.search

import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.theme.Style

sealed interface PromptTarget {
    data object Drawer : PromptTarget
    data object Background : PromptTarget
}

enum class InputModeKind(
    val token: Char,
) : PromptTarget {
    AGENT('@'),
    TERMINAL('>'),
    ACTION('/'),
    FILES('#'),
    CALCULATOR('='),
    SETTINGS(':'),
    SCENARIO('!'),
    ;

    companion object {
        fun fromToken(c: Char): InputModeKind? = entries.firstOrNull { it.token == c }
    }
}

data class ParsedInput(
    val mode: InputModeKind?,
    val body: String,
    val escaped: Boolean,
    val raw: String,
)

object InputModeParser {
    fun parseLeadingToken(raw: String): ParsedInput {
        if (raw.isEmpty()) return ParsedInput(null, "", escaped = false, raw = raw)
        if (raw[0] == '\\') {
            val next = raw.getOrNull(1)
            if (next != null && (InputModeKind.fromToken(next) != null || next == '\\')) {
                return ParsedInput(null, raw.substring(1), escaped = true, raw = raw)
            }
            return ParsedInput(null, raw, escaped = false, raw = raw)
        }
        val mode = InputModeKind.fromToken(raw[0])
        return if (mode != null) {
            ParsedInput(mode, raw.substring(1).trimStart(), escaped = false, raw = raw)
        } else {
            ParsedInput(null, raw, escaped = false, raw = raw)
        }
    }

    fun detectTypedPrefix(
        previous: String,
        updated: String,
        currentMode: InputModeKind?,
        pasted: Boolean = updated.length - previous.length > 1,
    ): Pair<InputModeKind?, String> {
        if (currentMode != null || pasted) return currentMode to updated
        if (previous.isEmpty() && updated.length == 1) {
            val mode = InputModeKind.fromToken(updated[0])
            if (mode != null) return mode to ""
        }
        return null to updated
    }

    fun effectiveQuery(
        text: String,
        mode: InputModeKind?,
    ): String {
        if (mode != null) return text.trim()
        return parseLeadingToken(text).body.trim()
    }
}

enum class SubmitOutcome {
    HANDLED_BY_DRAWER,
    HANDLED_BY_MODE,
    SEND_TO_AGENT,
    BLOCKED_EXPLICIT_ONLY,
    NOTHING,
}

data class PendingConfirmedJob(
    val jobId: String,
    val digest: String,
    val displayText: String,
)

class PromptSubmitController {
    private data class InFlightJob(
        val confirmed: PendingConfirmedJob,
        val generation: Long,
        val startJob: (JobSpec) -> Unit,
        val onClear: () -> Unit,
    )

    var pendingConfirmedJob: PendingConfirmedJob? = null
        private set

    val hasInFlightJob: Boolean get() = inFlightJob != null

    private var inFlightJob: InFlightJob? = null
    private var generation: Long = 0L

    fun confirmJob(
        jobId: String,
        digest: String,
        displayText: String,
    ): PendingConfirmedJob {
        generation++
        inFlightJob = null
        return PendingConfirmedJob(jobId, digest, displayText).also { pendingConfirmedJob = it }
    }

    fun clear() {
        generation++
        pendingConfirmedJob = null
        inFlightJob = null
    }

    fun submit(
        prompt: String,
        isLinuxReady: () -> Boolean,
        findJob: (String) -> JobEntry?,
        digestOf: (JobSpec) -> String,
        whenLinux: (() -> Unit) -> Unit,
        startJob: (JobSpec) -> Unit,
        startGenericAgent: (String) -> Unit,
        onClear: () -> Unit,
    ) = submit(
        prompt = prompt,
        isLinuxReady = isLinuxReady,
        findJob = findJob,
        digestOf = digestOf,
        whenLinux = { onReady, _ -> whenLinux(onReady) },
        startJob = startJob,
        startGenericAgent = {
            startGenericAgent(it)
            true
        },
        onClear = onClear,
    )

    fun submit(
        prompt: String,
        isLinuxReady: () -> Boolean,
        findJob: (String) -> JobEntry?,
        digestOf: (JobSpec) -> String,
        whenLinux: (onReady: () -> Unit, onCancelled: () -> Unit) -> Unit,
        startJob: (JobSpec) -> Unit,
        startGenericAgent: (String) -> Boolean,
        onClear: () -> Unit,
    ) {
        val p = prompt.trim()
        if (p.isEmpty()) return
        val activeInFlight = inFlightJob
        if (activeInFlight != null) {
            if (activeInFlight.confirmed.displayText != p) {
                clear()
                return
            }
            if (isLinuxReady()) {
                val reqGen = activeInFlight.generation
                inFlightJob = null
                val entry = findJob(activeInFlight.confirmed.jobId)
                if (entry != null && entry.approved && !entry.paused && digestOf(entry.spec) == activeInFlight.confirmed.digest) {
                    activeInFlight.startJob(entry.spec)
                }
                if (generation == reqGen) activeInFlight.onClear()
            }
            return
        }
        val confirmed = pendingConfirmedJob
        if (confirmed != null) {
            if (confirmed.displayText != p) {
                clear()
                return
            }
            val entry = findJob(confirmed.jobId)
            if (entry == null || !entry.approved || entry.paused || digestOf(entry.spec) != confirmed.digest) {
                clear()
                onClear()
                return
            }
            val reqGen = ++generation
            if (isLinuxReady()) {
                pendingConfirmedJob = null
                startJob(entry.spec)
                if (generation == reqGen) onClear()
                return
            }
            val req = InFlightJob(confirmed, reqGen, startJob, onClear)
            inFlightJob = req
            pendingConfirmedJob = null
            whenLinux(
                {
                    if (generation != reqGen || inFlightJob !== req) return@whenLinux
                    inFlightJob = null
                    if (!isLinuxReady()) {
                        onClear()
                        return@whenLinux
                    }
                    val current = findJob(confirmed.jobId)
                    if (current != null && current.approved && !current.paused && digestOf(current.spec) == confirmed.digest) {
                        startJob(current.spec)
                    }
                    if (generation == reqGen) onClear()
                },
                {
                    if (generation == reqGen && inFlightJob === req) {
                        inFlightJob = null
                        generation++
                    }
                },
            )
            return
        }
        val reqGen = ++generation
        if (isLinuxReady()) {
            if (startGenericAgent(p) && generation == reqGen) onClear()
            return
        }
        whenLinux(
            {
                if (generation != reqGen || !isLinuxReady()) return@whenLinux
                if (startGenericAgent(p) && generation == reqGen) onClear()
            },
            {
                if (generation == reqGen) generation++
            },
        )
    }
}

enum class EnterFallback { ASK, WEB, AI, NONE }

enum class EnterAction { PANEL, WEB, AI, NONE }

object PromptDispatch {
    const val ASK_MARK = "⏎"

    fun showsMatches(target: PromptTarget): Boolean = target == PromptTarget.Drawer

    fun fallback(
        inputMode: String,
        agentReady: Boolean,
        aiReady: Boolean,
    ): EnterFallback =
        when (inputMode) {
            Style.INPUT_MODE_EXPLICIT -> EnterFallback.NONE
            Style.INPUT_MODE_WEB -> EnterFallback.WEB
            Style.INPUT_MODE_AI -> if (aiReady) EnterFallback.AI else EnterFallback.WEB
            else -> if (agentReady) EnterFallback.ASK else EnterFallback.WEB
        }

    fun drawerEnter(
        text: String,
        hint: String?,
        fallback: EnterFallback,
    ): EnterAction =
        when {
            text.isBlank() -> EnterAction.NONE
            hint == null -> if (fallback == EnterFallback.NONE) EnterAction.NONE else EnterAction.PANEL
            hint.isNotBlank() && !hint.startsWith(ASK_MARK) -> EnterAction.PANEL
            fallback == EnterFallback.WEB -> EnterAction.WEB
            fallback == EnterFallback.AI -> EnterAction.AI
            hint.isBlank() -> EnterAction.NONE
            else -> EnterAction.PANEL
        }

    fun suggestions(target: InputModeKind, text: String, saved: List<SavedScenario>): List<SavedScenario> {
        val kind = when (target) {
            InputModeKind.AGENT -> ScenarioKind.AGENT
            InputModeKind.TERMINAL -> ScenarioKind.TERMINAL
            else -> return emptyList()
        }
        return saved.asReversed().asSequence()
            .filter { it.kind == kind && !it.id.startsWith("job-") && it.jobDigest == null }
            .filter { it.payload.isNotBlank() && it.payload != text && it.payload.startsWith(text, ignoreCase = true) }
            .distinctBy { it.payload }
            .take(3)
            .toList()
    }

    fun canSubmit(
        target: PromptTarget,
        text: String,
        drawerEnter: EnterAction,
        hasEntry: Boolean,
    ): Boolean =
        when (target) {
            PromptTarget.Drawer -> drawerEnter != EnterAction.NONE
            PromptTarget.Background, InputModeKind.AGENT, InputModeKind.TERMINAL -> text.isNotBlank()
            is InputModeKind -> hasEntry
        }

    fun decideSubmit(
        text: String,
        mode: InputModeKind?,
        explicitOnly: Boolean,
        drawerHandled: Boolean,
    ): SubmitOutcome {
        if (mode != null) return SubmitOutcome.HANDLED_BY_MODE
        if (drawerHandled) return SubmitOutcome.HANDLED_BY_DRAWER
        if (text.isBlank()) return SubmitOutcome.NOTHING
        if (explicitOnly) return SubmitOutcome.BLOCKED_EXPLICIT_ONLY
        return SubmitOutcome.SEND_TO_AGENT
    }

    fun allowVoiceAutoSend(
        explicitOnly: Boolean,
        hold: Boolean,
        cancelled: Boolean,
        heard: String,
    ): Boolean = !explicitOnly && hold && !cancelled && heard.isNotEmpty()

    fun dispatchConfirmedJob(
        confirmed: PendingConfirmedJob,
        linux: Boolean,
        findJob: (String) -> JobEntry?,
        digestOf: (JobSpec) -> String,
        whenLinux: (() -> Unit) -> Unit,
        startJob: (JobSpec) -> Unit,
        onClear: () -> Unit,
        isStillActive: () -> Boolean = { true },
    ) {
        fun runIfValid() {
            if (!isStillActive()) return
            val entry = findJob(confirmed.jobId)
            if (entry != null && entry.approved && !entry.paused && digestOf(entry.spec) == confirmed.digest) {
                startJob(entry.spec)
            }
            if (isStillActive()) onClear()
        }
        if (!isStillActive()) return
        val entry = findJob(confirmed.jobId)
        if (entry == null || !entry.approved || entry.paused || digestOf(entry.spec) != confirmed.digest) {
            if (isStillActive()) onClear()
            return
        }
        if (!linux) {
            whenLinux { runIfValid() }
            return
        }
        runIfValid()
    }
}
