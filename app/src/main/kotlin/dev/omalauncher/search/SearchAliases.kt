package dev.omalauncher.search

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object SearchAliasesFormat {
    const val VERSION = 1

    fun load(text: String?): Map<String, List<String>> {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return emptyMap()
        val out = LinkedHashMap<String, List<String>>()
        for (key in json.keys()) {
            val arr = json.optJSONArray(key) ?: continue
            val list =
                (0 until arr.length())
                    .mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
                    .distinct()
            if (list.isNotEmpty()) out[key] = list
        }
        return out
    }

    fun encode(aliases: Map<String, List<String>>): String {
        val obj = JSONObject()
        for ((key, list) in aliases) {
            val clean = list.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (clean.isNotEmpty()) obj.put(key, JSONArray(clean))
        }
        return Versioned.write(VERSION, obj)
    }
}

class SearchAliases(
    private val file: File,
) {
    private val lock = Any()
    private var aliases: LinkedHashMap<String, List<String>> = loadFromDisk()

    private fun loadFromDisk(): LinkedHashMap<String, List<String>> {
        val raw = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        return LinkedHashMap(SearchAliasesFormat.load(raw))
    }

    fun all(): Map<String, List<String>> = synchronized(lock) { aliases.toMap() }

    fun aliasesFor(key: String): List<String> = synchronized(lock) { aliases[key].orEmpty() }

    fun setAliases(
        key: String,
        values: List<String>,
    ) {
        val clean = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        synchronized(lock) {
            if (clean.isEmpty()) aliases.remove(key) else aliases[key] = clean
            persistLocked()
        }
    }

    fun addAlias(
        key: String,
        alias: String,
    ) {
        val clean = alias.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val updated = (aliases[key].orEmpty() + clean).distinct()
            aliases[key] = updated
            persistLocked()
        }
    }

    fun reset() {
        synchronized(lock) {
            aliases.clear()
            if (file.exists()) file.delete()
        }
    }

    private fun persistLocked() {
        AtomicFiles.write(file, SearchAliasesFormat.encode(aliases).toByteArray())
    }

    companion object {
        const val FILE_NAME = "search-aliases.json"
    }
}
