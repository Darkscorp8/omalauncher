package dev.omalauncher.theme

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.omalauncher.system.readUpTo

class LookReview(
    val file: String?,
    val name: String,
    val description: String,
    val style: Style,
    val problems: List<String>,
)

object LookImports {
    const val MAX_BYTES = 64 * 1024

    private const val NAME_KEY = "name"
    private const val DESCRIPTION_KEY = "description"

    fun read(
        context: Context,
        uri: Uri,
    ): LookReview {
        val fileName = displayName(context, uri) ?: uri.lastPathSegment.orEmpty()
        val bytes =
            runCatching { context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_BYTES + 1) } }.getOrNull()
                ?: return refused(fileName, "$fileName couldn't be read")
        return review(fileName, bytes)
    }

    fun review(
        fileName: String,
        bytes: ByteArray,
    ): LookReview {
        if (!fileName.endsWith(LookPresets.SHARE_SUFFIX)) return refused(fileName, "$fileName isn't a look: its name must end in ${LookPresets.SHARE_SUFFIX}")
        if (bytes.size > MAX_BYTES) return refused(fileName, "$fileName is bigger than ${MAX_BYTES / 1024} KiB")
        val table =
            try {
                Toml.parse(String(bytes, Charsets.UTF_8))
            } catch (e: Toml.Error) {
                return refused(fileName, "$fileName: ${e.message}; nothing in it was applied")
            }
        val stem = fileName.removeSuffix(LookPresets.SHARE_SUFFIX)
        val problems = ArrayList<String>()
        val name =
            when (val typed = table[NAME_KEY]) {
                null -> stem
                is String -> typed.trim().ifEmpty { stem }
                else -> {
                    problems += "$fileName: name must be text; using $stem"
                    stem
                }
            }
        val description = (table[DESCRIPTION_KEY] as? String).orEmpty()
        val style = LookPresets.decode(table, fileName, problems)
        val file = LookPresets.fileName(name)
        if (file == null) {
            problems += "$fileName: \"$name\" doesn't make a file name (latin letters, digits, dots and dashes); not saved"
        }
        return LookReview(file, name, description, style, problems)
    }

    fun save(
        store: StyleStore,
        review: LookReview,
    ) {
        val file = checkNotNull(review.file) { "a refused look has no file to save into" }
        store.savePreset(file, LookPresets.encode(review.name, review.description, review.style, onlySet = true))
    }

    private fun refused(
        fileName: String,
        problem: String,
    ) = LookReview(file = null, name = fileName.removeSuffix(LookPresets.SHARE_SUFFIX), description = "", style = Style(), problems = listOf(problem))

    private fun displayName(
        context: Context,
        uri: Uri,
    ): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) } else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
}
