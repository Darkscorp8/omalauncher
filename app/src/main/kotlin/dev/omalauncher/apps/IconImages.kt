package dev.omalauncher.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.omalauncher.storage.AtomicFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

object IconImages {
    const val MAX_BYTES = 2 * 1024 * 1024

    private const val STORED_SIDE = 512

    private const val MAX_SIDE = 4096

    private const val CHUNK = 64 * 1024

    enum class Format { PNG, JPEG, WEBP }

    private val STORED = Regex("[0-9a-f]{32}\\.png")

    fun formatOf(bytes: ByteArray): Format? =
        when {
            bytes.size >= 8 && bytes.copyOf(8).contentEquals(PNG_SIGNATURE) -> Format.PNG
            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> Format.JPEG
            bytes.size >= 12 && bytes.copyOfRange(0, 4).contentEquals(RIFF) && bytes.copyOfRange(8, 12).contentEquals(WEBP) -> Format.WEBP
            else -> null
        }

    fun isStoredName(name: String) = STORED.matches(name)

    fun newStoredName() = UUID.randomUUID().toString().replace("-", "") + ".png"

    fun store(
        dir: File,
        bytes: ByteArray,
    ): String? {
        if (bytes.size > MAX_BYTES || formatOf(bytes) == null) return null
        val bitmap = decodeBounded { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) } ?: return null
        val name = newStoredName()
        return runCatching {
            AtomicFiles.write(File(dir, name)) { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
            name
        }.getOrNull()
    }

    fun readLimited(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(CHUNK)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_BYTES) return null
            out.write(chunk, 0, n)
        }
    }

    fun decode(file: File): Bitmap? = runCatching { decodeBounded { BitmapFactory.decodeFile(file.path, it) } }.getOrNull()

    private fun decodeBounded(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        check(decode(bounds) == null) { "decoding only the bounds returned pixels" }
        val side = maxOf(bounds.outWidth, bounds.outHeight)
        if (side <= 0 || side > MAX_SIDE) return null
        val sample = Integer.highestOneBit(maxOf(1, side / STORED_SIDE))
        return decode(BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val RIFF = "RIFF".toByteArray()
    private val WEBP = "WEBP".toByteArray()
}
