package dev.omalauncher.widgets

import java.io.File
import java.util.concurrent.ConcurrentHashMap

class SourceReads(
    private val length: (File) -> Long = File::length,
    private val stamp: (File) -> Long = File::lastModified,
    private val bytes: (File) -> ByteArray = File::readBytes,
    private val shareUpTo: Long = SHARE_UP_TO,
) {
    class Source(val stamp: Long, val bytes: ByteArray)

    private val shared = ConcurrentHashMap<File, Source>()

    fun source(file: File): Source {
        shared[file]?.let { return it }
        val share = length(file) <= shareUpTo
        val source = Source(stamp(file), bytes(file))
        if (share) shared[file] = source
        return source
    }

    private companion object {
        const val SHARE_UP_TO = 1L shl 20
    }
}
