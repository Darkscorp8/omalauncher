package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class Header(
    val salt: ByteArray?,
    val iterations: Int,
) {
    val bytes: ByteArray by lazy {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.write(BackupFormat.MAGIC)
            data.writeByte(BackupFormat.ENVELOPE)
            if (salt == null) {
                data.writeByte(PLAIN)
            } else {
                data.writeByte(PASSPHRASE)
                data.write(salt)
                data.writeInt(iterations)
            }
        }
        out.toByteArray()
    }

    fun key(passphrase: CharArray): SecretKey {
        requireNotNull(salt)
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        val material = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(material, "AES")
    }

    companion object {
        const val PLAIN = 0
        const val PASSPHRASE = 1
        private const val KEY_BITS = 256

        fun read(input: InputStream): Header =
            try {
                val data = DataInputStream(input)
                val magic = ByteArray(BackupFormat.MAGIC.size).also(data::readFully)
                if (!magic.contentEquals(BackupFormat.MAGIC)) throw BackupException(Reason.NOT_A_BACKUP, "this is not an omalauncher backup")
                val version = data.readUnsignedByte()
                if (version > BackupFormat.ENVELOPE) throw BackupException(Reason.NEWER_FORMAT, "this backup is format $version: it needs a newer launcher")
                if (version != BackupFormat.ENVELOPE) throw BackupException(Reason.NOT_A_BACKUP, "unknown envelope version $version")
                when (data.readUnsignedByte()) {
                    PLAIN -> Header(null, 0)
                    PASSPHRASE -> {
                        val salt = ByteArray(BackupFormat.SALT_BYTES).also(data::readFully)
                        val iterations = data.readInt()
                        if (iterations !in 1..BackupFormat.MAX_ITERATIONS) throw BackupException(Reason.DAMAGED, "the key setup count $iterations is out of range")
                        Header(salt, iterations)
                    }
                    else -> throw BackupException(Reason.NOT_A_BACKUP, "unknown encryption mode")
                }
            } catch (e: EOFException) {
                throw BackupException(Reason.NOT_A_BACKUP, "the file is too short to be a backup")
            }
    }
}

internal fun cipher(
    mode: Int,
    key: SecretKey,
    header: ByteArray,
    index: Long,
    last: Boolean,
): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(BackupFormat.TAG_BYTES * 8, nonce(index, last)))
        updateAAD(header)
    }

private fun nonce(
    index: Long,
    last: Boolean,
): ByteArray = ByteBuffer.allocate(12).putLong(index).put(11, if (last) 1 else 0).array()

internal class ChunkEncryptor(
    private val out: OutputStream,
    private val key: SecretKey,
    private val header: ByteArray,
) : OutputStream() {
    private val buffer = ByteArray(BackupFormat.CHUNK_BYTES)
    private var filled = 0
    private var index = 0L
    private var closed = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        var from = off
        var left = len
        while (left > 0) {
            if (filled == buffer.size) emit(last = false)
            val n = minOf(left, buffer.size - filled)
            System.arraycopy(b, from, buffer, filled, n)
            filled += n
            from += n
            left -= n
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            emit(last = true)
        } finally {
            out.close()
        }
    }

    private fun emit(last: Boolean) {
        val ciphertext = cipher(Cipher.ENCRYPT_MODE, key, header, index, last).doFinal(buffer, 0, filled)
        out.write(ciphertext)
        index++
        filled = 0
    }
}

internal class ChunkDecryptor(
    private val input: InputStream,
    private val key: SecretKey,
    private val header: ByteArray,
) : InputStream() {
    private var pending = readPart()
    private var plain = ByteArray(0)
    private var pos = 0
    private var index = 0L
    private var done = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        if (len == 0) return 0
        while (pos == plain.size) {
            if (done) return -1
            nextPart()
        }
        val n = minOf(len, plain.size - pos)
        System.arraycopy(plain, pos, b, off, n)
        pos += n
        return n
    }

    private fun nextPart() {
        val part = pending
        val after = readPart()
        val last = after.isEmpty()
        if (!last && part.size != BackupFormat.CHUNK_BYTES + BackupFormat.TAG_BYTES) {
            throw BackupException(Reason.DAMAGED, "a part of the backup is cut short")
        }
        plain = decrypt(part, last)
        pos = 0
        index++
        pending = after
        done = last
    }

    private fun decrypt(
        part: ByteArray,
        last: Boolean,
    ): ByteArray {
        if (part.size < BackupFormat.TAG_BYTES) throw BackupException(Reason.DAMAGED, "a part of the backup is too short")
        return try {
            cipher(Cipher.DECRYPT_MODE, key, header, index, last).doFinal(part)
        } catch (e: AEADBadTagException) {
            if (index == 0L) {
                throw BackupException(Reason.PASSPHRASE_WRONG, "the passphrase is wrong, or the backup is damaged")
            }
            throw BackupException(Reason.DAMAGED, "part $index of the backup does not authenticate")
        }
    }

    private fun readPart(): ByteArray {
        val buf = ByteArray(BackupFormat.CHUNK_BYTES + BackupFormat.TAG_BYTES)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return buf.copyOf(n)
    }
}
