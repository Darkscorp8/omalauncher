package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import dev.omalauncher.upgrade.strings
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class Manifest(
    val source: Source,
    val created: Long,
    val sections: List<String>,
    val appVersionCode: Int? = null,
    val lost: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val format: Int = BackupFormat.FORMAT,
) {
    enum class Source(val wire: String) {
        APP("app"),
        LEGACY_SCRIPT("legacy-script"),
        APP_DATA_DUMP("app-data-dump"),
    }

    fun toJson(): ByteArray =
        JSONObject()
            .put("format", format)
            .put("created", created)
            .put("source", source.wire)
            .apply { appVersionCode?.let { put("appVersionCode", it) } }
            .put("sections", JSONArray(sections))
            .put("lost", JSONArray(lost))
            .put("notes", JSONArray(notes))
            .toString()
            .toByteArray(Charsets.UTF_8)

    companion object {
        fun parse(bytes: ByteArray): Manifest {
            val json =
                try {
                    JSONObject(String(bytes, Charsets.UTF_8))
                } catch (e: JSONException) {
                    throw BackupException(Reason.NOT_A_BACKUP, "omabackup.json is not readable: ${e.message}")
                }
            val format = json.optInt("format", -1)
            if (format > BackupFormat.FORMAT) throw BackupException(Reason.NEWER_FORMAT, "this backup is format $format: it needs a newer launcher")
            if (format != BackupFormat.FORMAT) throw BackupException(Reason.NOT_A_BACKUP, "omabackup.json has no known format number")
            try {
                val wire = json.getString("source")
                return Manifest(
                    source = Source.entries.firstOrNull { it.wire == wire } ?: throw BackupException(Reason.NOT_A_BACKUP, "unknown source $wire"),
                    created = json.getLong("created"),
                    sections = json.getJSONArray("sections").strings(),
                    appVersionCode = if (json.has("appVersionCode")) json.getInt("appVersionCode") else null,
                    lost = json.getJSONArray("lost").strings(),
                    notes = json.getJSONArray("notes").strings(),
                )
            } catch (e: JSONException) {
                throw BackupException(Reason.NOT_A_BACKUP, "omabackup.json is incomplete: ${e.message}")
            }
        }
    }
}
