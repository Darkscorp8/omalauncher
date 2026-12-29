package dev.omalauncher.widgets.lang

import java.security.MessageDigest

/** Lowercase hex, as sha256sum prints it. */
fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

private const val HEX_DIGITS = "0123456789abcdef"

fun ByteArray.hex(): String {
    val chars = CharArray(size * 2)
    for (i in indices) {
        val byte = this[i].toInt() and 0xff
        chars[i * 2] = HEX_DIGITS[byte ushr 4]
        chars[i * 2 + 1] = HEX_DIGITS[byte and 0x0f]
    }
    return chars.concatToString()
}
