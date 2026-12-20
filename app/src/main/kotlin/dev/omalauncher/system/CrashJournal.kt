package dev.omalauncher.system

import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class CrashJournal(
    val dir: File,
    val version: String,
    private val device: String,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    enum class Kind(
        val wire: String,
    ) {
        CRASH("crash"),
        ANR("anr"),
        NATIVE("native"),
        LOW_MEMORY("low-memory"),
        RESOURCES("resources"),
        START_FAILED("start-failed"),
        ;

        companion object {
            fun of(wire: String) = entries.firstOrNull { it.wire == wire }
        }
    }

    class Report(
        val file: File,
        val kind: Kind,
        val atMs: Long,
        val headline: String,
    )

    class Exit(
        val atMs: Long,
        val kind: Kind,
        val process: String,
        val description: String,
        val trace: String?,
        val version: String?,
    )

    @AnyThread
    fun recordCrash(
        thread: Thread,
        error: Throwable,
        process: String,
        atMs: Long = System.currentTimeMillis(),
    ) {
        write(Kind.CRASH, atMs, version, process, "thread: ${thread.name}", error.stackTraceToString())
    }

    @WorkerThread
    fun recordExits(exits: List<Exit>) {
        val since = watermark()
        val fresh = exits.filter { it.atMs > since }.sortedBy { it.atMs }
        if (fresh.isEmpty()) return
        val ours = reports().filter { it.kind == Kind.CRASH }.map { it.atMs }
        for (exit in fresh) {
            if (exit.kind == Kind.CRASH && ours.any { exit.atMs - it in 0..MATCH_MS }) continue
            write(exit.kind, exit.atMs, exit.version ?: UNKNOWN_VERSION, exit.process, "android: ${exit.description}", exit.trace?.take(MAX_TRACE_CHARS))
        }
        Versioned.writeFile(File(dir, WATERMARK), VERSION, JSONObject().put("last", fresh.last().atMs))
    }

    fun reports(): List<Report> =
        dir
            .listFiles()
            .orEmpty()
            .mapNotNull { file -> parse(file) }
            .sortedByDescending { it.atMs }

    fun text(report: Report): String = report.file.readText()

    fun clear() {
        reports().forEach { it.file.delete() }
    }

    private fun parse(file: File): Report? {
        val match = NAME.matchEntire(file.name) ?: return null
        val kind = Kind.of(match.groupValues[2]) ?: return null
        val headline = file.useLines { lines -> lines.dropWhile { it.isNotEmpty() }.drop(1).firstOrNull().orEmpty() }
        return Report(file, kind, match.groupValues[1].toLong(), headline)
    }

    private fun watermark(): Long = Versioned.readFile(File(dir, WATERMARK), VERSION)?.optLong("last") ?: 0L

    private fun write(
        kind: Kind,
        atMs: Long,
        version: String,
        process: String,
        context: String,
        body: String?,
    ) {
        val stack = body?.trimEnd()?.ifEmpty { null }
        val text =
            buildString {
                appendLine("kind: ${kind.wire}")
                appendLine("time: ${STAMP.format(Instant.ofEpochMilli(atMs).atZone(zone))}")
                appendLine("version: $version")
                appendLine(device)
                appendLine("process: $process")
                if (stack != null) appendLine(context)
                appendLine()
                appendLine(stack ?: context)
            }
        AtomicFiles.write(File(dir, "$atMs-${kind.wire}.txt"), text.toByteArray())
        reports().drop(KEEP).forEach { it.file.delete() }
    }

    companion object {
        const val DIR = "crashes"
        const val KEEP = 50
        private const val VERSION = 1
        private const val WATERMARK = "exits.json"
        private const val MATCH_MS = 10_000L
        private const val MAX_TRACE_CHARS = 512 * 1024
        const val MAX_VERSION_BYTES = 128
        private const val UNKNOWN_VERSION = "unknown, a build without the crash journal"
        private val NAME = Regex("""(\d+)-([a-z-]+)\.txt""")
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")
    }
}
