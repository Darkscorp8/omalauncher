package dev.omalauncher.backup

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

internal data class Journal(
    val import: String,
    val attempt: Int,
    val launcher: Map<String, State>,
    val guest: Map<String, State>,
    val operation: Operation = Operation.RESTORE,
    val current: String? = null,
    val resetWidgetPermissions: Boolean = false,
    val disableWidgetConnections: Boolean = false,
) {
    enum class Operation(
        val wire: String,
    ) {
        NONE("none"),
        RESTORE("restore"),
        UNDO("undo"),
        ;

        companion object {
            fun of(wire: String?) = entries.firstOrNull { it.wire == wire } ?: RESTORE
        }
    }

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
                operation = Operation.of(json.optString("operation").takeIf { it.isNotEmpty() }),
                current = json.optString("current").takeIf { it.isNotEmpty() },
                resetWidgetPermissions = json.optBoolean("resetWidgetPermissions", false),
                disableWidgetConnections = json.optBoolean("disableWidgetConnections", false),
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
                    .put("operation", journal.operation.wire)
                    .put("current", journal.current.orEmpty())
                    .put("resetWidgetPermissions", journal.resetWidgetPermissions)
                    .put("disableWidgetConnections", journal.disableWidgetConnections)
            Versioned.writeFile(file, VERSION, json)
        }

        private fun JSONObject.states(): Map<String, State> = keys().asSequence().associateWith { State.of(getString(it)) }
    }
}
