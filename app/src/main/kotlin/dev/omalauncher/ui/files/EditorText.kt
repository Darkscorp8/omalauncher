package dev.omalauncher.ui.files

import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import dev.omalauncher.storage.extension

/** A text field lays out all of its text, and that gets slow: files past this go to micro. */
internal const val EDITOR_MAX_BYTES = 1L shl 20

internal sealed interface EditorFile {
    data class Text(
        val text: String,
        val crlf: Boolean,
        val version: String,
    ) : EditorFile

    data object TooBig : EditorFile

    data object Binary : EditorFile
}

internal fun readEditorFile(file: File): EditorFile {
    if (!file.exists()) return EditorFile.Text("", crlf = false, version = sha256Hex(ByteArray(0)))
    if (file.length() > EDITOR_MAX_BYTES) return EditorFile.TooBig
    val bytes = file.readBytes()
    if (bytes.any { it == 0.toByte() }) return EditorFile.Binary
    val text =
        try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            return EditorFile.Binary
        }
    val crlf = "\r\n" in text
    return EditorFile.Text(if (crlf) text.replace("\r\n", "\n") else text, crlf, sha256Hex(bytes))
}

internal fun encodeEditorText(
    text: String,
    crlf: Boolean,
): ByteArray = (if (crlf) text.replace("\n", "\r\n") else text).toByteArray()

internal fun indentUnit(text: String): String {
    var narrowest = Int.MAX_VALUE
    var i = 0
    while (i < text.length) {
        if (text[i] == '\t') return "\t"
        val start = i
        while (i < text.length && text[i] == ' ') i++
        val spaces = i - start
        if (i < text.length && text[i] != '\r' && text[i] != '\n' && spaces in 1 until narrowest) narrowest = spaces
        while (i < text.length && text[i] != '\r' && text[i] != '\n') i++
        if (i < text.length && text[i++] == '\r' && i < text.length && text[i] == '\n') i++
    }
    return " ".repeat(if (narrowest in 2..8) narrowest else 2)
}

internal val GIT_MESSAGES = setOf("COMMIT_EDITMSG", "TAG_EDITMSG", "MERGE_MSG", "SQUASH_MSG", "EDIT_DESCRIPTION")

internal fun isTransient(path: String) = path.startsWith("/tmp/") || path.substringAfterLast('/') in GIT_MESSAGES

internal fun isProse(name: String) = name in GIT_MESSAGES || extension(name) in setOf("md", "txt")

internal fun lineStarts(text: CharSequence): IntArray {
    var count = 1
    for (c in text) if (c == '\n') count++
    val starts = IntArray(count)
    var i = 1
    for ((offset, c) in text.withIndex()) if (c == '\n') starts[i++] = offset + 1
    return starts
}

internal fun lineStartOffset(
    text: CharSequence,
    line: Int,
): Int {
    if (line <= 1) return 0
    var current = 1
    for (i in text.indices) {
        if (text[i] == '\n') {
            current++
            if (current == line) return i + 1
        }
    }
    return text.length
}

internal fun findMatch(
    text: CharSequence,
    query: String,
    from: Int,
    backward: Boolean = false,
): Int? {
    if (query.isEmpty()) return null
    val s = text.toString()
    val hit =
        if (backward) {
            s.lastIndexOf(query, from - 1, ignoreCase = true).takeIf { from > 0 && it >= 0 } ?: s.lastIndexOf(query, ignoreCase = true)
        } else {
            s.indexOf(query, from, ignoreCase = true).takeIf { it >= 0 } ?: s.indexOf(query, ignoreCase = true)
        }
    return hit.takeIf { it >= 0 }
}
