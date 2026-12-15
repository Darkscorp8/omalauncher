package dev.omalauncher.dbus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.strings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LinuxNotificationsStore(
    private val file: File,
) {
    private val lock = Any()

    @set:JvmName("setEnabledState")
    var enabled by mutableStateOf(true)
        private set

    var mutedApps by mutableStateOf<List<String>>(emptyList())
        private set

    init {
        load()
    }

    fun load() {
        val obj = Versioned.readFile(file, VERSION)
        synchronized(lock) {
            if (obj == null) {
                enabled = true
                mutedApps = emptyList()
                return
            }
            enabled = obj.optBoolean("enabled", true)
            mutedApps =
                obj
                    .optJSONArray("muted")
                    ?.strings()
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?.distinct()
                    ?.sortedBy { it.lowercase() }
                    ?: emptyList()
        }
    }

    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            enabled = on
            saveLocked()
        }
    }

    fun isMuted(
        appName: String,
        desktopEntry: String?,
    ): Boolean {
        val list = mutedApps
        if (list.isEmpty()) return false
        return list.any { entry ->
            (desktopEntry != null && entry.equals(desktopEntry, ignoreCase = true)) ||
                (appName.isNotBlank() && entry.equals(appName, ignoreCase = true))
        }
    }

    fun mute(app: String) {
        val clean = app.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            if (mutedApps.any { it.equals(clean, ignoreCase = true) }) return
            mutedApps = (mutedApps + clean).sortedBy { it.lowercase() }
            saveLocked()
        }
    }

    fun unmute(app: String) {
        val clean = app.trim()
        synchronized(lock) {
            val next = mutedApps.filterNot { it.equals(clean, ignoreCase = true) }
            if (next.size == mutedApps.size) return
            mutedApps = next
            saveLocked()
        }
    }

    private fun saveLocked() {
        val data =
            JSONObject()
                .put("enabled", enabled)
                .put("muted", JSONArray(mutedApps))
        Versioned.writeFile(file, VERSION, data)
    }

    companion object {
        const val FILE_NAME = "linux-notifications.json"
        private const val VERSION = 1
    }
}
