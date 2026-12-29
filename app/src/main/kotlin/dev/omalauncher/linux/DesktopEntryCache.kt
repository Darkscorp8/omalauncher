package dev.omalauncher.linux

import java.io.File

internal class DesktopEntryCache(
    private val maxEntries: Int = 512,
    private val maxBytes: Int = 512 * 1024,
    private val maxEntryBytes: Int = 32 * 1024,
) {
    private data class Entry(
        val bytes: ByteArray,
        val app: LinuxApp?,
    )

    private val entries = HashMap<String, Entry>()
    private var usedBytes = 0

    init {
        require(maxEntries > 0 && maxEntryBytes in 1..maxBytes && maxEntryBytes < Int.MAX_VALUE / 2)
    }

    fun parse(file: File, id: String): LinuxApp? {
        val bytes = file.readBounded(maxEntryBytes)
        if (bytes == null) {
            remove(id)
            return parseDesktopEntry(file, id)
        }
        entries[id]?.let { if (it.bytes.contentEquals(bytes)) return it.app }
        val app = parseDesktopEntry(bytes.toString(Charsets.UTF_8).lineSequence(), id)
        remove(id)
        if (entries.size < maxEntries && usedBytes <= maxBytes - bytes.size) {
            entries[id] = Entry(bytes, app)
            usedBytes += bytes.size
        }
        return app
    }

    fun retain(ids: Set<String>) {
        entries.keys.filter { it !in ids }.forEach(::remove)
    }

    fun clear() {
        entries.clear()
        usedBytes = 0
    }

    private fun remove(id: String) {
        entries.remove(id)?.let { usedBytes -= it.bytes.size }
    }
}

private fun File.readBounded(limit: Int): ByteArray? {
    val expected = length()
    if (expected > limit) return null
    return inputStream().use { input ->
        var bytes = ByteArray((expected.toInt() + 1).coerceAtMost(limit + 1))
        var used = 0
        while (used <= limit) {
            val count = input.read(bytes, used, bytes.size - used)
            if (count < 0) return@use bytes.copyOf(used)
            used += count
            if (used == bytes.size && used <= limit) bytes = bytes.copyOf((bytes.size * 2).coerceAtMost(limit + 1))
        }
        null
    }
}
