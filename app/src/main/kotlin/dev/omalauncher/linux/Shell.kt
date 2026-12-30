package dev.omalauncher.linux

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.widgets.lang.shQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** [s] as one single-quoted shell word; the owl language's `sh()` quotes the same way. */
fun shellQuote(s: String) = shQuote(s)

/**
 * [refresh] re-downloads the package databases even if pacman thinks they're current: mirrors lag each other, and a
 * database from one names versions another no longer has.
 */
fun pacmanInstall(
    packages: Collection<String>,
    refresh: Boolean = false,
) = "pacman -Sy${if (refresh) "y" else ""}u --noconfirm --needed ${packages.joinToString(" ") { shellQuote(it) }} && $CLEAN_PACMAN_CACHE"

/** `pacman -Scc --noconfirm` answers its "remove all?" prompt with the default, No, so delete directly. */
const val CLEAN_PACMAN_CACHE = "rm -rf /var/cache/pacman/pkg/*"

sealed interface JobState {
    data object Idle : JobState

    data class Working(
        @StringRes val action: Int,
        val log: List<String>,
    ) : JobState

    data class Failed(
        val log: List<String>,
    ) : JobState
}

/**
 * The last [max] lines of a command's output, with progress bars kept at their latest state. A terminal's
 * bar redraws with carriage returns. Without a terminal, mise prints a whole new frame every few seconds: a
 * bar line and an indented line per tool under it; each frame replaces the one before.
 */
class OutputTail(
    private val max: Int = 200,
) {
    private val lines = ArrayDeque<String>()

    private var dropped = 0

    private var frame: IntRange? = null

    private var inFrame = false

    private var redrawing = false

    fun add(raw: String): Boolean {
        val redraw = raw.endsWith('\r')
        var textEnd = raw.length
        while (textEnd > 0 && raw[textEnd - 1] == '\r') textEnd--
        val drawnStart = raw.lastIndexOf('\r', textEnd - 1) + 1
        var start = drawnStart
        while (start < textEnd && raw[start].isWhitespace()) start++
        while (textEnd > start && raw[textEnd - 1].isWhitespace()) textEnd--
        if (start == textEnd) {
            if (!redraw) redrawing = false
            return false
        }
        val text = raw.substring(start, textEnd)
        if (redrawing) {
            lines.removeLastOrNull()
            frame = frame?.let { it.first..minOf(it.last, end - 1) }?.takeUnless { it.isEmpty() }
        }
        redrawing = redraw
        when {
            hasProgressBar(text) -> {
                frame?.let { removeRange(it) }
                frame = end..end
                inFrame = true
            }
            inFrame && raw[drawnStart].isWhitespace() -> frame = frame?.let { it.first..end }
            else -> inFrame = false
        }
        lines.addLast(text)
        while (lines.size > max) {
            lines.removeFirst()
            dropped++
        }
        return true
    }

    private val end get() = dropped + lines.size

    private fun removeRange(range: IntRange) {
        val from = (range.first - dropped).coerceAtLeast(0)
        val to = (range.last - dropped).coerceAtMost(lines.size - 1)
        for (i in to downTo from) lines.removeAt(i)
    }

    fun toList() = lines.toList()

    fun clear() {
        lines.clear()
        dropped = 0
        frame = null
        inFrame = false
        redrawing = false
    }

    override fun toString() = lines.joinToString("\n")

    private companion object {
        fun hasProgressBar(text: String): Boolean {
            var run = 0
            for (c in text) {
                if (c in '░'..'▓' || c in '█'..'▏' || c == '━') {
                    if (++run == 4) return true
                } else {
                    run = 0
                }
            }
            return false
        }
    }
}

fun Proot.run(
    script: String,
    owner: GuestOwner,
    keepChildren: Boolean = false,
    onLine: (String) -> Unit = {},
): Int = runProcess(process(script, owner, keepChildren), onLine)

fun Proot.runArgv(
    argv: List<String>,
    owner: GuestOwner,
    keepChildren: Boolean = false,
    onLine: (String) -> Unit = {},
): Int = runProcess(processArgv(argv, owner, keepChildren), onLine)

private fun runProcess(
    command: GuestCommand,
    onLine: (String) -> Unit,
): Int {
    val process = command.start()
    process.inputStream.bufferedReader().use { forEachOutputLine(it, onLine) }
    return process.waitFor()
}

internal fun forEachOutputLine(
    reader: java.io.Reader,
    onLine: (String) -> Unit,
) {
    val line = StringBuilder()
    val chars = CharArray(8192)
    while (true) {
        val count = reader.read(chars)
        if (count < 0) break
        var start = 0
        for (i in 0 until count) {
            val c = chars[i]
            if (c != '\n' && c != '\r') continue
            val end = if (c == '\r') i + 1 else i
            if (line.isEmpty()) {
                onLine(String(chars, start, end - start))
            } else {
                line.append(chars, start, end - start)
                onLine(line.toString())
                line.clear()
            }
            start = i + 1
        }
        if (start < count) line.append(chars, start, count - start)
    }
    if (line.isNotEmpty()) onLine(line.toString())
}

fun Proot.runJob(
    script: String,
    owner: GuestOwner,
    tail: OutputTail = OutputTail(),
    report: (List<String>) -> Unit = {},
): Pair<Boolean, OutputTail> {
    val ok =
        runCatching { run(script, owner) { if (tail.add(it)) report(tail.toList()) } == 0 }
            .getOrElse {
                tail.add(it.message ?: it.toString())
                false
            }
    return ok to tail
}

suspend fun Proot.trackedJob(
    @StringRes action: Int,
    script: String,
    owner: GuestOwner,
    lock: Mutex? = null,
    publish: (JobState) -> Unit,
): Pair<Boolean, OutputTail> {
    if (lock != null) publish(JobState.Working(R.string.linux_job_waiting, emptyList()))
    val job: suspend () -> Pair<Boolean, OutputTail> = {
        withContext(Dispatchers.IO) {
            publish(JobState.Working(action, emptyList()))
            val first = runJob(script, owner) { publish(JobState.Working(action, it)) }
            val result =
                if (!first.first && Mirrors.downloadFailed(first.second.toList()) && Mirrors.rotate(rootfs, first.second.toList())) {
                    runJob(script, owner, first.second) { publish(JobState.Working(action, it)) }
                } else {
                    first
                }
            result.also { (ok, tail) ->
                publish(if (ok) JobState.Idle else JobState.Failed(tail.toList()))
            }
        }
    }
    return if (lock != null) lock.withLock { job() } else job()
}
