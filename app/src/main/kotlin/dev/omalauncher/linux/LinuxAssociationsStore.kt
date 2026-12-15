package dev.omalauncher.linux

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LinuxAssociationsStore(
    private val file: File,
) {
    private val lock = Any()

    @set:JvmName("setOpenWithEnabledState")
    var openWithEnabled by mutableStateOf(false)
        private set

    @set:JvmName("setLinkOpenEnabledState")
    var linkOpenEnabled by mutableStateOf(false)
        private set

    val mimeDefaults = mutableStateMapOf<String, String>()
    val schemeDefaults = mutableStateMapOf<String, String>()
    val pinnedShortcutIds = mutableStateListOf<String>()

    init {
        load()
    }

    fun load() {
        val obj = Versioned.readFile(file, VERSION)
        synchronized(lock) {
            mimeDefaults.clear()
            schemeDefaults.clear()
            pinnedShortcutIds.clear()
            if (obj == null) {
                openWithEnabled = false
                linkOpenEnabled = false
                return
            }
            openWithEnabled = obj.optBoolean("open_with_enabled", false)
            linkOpenEnabled = obj.optBoolean("link_open_enabled", false)
            obj.optJSONObject("mime_defaults")?.let { mimes ->
                for (key in mimes.keys()) {
                    val appId = mimes.optString(key).trim()
                    val norm = normalizeMime(key)
                    if (norm.isNotEmpty() && appId.isNotEmpty()) mimeDefaults[norm] = appId
                }
            }
            obj.optJSONObject("scheme_defaults")?.let { schemes ->
                for (key in schemes.keys()) {
                    val appId = schemes.optString(key).trim()
                    val norm = normalizeScheme(key)
                    if (norm.isNotEmpty() && appId.isNotEmpty()) schemeDefaults[norm] = appId
                }
            }
            obj.optJSONArray("pinned_shortcuts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).trim()
                    if (id.isNotEmpty() && id !in pinnedShortcutIds) pinnedShortcutIds += id
                }
            }
        }
    }

    fun setOpenWithEnabled(on: Boolean) {
        synchronized(lock) {
            if (openWithEnabled == on) return
            openWithEnabled = on
            saveLocked()
        }
    }

    fun setLinkOpenEnabled(on: Boolean) {
        synchronized(lock) {
            if (linkOpenEnabled == on) return
            linkOpenEnabled = on
            saveLocked()
        }
    }

    fun preferredAppForMime(mime: String?): String? {
        val norm = normalizeMime(mime)
        if (norm.isEmpty()) return null
        synchronized(lock) { return mimeDefaults[norm] }
    }

    fun setPreferredAppForMime(
        mime: String?,
        appId: String?,
    ) {
        val norm = normalizeMime(mime)
        if (norm.isEmpty()) return
        synchronized(lock) {
            if (appId.isNullOrBlank()) mimeDefaults.remove(norm) else mimeDefaults[norm] = appId.trim()
            saveLocked()
        }
    }

    fun preferredAppForScheme(scheme: String?): String? {
        val norm = normalizeScheme(scheme)
        if (norm.isEmpty()) return null
        synchronized(lock) { return schemeDefaults[norm] }
    }

    fun setPreferredAppForScheme(
        scheme: String?,
        appId: String?,
    ) {
        val norm = normalizeScheme(scheme)
        if (norm.isEmpty()) return
        synchronized(lock) {
            if (appId.isNullOrBlank()) schemeDefaults.remove(norm) else schemeDefaults[norm] = appId.trim()
            saveLocked()
        }
    }

    fun resetAssociations() {
        synchronized(lock) {
            if (mimeDefaults.isEmpty() && schemeDefaults.isEmpty()) return
            mimeDefaults.clear()
            schemeDefaults.clear()
            saveLocked()
        }
    }

    fun togglePinnedShortcut(
        appId: String,
        maxCount: Int = MAX_PINNED_SHORTCUTS,
    ): Boolean {
        val id = appId.trim()
        if (id.isEmpty()) return false
        synchronized(lock) {
            if (id in pinnedShortcutIds) {
                pinnedShortcutIds.remove(id)
                saveLocked()
                return false
            }
            if (pinnedShortcutIds.size >= maxCount) return false
            pinnedShortcutIds += id
            saveLocked()
            return true
        }
    }

    fun replacePinnedShortcutId(
        oldId: String,
        newId: String,
    ) {
        val trimmedNew = newId.trim()
        if (trimmedNew.isEmpty()) return
        synchronized(lock) {
            val idx = pinnedShortcutIds.indexOf(oldId)
            if (idx < 0) return
            if (trimmedNew in pinnedShortcutIds) {
                pinnedShortcutIds.removeAt(idx)
            } else {
                pinnedShortcutIds[idx] = trimmedNew
            }
            saveLocked()
        }
    }

    private fun saveLocked() {
        val data =
            JSONObject()
                .put("open_with_enabled", openWithEnabled)
                .put("link_open_enabled", linkOpenEnabled)
                .put("mime_defaults", JSONObject(mimeDefaults.toMap()))
                .put("scheme_defaults", JSONObject(schemeDefaults.toMap()))
                .put("pinned_shortcuts", JSONArray(pinnedShortcutIds.toList()))
        Versioned.writeFile(file, VERSION, data)
    }

    companion object {
        const val FILE_NAME = "linux-associations.json"
        const val MAX_PINNED_SHORTCUTS = 3
        private const val VERSION = 1

        fun normalizeMime(mime: String?): String = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()

        fun normalizeScheme(scheme: String?): String = scheme?.trim()?.lowercase().orEmpty()
    }
}
