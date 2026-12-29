package dev.omalauncher.widgets.runtime

import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val MAX_WIDGET_FONT_BYTES = 8L shl 20

internal interface FontMetadataReader {
    val length: Long

    fun read(
        offset: Long,
        buffer: ByteArray,
        count: Int,
    ): Boolean
}

internal class FileFontMetadataReader(private val file: RandomAccessFile) : FontMetadataReader {
    override val length = file.length()

    override fun read(offset: Long, buffer: ByteArray, count: Int): Boolean {
        if (!fontRange(offset, count.toLong(), length) || count > buffer.size) return false
        return try {
            file.seek(offset)
            file.readFully(buffer, 0, count)
            true
        } catch (_: EOFException) {
            false
        }
    }
}

internal class ByteFontMetadataReader(private val bytes: ByteArray) : FontMetadataReader {
    override val length = bytes.size.toLong()

    override fun read(offset: Long, buffer: ByteArray, count: Int): Boolean {
        if (!fontRange(offset, count.toLong(), length) || count > buffer.size) return false
        bytes.copyInto(buffer, 0, offset.toInt(), offset.toInt() + count)
        return true
    }
}

private fun fontRange(offset: Long, count: Long, limit: Long) =
    offset >= 0L && count >= 0L && offset <= limit && count <= limit - offset

internal fun fontWeightAxis(file: File): IntRange? =
    RandomAccessFile(file, "r").use { readFontWeightAxis(FileFontMetadataReader(it)) }

internal fun weightAxis(bytes: ByteArray): IntRange? =
    try {
        readFontWeightAxis(ByteFontMetadataReader(bytes))
    } catch (_: IllegalStateException) {
        null
    }

internal fun readFontWeightAxis(reader: FontMetadataReader): IntRange? {
    if (reader.length > MAX_WIDGET_FONT_BYTES) throw IllegalStateException("is over ${MAX_WIDGET_FONT_BYTES shr 20} MB")
    val buffer = ByteArray(4096)
    val b = ByteBuffer.wrap(buffer).order(ByteOrder.BIG_ENDIAN)
    if (!reader.read(0, buffer, 12)) throw IllegalStateException("isn't a font")
    when (b.getInt(0)) {
        0x74746366 -> return null
        0x00010000, 0x4f54544f, 0x74727565 -> Unit
        0x774f4646, 0x774f4632 -> throw IllegalStateException("is a WOFF web font, which Android can't read; use the TTF or OTF")
        else -> throw IllegalStateException("isn't a TTF or OTF font")
    }
    val tables = b.getShort(4).toInt() and 0xffff
    if (!fontRange(12, tables.toLong() * 16, reader.length)) return null
    var table = 0
    while (table < tables) {
        val count = minOf(tables - table, buffer.size / 16)
        if (!reader.read(12 + table.toLong() * 16, buffer, count * 16)) return null
        for (i in 0 until count) {
            val at = i * 16
            if (b.getInt(at) != 0x66766172) continue
            val offset = b.getInt(at + 8).toLong() and 0xffffffffL
            val length = b.getInt(at + 12).toLong() and 0xffffffffL
            if (length < 16 || !fontRange(offset, length, reader.length)) return null
            return readAxes(reader, offset, length, buffer, b)
        }
        table += count
    }
    return null
}

private fun readAxes(
    reader: FontMetadataReader,
    table: Long,
    length: Long,
    buffer: ByteArray,
    b: ByteBuffer,
): IntRange? {
    if (!reader.read(table, buffer, 16)) return null
    val offset = (b.getShort(4).toInt() and 0xffff).toLong()
    val count = b.getShort(8).toInt() and 0xffff
    val size = b.getShort(10).toInt() and 0xffff
    if (offset < 16 || size < 20 || !fontRange(offset, count.toLong() * size, length)) return null
    var axis = 0
    while (axis < count) {
        val records = minOf(count - axis, (buffer.size / size).coerceAtLeast(1))
        val bytes = if (size > buffer.size) 20 else records * size
        if (!reader.read(table + offset + axis.toLong() * size, buffer, bytes)) return null
        for (i in 0 until records) {
            val at = i * size
            if (b.getInt(at) != 0x77676874) continue
            val min = b.getInt(at + 4) shr 16
            val max = b.getInt(at + 12) shr 16
            return if (min < max) min..max else null
        }
        axis += records
    }
    return null
}
