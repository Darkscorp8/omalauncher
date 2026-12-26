package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class WidgetChecks(
    private val widgets: File,
    private val scope: CoroutineScope,
) {
    private val errors = File(widgets, ".errors")

    /** What `owl-check` reads: per file, the SHA-256 the launcher last compiled, the result and the preview. */
    val dir = File(widgets, ".check")

    val hashes = ConcurrentHashMap<String, String>()

    /** The digest of the shared modules widgets were last compiled against. */
    var libDigest = ""

    /** Error files are written in order: a clear must never land after the error that follows it. */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun reportName(file: File) = file.relativeTo(widgets).invariantSeparatorsPath.replace('/', '-') + ".txt"

    fun error(
        file: File,
        error: String?,
        append: Boolean = false,
    ) {
        val target = File(errors, reportName(file))
        scope.launch(writer) {
            runCatching {
                when {
                    error == null -> target.delete()
                    append -> {
                        errors.mkdirs()
                        val line = "runtime: $error"
                        if (target.length() < 64 shl 10 && (!target.exists() || line !in target.readLines())) target.appendText("$line\n")
                    }
                    else -> {
                        errors.mkdirs()
                        target.writeText(error + "\n")
                    }
                }
            }
        }
    }

    fun retract(
        file: File,
        error: String,
    ) {
        val target = File(errors, reportName(file))
        scope.launch(writer) {
            runCatching {
                if (!target.exists()) return@runCatching
                val lines = target.readLines()
                val kept = lines - "runtime: $error"
                when {
                    kept.size == lines.size -> Unit
                    kept.isEmpty() -> target.delete()
                    else -> target.writeText(kept.joinToString("\n", postfix = "\n"))
                }
            }
        }
    }

    /**
     * Writes .check/<file>.txt for `owl-check`: `sha256 <hash>`, `lib <digest>`, `result ok` or
     * `result error`, and once rendered, `preview <hash> <cells> <pixels>` or
     * `preview-skipped <hash> <why>`, then `screen <hash> <pixels>` for a screen { } and `home <hash> <x> <y> <w> <h> <columns> <rows>`
     * for a tile's cell on home and home's grid. After the error file, in the same order,
     * so a check that sees the hash also sees that version's errors.
     */
    fun result(
        file: File,
        hash: String,
        result: String,
        preview: String? = null,
        lib: String = libDigest,
    ): Job {
        val text = "sha256 $hash\nlib $lib\nresult $result\n" + (preview?.let { "$it\n" } ?: "")
        return scope.launch(writer) {
            runCatching { AtomicFiles.write(File(dir, reportName(file)), text.toByteArray()) }
        }
    }

    fun forget(fileName: String) {
        hashes.remove(fileName)
        File(dir, reportName(File(widgets, fileName))).delete()
        error(File(widgets, fileName), null)
    }
}
