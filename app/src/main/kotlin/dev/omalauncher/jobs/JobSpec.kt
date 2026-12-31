package dev.omalauncher.jobs

import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.lang.hex
import java.security.MessageDigest

enum class JobMode(
    val wire: String,
) {
    READ_ONLY("read-only"),
    ASK("ask"),
    FULL("full"),
    ;

    companion object {
        fun parse(raw: String?): JobMode? = entries.firstOrNull { it.wire == raw?.lowercase() }
    }
}

enum class MissedPolicy(
    val wire: String,
) {
    RUN_ONCE("run-once"),
    SKIP("skip"),
    ;

    companion object {
        fun parse(raw: String?): MissedPolicy? = entries.firstOrNull { it.wire == raw?.lowercase() }
    }
}

enum class NotifyPolicy(
    val wire: String,
) {
    ALWAYS("always"),
    ON_FAILURE("on-failure"),
    ON_NEEDS_INPUT("on-needs-input"),
    ;

    companion object {
        fun parse(raw: String?): NotifyPolicy? = entries.firstOrNull { it.wire == raw?.lowercase() }
    }
}

data class JobSpec(
    val version: Int = CURRENT_VERSION,
    val id: String,
    val title: String,
    val agent: String = DEFAULT_AGENT,
    val prompt: String,
    val workdir: String? = null,
    val projectId: String? = null,
    val schedule: String = "",
    val mode: JobMode = JobMode.READ_ONLY,
    val onMissed: MissedPolicy = MissedPolicy.RUN_ONCE,
    val notify: NotifyPolicy = NotifyPolicy.ALWAYS,
    val timeoutMinutes: Int = DEFAULT_TIMEOUT_MINUTES,
    val resume: Boolean = false,
    val exact: Boolean = false,
    val paused: Boolean = false,
) {
    fun normalized(): JobSpec =
        copy(
            title = title.trim().ifEmpty { id },
            agent = agent.trim().ifEmpty { DEFAULT_AGENT },
            prompt = prompt.trim(),
            workdir = workdir?.trim()?.ifEmpty { null },
            projectId = projectId?.trim()?.ifEmpty { null },
            schedule = schedule.trim(),
            timeoutMinutes = timeoutMinutes.coerceIn(1, MAX_TIMEOUT_MINUTES),
        )

    companion object {
        const val CURRENT_VERSION = 1
        const val DEFAULT_AGENT = "default"
        const val DEFAULT_TIMEOUT_MINUTES = 30
        const val MAX_TIMEOUT_MINUTES = 24 * 60
        const val MAX_ID_LENGTH = 64
        const val TITLE_MAX_LENGTH = 32

        private val VALID_ID = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

        fun isValidId(id: String): Boolean = VALID_ID.matches(id)

        fun titleFromPrompt(prompt: String): String =
            prompt
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
                .take(TITLE_MAX_LENGTH)

        fun sanitizeId(raw: String): String {
            val cleaned =
                raw
                    .lowercase()
                    .replace(Regex("[^a-z0-9_-]+"), "-")
                    .trim('-', '_')
                    .take(MAX_ID_LENGTH)
            return cleaned.ifEmpty { "job" }
        }
    }
}

object JobToml {
    fun parse(
        id: String,
        text: String,
    ): Result<JobSpec> = parseWith(id, text) { spec, _ -> spec }

    internal fun parsePrepared(
        id: String,
        text: String,
    ): Result<Pair<JobSpec, JobSchedule>> = parseWith(id, text, ::Pair)

