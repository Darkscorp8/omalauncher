package dev.omalauncher.dbus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

class DesktopPortalStore(
    private val file: File,
) {
    private val lock = Any()

    @set:JvmName("setEnabledState")
    var enabled by mutableStateOf(false)
        private set

    @set:JvmName("setShareInSheetState")
    var shareInSheet by mutableStateOf(true)
        private set

    init {
        load()
    }

    fun load() {
        val obj = Versioned.readFile(file, VERSION)
        synchronized(lock) {
            if (obj == null) {
                enabled = false
                shareInSheet = true
                return
            }
            enabled = obj.optBoolean("enabled", false)
            shareInSheet = obj.optBoolean("share_in_sheet", true)
        }
    }

    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            if (enabled == on) return
            enabled = on
            saveLocked()
        }
    }

    fun setShareInSheet(on: Boolean) {
        synchronized(lock) {
            if (shareInSheet == on) return
            shareInSheet = on
            saveLocked()
        }
    }

    private fun saveLocked() {
        val data =
            JSONObject()
                .put("enabled", enabled)
                .put("share_in_sheet", shareInSheet)
        Versioned.writeFile(file, VERSION, data)
    }

    companion object {
        const val FILE_NAME = "desktop-portal.json"
        private const val VERSION = 1
    }
}
