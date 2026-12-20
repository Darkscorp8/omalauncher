package dev.omalauncher.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.LineEdit
import dev.omalauncher.jobs.LineEditKind
import dev.omalauncher.jobs.RunAction
import dev.omalauncher.jobs.RunChangedFile
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.isTerminalConversation
import dev.omalauncher.jobs.RunStagingStatus
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.StagingDiff
import dev.omalauncher.ui.kit.BadgeTone

internal const val INSTRUCTION_EVENT = "instruction"
internal const val WAITING_EVENT = "waiting"

internal enum class RunSection(
    val startsOpen: Boolean,
) {
    WAITING(startsOpen = true),
    PROMPT(startsOpen = false),
    STEPS(startsOpen = true),
    CHANGED_FILES(startsOpen = true),
    PROCESSES(startsOpen = true),
    LOG(startsOpen = false),
}

internal class RunSectionsState {
    var picked by mutableStateOf<RunSection?>(null)
        private set
    private var chosen by mutableStateOf(false)

    fun open(visible: List<RunSection>): RunSection? =
        if (chosen) picked?.takeIf { it in visible } else visible.firstOrNull { it.startsOpen }

    fun toggle(
        section: RunSection,
        visible: List<RunSection>,
    ) {
        picked = if (open(visible) == section) null else section
        chosen = true
    }
}

internal data class RunSectionContent(
    val waiting: Boolean,
    val prompt: Boolean,
    val steps: Boolean,
    val changedFiles: Boolean,
    val processes: Boolean,
    val log: Boolean,
)

internal fun visibleRunSections(content: RunSectionContent): List<RunSection> =
    buildList {
        if (content.waiting) add(RunSection.WAITING)
        if (content.prompt) add(RunSection.PROMPT)
        if (content.steps) add(RunSection.STEPS)
        if (content.changedFiles) add(RunSection.CHANGED_FILES)
        if (content.processes) add(RunSection.PROCESSES)
        if (content.log) add(RunSection.LOG)
    }

internal fun runChain(
    run: RunRecord,
    earlier: (String) -> RunRecord?,
): List<RunRecord> {
    val chain = ArrayList<RunRecord>()
    var current: RunRecord? = run
    while (current != null) {
        chain += current
        current = current.resumedFromRunId?.let(earlier)
    }
    return chain.asReversed()
}

internal fun instructionsOf(chain: List<RunRecord>): List<RunTimelineEvent> = chain.flatMap { run -> run.timeline.filter { it.kind == INSTRUCTION_EVENT } }

internal fun runTitle(
    taskTitle: String?,
    prompt: String?,
    fallback: String,
): String =
    taskTitle?.trim()?.takeIf { it.isNotEmpty() }
        ?: prompt?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
        ?: fallback

internal enum class RunTitleKind { JOB, CONVERSATION, AGENT_RUN }

internal fun runTitleKind(
    jobId: String?,
    conversation: Boolean,
): RunTitleKind =
    when {
        jobId != null -> RunTitleKind.JOB
        conversation -> RunTitleKind.CONVERSATION
        else -> RunTitleKind.AGENT_RUN
    }

internal sealed interface RunDisplayTitle {
    data class Given(
        val text: String,
    ) : RunDisplayTitle

    data class Generic(
        val kind: RunTitleKind,
    ) : RunDisplayTitle
}

internal fun runDisplayTitle(
    storedTitle: String?,
    jobTitle: String?,
    kind: RunTitleKind,
): RunDisplayTitle {
    val stored = storedTitle?.trim()?.takeIf { it.isNotEmpty() }
    val job = jobTitle?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        stored != null -> RunDisplayTitle.Given(stored)
        job != null -> RunDisplayTitle.Given(job)
        else -> RunDisplayTitle.Generic(kind)
    }
}

internal fun RunDisplayTitle.text(generic: Map<RunTitleKind, String>): String =
    when (this) {
        is RunDisplayTitle.Given -> text
        is RunDisplayTitle.Generic -> generic.getValue(kind)
    }

internal fun runListTitle(
    run: RunRecord,
    jobTitle: String?,
    taskTitle: String?,
    generic: Map<RunTitleKind, String>,
): String =
    when (val display = runDisplayTitle(run.title, jobTitle, runTitleKind(run.jobId, run.isTerminalConversation))) {
        is RunDisplayTitle.Given -> display.text
        is RunDisplayTitle.Generic -> runTitle(taskTitle, run.prompt, generic.getValue(display.kind))
    }

internal fun runStatusTone(status: RunStatus): BadgeTone =
    when (status) {
        RunStatus.QUEUED, RunStatus.RUNNING -> BadgeTone.Accent
        RunStatus.WAITING_FOR_USER -> BadgeTone.Warning
        RunStatus.DONE -> BadgeTone.Success
        RunStatus.FAILED, RunStatus.INTERRUPTED, RunStatus.SKIPPED -> BadgeTone.Danger
        RunStatus.CANCELLED, RunStatus.PAUSED -> BadgeTone.Neutral
    }