    private fun <T> parseWith(
        id: String,
        text: String,
        present: (JobSpec, JobSchedule) -> T,
    ): Result<T> =
        runCatching {
            require(JobSpec.isValidId(id)) { "invalid job id: $id" }
            val table = Toml.parse(text)
            val version = (table["version"] as? Number)?.toInt() ?: JobSpec.CURRENT_VERSION
            require(version in 1..JobSpec.CURRENT_VERSION) { "unsupported job version: $version" }
            val modeRaw = table["mode"] as? String
            val mode =
                if (modeRaw == null) {
                    JobMode.READ_ONLY
                } else {
                    JobMode.parse(modeRaw) ?: throw IllegalArgumentException("invalid mode: $modeRaw")
                }
            val missedRaw = table["on_missed"] as? String
            val onMissed =
                if (missedRaw == null) {
                    MissedPolicy.RUN_ONCE
                } else {
                    MissedPolicy.parse(missedRaw) ?: throw IllegalArgumentException("invalid on_missed: $missedRaw")
                }
            val notifyRaw = table["notify"] as? String
            val notify =
                if (notifyRaw == null) {
                    NotifyPolicy.ALWAYS
                } else {
                    NotifyPolicy.parse(notifyRaw) ?: throw IllegalArgumentException("invalid notify: $notifyRaw")
                }
            val spec =
                JobSpec(
                    version = version,
                    id = id,
                    title = (table["title"] as? String).orEmpty(),
                    agent = (table["agent"] as? String).orEmpty(),
                    prompt = (table["prompt"] as? String).orEmpty(),
                    workdir = table["workdir"] as? String,
                    projectId = table["project"] as? String,
                    schedule = (table["schedule"] as? String).orEmpty(),
                    mode = mode,
                    onMissed = onMissed,
                    notify = notify,
                    timeoutMinutes = (table["timeout_minutes"] as? Number)?.toInt() ?: JobSpec.DEFAULT_TIMEOUT_MINUTES,
                    resume = (table["resume"] as? Boolean) ?: false,
                    exact = (table["exact"] as? Boolean) ?: false,
                    paused = (table["paused"] as? Boolean) ?: false,
                ).normalized()
            require(spec.prompt.isNotEmpty()) { "prompt is required" }
            spec.projectId?.let { require(JobSpec.isValidId(it)) { "invalid project id: $it" } }
            val schedule = Schedule.parse(spec.schedule).getOrThrow()
            present(spec, schedule)
        }

    fun encode(spec: JobSpec): String =
        Toml.write(
            buildMap {
                put("version", spec.version)
                put("title", spec.title)
                put("agent", spec.agent)
                put("prompt", spec.prompt)
                spec.workdir?.let { put("workdir", it) }
                spec.projectId?.let { put("project", it) }
                if (spec.schedule.isNotEmpty()) put("schedule", spec.schedule)
                put("mode", spec.mode.wire)
                put("on_missed", spec.onMissed.wire)
                put("notify", spec.notify.wire)
                put("timeout_minutes", spec.timeoutMinutes)
                if (spec.resume) put("resume", true)
                if (spec.exact) put("exact", true)
                if (spec.paused) put("paused", true)
            },
        )

    fun digest(raw: JobSpec): String {
        val spec = raw.normalized()
        return sha256(
            listOf(
                spec.version.toString(),
                spec.id,
                spec.title,
                spec.agent,
                spec.prompt,
                spec.workdir.orEmpty(),
                spec.projectId.orEmpty(),
                spec.schedule,
                spec.mode.wire,
                spec.onMissed.wire,
                spec.notify.wire,
                spec.timeoutMinutes.toString(),
                spec.resume.toString(),
                spec.exact.toString(),
            ),
        )
    }

    fun legacyDigest(spec: JobSpec): String =
        sha256(
            listOf(
                spec.version.toString(),
                spec.id,
                spec.agent,
                spec.prompt,
                spec.workdir.orEmpty(),
                spec.projectId.orEmpty(),
                spec.schedule,
                spec.mode.wire,
                spec.onMissed.wire,
                spec.timeoutMinutes.toString(),
                spec.resume.toString(),
                spec.exact.toString(),
            ),
        )

    private fun sha256(fields: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(fields.joinToString("\u0000").toByteArray())
            .hex()
}
