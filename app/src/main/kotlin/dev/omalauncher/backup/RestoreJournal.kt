package dev.omalauncher.backup

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

internal data class Journal(
    val import: String,
    val attempt: Int,
    val launcher: Map<String, State>,
    val guest: Map<String, State>,
    val current: String? = null,
) {
    enum class State(
        val wire: String,
    ) {
        PENDING("pending"),
        DONE("done"),
        ROLLED_BACK("rolled-back"),
        FAILED("failed"),
        ;

        companion object {
            fun of(wire: String) = entries.firstOrNull { it.wire == wire } ?: PENDING
        }
    }

    fun withLauncher(
        section: String,
        state: State,
    ) = copy(launcher = launcher + (section to state))

    fun withGuest(
        part: String,
        state: State,
    ) = copy(guest = guest + (part to state))

    fun waitingForLinux(): List<String> = guest.filterKeys { it == BackupRestore.HOME_PART || it == BackupRestore.SYSTEM_PART }.filterValues { it == State.PENDING }.keys.toList()

    companion object {
        const val VERSION = 1

        fun read(file: File): Journal? {
            val json = Versioned.readFile(file, VERSION) ?: return null
            return Journal(
                import = json.getString("import"),
                attempt = json.getInt("attempt"),
                launcher = json.getJSONObject("launcher").states(),
                guest = json.getJSONObject("guest").states(),
                current = json.optString("current").takeIf { it.isNotEmpty() },
            )
        }

        fun write(
            file: File,
            journal: Journal,
        ) {
            val json =
                JSONObject()
                    .put("import", journal.import)
                    .put("attempt", journal.attempt)
                    .put("launcher", JSONObject(journal.launcher.mapValues { it.value.wire }))
                    .put("guest", JSONObject(journal.guest.mapValues { it.value.wire }))
                    .put("current", journal.current.orEmpty())
            Versioned.writeFile(file, VERSION, json)
        }

        private fun JSONObject.states(): Map<String, State> = keys().asSequence().associateWith { State.of(getString(it)) }
    }
}
