package dev.omalauncher.widgets

import java.io.File

internal class ExactMetaCache<T : Any>(
    private val maxEntries: Int = 8,
    private val maxChars: Int = 128 * 1024,
) {
    private data class Cached<T>(val raw: String, val parsed: T)

    private val entries = LinkedHashMap<File, Cached<T>>(16, 0.75f, true)

    fun get(file: File, raw: String, parse: () -> T?): T? {
        val cacheable = raw.length <= maxChars
        synchronized(entries) {
            if (cacheable) {
                entries[file]?.takeIf { it.raw == raw }?.let { return it.parsed }
            }
            entries.remove(file)
        }
        val parsed = parse() ?: return null
        if (cacheable) {
            synchronized(entries) {
                entries[file] = Cached(raw, parsed)
                while (entries.size > maxEntries) entries.remove(entries.keys.first())
            }
        }
        return parsed
    }

    fun forget(file: File) {
        synchronized(entries) { entries.remove(file) }
    }
}
