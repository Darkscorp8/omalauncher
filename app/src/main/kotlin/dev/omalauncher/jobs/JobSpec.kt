package dev.omalauncher.jobs

import dev.omalauncher.theme.Toml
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
    companion object {
        const val CURRENT_VERSION = 1
        const val DEFAULT_AGENT = "default"
        const val DEFAULT_TIMEOUT_MINUTES = 30
        const val MAX_ID_LENGTH = 64

        private val VALID_ID = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

        fun isValidId(id: String): Boolean = VALID_ID.matches(id)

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
    ): Result<JobSpec> =
        runCatching {
            require(JobSpec.isValidId(id)) { "invalid job id: $id" }
            val table = Toml.parse(text)
            val version = (table["version"] as? Number)?.toInt() ?: JobSpec.CURRENT_VERSION
            require(version in 1..JobSpec.CURRENT_VERSION) { "unsupported job version: $version" }
            val prompt = (table["prompt"] as? String)?.trim().orEmpty()
            require(prompt.isNotEmpty()) { "prompt is required" }
            val title = (table["title"] as? String)?.trim()?.ifEmpty { null } ?: id
            val agent = (table["agent"] as? String)?.trim()?.ifEmpty { null } ?: JobSpec.DEFAULT_AGENT
            val workdir = (table["workdir"] as? String)?.trim()?.ifEmpty { null }
            val projectId =
                (table["project"] as? String)?.trim()?.ifEmpty { null }?.also {
                    require(JobSpec.isValidId(it)) { "invalid project id: $it" }
                }
            val schedule = (table["schedule"] as? String)?.trim().orEmpty()
            Schedule.parse(schedule).getOrThrow()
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
            val timeoutMinutes = ((table["timeout_minutes"] as? Number)?.toInt() ?: JobSpec.DEFAULT_TIMEOUT_MINUTES).coerceIn(1, 24 * 60)
            val resume = (table["resume"] as? Boolean) ?: false
            val exact = (table["exact"] as? Boolean) ?: false
            val paused = (table["paused"] as? Boolean) ?: false
            JobSpec(
                version = version,
                id = id,
                title = title,
                agent = agent,
                prompt = prompt,
                workdir = workdir,
                projectId = projectId,
                schedule = schedule,
                mode = mode,
                onMissed = onMissed,
                notify = notify,
                timeoutMinutes = timeoutMinutes,
                resume = resume,
                exact = exact,
                paused = paused,
            )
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

    fun digest(spec: JobSpec): String {
        val md = MessageDigest.getInstance("SHA-256")
        val canonical =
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
            ).joinToString("\u0000")
        return md.digest(canonical.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