private val NON_LATIN_UI_LANGUAGES = setOf("ar", "fa", "ja", "ko", "ru", "th", "uk", "zh")

internal fun promptLanguageMark(
    prompt: String,
    uiLanguage: String,
): String? {
    val letters = prompt.filter { it.isLetter() }
    if (letters.isEmpty() || uiLanguage !in NON_LATIN_UI_LANGUAGES) return null
    val allLatin = letters.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
    return if (allLatin) ENGLISH_TAG else null
}

private const val ENGLISH_TAG = "en"

internal data class RunActionBar(
    val primary: RunAction?,
    val icons: List<RunAction>,
    val rest: List<RunAction>,
)

private val BAR_ICON_ACTIONS = listOf(RunAction.RUN_AGAIN, RunAction.PIN, RunAction.DELETE)

internal fun runActionBar(available: List<RunAction>): RunActionBar {
    val primary = available.firstOrNull { it == RunAction.CONTINUE }
    val icons = BAR_ICON_ACTIONS.filter { it in available }
    val rest = available.filter { it != primary && it !in icons }
    return RunActionBar(primary, icons, rest)
}

internal fun joinStatusParts(parts: List<String?>): String =
    parts
        .mapNotNull { it?.trim()?.takeIf { text -> text.isNotEmpty() } }
        .joinToString(" · ")

internal sealed interface RunTimeMark {
    data class Since(
        val sinceMs: Long,
    ) : RunTimeMark

    data class At(
        val atMs: Long,
    ) : RunTimeMark
}

internal fun RunRecord.timeMark(): RunTimeMark =
    when (status) {
        RunStatus.WAITING_FOR_USER -> RunTimeMark.Since(timeline.lastOrNull { it.kind == WAITING_EVENT }?.atMs ?: startedAtMs)
        RunStatus.QUEUED -> RunTimeMark.Since(queuedAtMs ?: startedAtMs)
        RunStatus.RUNNING -> RunTimeMark.Since(startedAtMs)
        else -> RunTimeMark.At(finishedAtMs ?: startedAtMs)
    }

internal sealed interface RunAge {
    data object UnderMinute : RunAge

    data class Minutes(
        val minutes: Long,
    ) : RunAge

    data class Hours(
        val hours: Long,
    ) : RunAge
}

internal fun runAge(ageMs: Long): RunAge {
    val minutes = ageMs.coerceAtLeast(0L) / MINUTE_MS
    return when {
        minutes < 1 -> RunAge.UnderMinute
        minutes < 60 -> RunAge.Minutes(minutes)
        else -> RunAge.Hours(minutes / 60)
    }
}

private const val MINUTE_MS = 60_000L
private const val DIFF_CONTEXT_LINES = 3

internal data class ChangedFilesSection(
    val direct: Boolean,
    val staged: StagingDiff?,
    val files: List<RunChangedFile>,
) {
    val visible: Boolean get() = direct || staged != null || files.isNotEmpty()
}

internal fun changedFilesSection(
    stagingStatus: RunStagingStatus,
    files: List<RunChangedFile>?,
    staged: StagingDiff?,
): ChangedFilesSection = ChangedFilesSection(stagingStatus == RunStagingStatus.DIRECT_WRITE, staged, files.orEmpty())

internal fun diffUnavailableFor(status: RunStagingStatus): DiffUnavailable? =
    when (status) {
        RunStagingStatus.STAGED, RunStagingStatus.CONFLICT -> null
        RunStagingStatus.APPLIED -> DiffUnavailable.APPLIED
        RunStagingStatus.DISCARDED -> DiffUnavailable.DISCARDED
        RunStagingStatus.NONE, RunStagingStatus.DIRECT_WRITE -> DiffUnavailable.NO_COPY
    }

internal sealed interface DiffRow {
    data class Line(
        val kind: LineEditKind,
        val text: String,
    ) : DiffRow

    data class Skipped(
        val lines: Int,
    ) : DiffRow
}

internal fun diffRows(
    edits: List<LineEdit>,
    context: Int = DIFF_CONTEXT_LINES,
): List<DiffRow> {
    val shown = BooleanArray(edits.size)
    edits.forEachIndexed { index, edit ->
        if (edit.kind != LineEditKind.SAME) {
            for (i in maxOf(0, index - context)..minOf(edits.lastIndex, index + context)) shown[i] = true
        }
    }
    val rows = ArrayList<DiffRow>()
    var skipped = 0
    edits.forEachIndexed { index, edit ->
        if (shown[index]) {
            if (skipped > 0) rows += DiffRow.Skipped(skipped)
            skipped = 0
            rows += DiffRow.Line(edit.kind, edit.text)
        } else {
            skipped++
        }
    }
    if (skipped > 0) rows += DiffRow.Skipped(skipped)
    return rows
}

internal fun middleEllipsis(
    text: String,
    maxChars: Int,
): String {
    if (text.length <= maxChars) return text
    val kept = maxChars - 1
    return text.take((kept + 1) / 2) + "…" + text.takeLast(kept / 2)
}
