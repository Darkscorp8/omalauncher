package dev.omalauncher.linux

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.Reader
import java.io.StringWriter

internal data class ProcStat(
    val ppid: Int,
    val state: String,
    val comm: String,
    val startTimeTicks: Long?,
    val cpuTicks: Long?,
)

internal data class ProcStatus(
    val uid: Int?,
    val tracerPid: Int?,
    val rssKb: Long?,
)

internal object ProcFs {
    val ROOT = File("/proc")

    val clockTicksPerSecond: Long by lazy { Os.sysconf(OsConstants._SC_CLK_TCK) }

    fun pids(proc: File = ROOT): List<Int> = proc.listFiles().orEmpty().mapNotNull { it.name.toIntOrNull() }

    fun uptimeTicks(
        proc: File = ROOT,
        ticksPerSecond: Long = clockTicksPerSecond,
    ): Long? =
        runCatching { File(proc, "uptime").readText().substringBefore(' ').toDouble() }
            .getOrNull()
            ?.let { (it * ticksPerSecond).toLong() }

    fun statFields(dir: File): List<String>? = statText(dir)?.let(::fieldsAfterName)

    fun stat(dir: File): ProcStat? = statText(dir)?.let(::parseStat)

    internal fun parseStat(text: String): ProcStat? {
        var start = text.lastIndexOf(')') + 1
        var end = text.length
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        var ppid: Int? = null
        var state = ""
        var utime: Long? = null
        var stime: Long? = null
        var startTime: Long? = null
        for (field in 0..19) {
            val space = text.indexOf(' ', start)
            val stop = if (space < 0 || space > end) end else space
            when (field) {
                0 -> state = text.substring(start, stop)
                1 -> ppid = text.substring(start, stop).toIntOrNull() ?: return null
                11 -> utime = text.substring(start, stop).toLongOrNull()
                12 -> stime = text.substring(start, stop).toLongOrNull()
                19 -> startTime = text.substring(start, stop).toLongOrNull()
            }
            if (stop == end) break
            start = stop + 1
        }
        return ProcStat(
            ppid = ppid ?: return null,
            state = state,
            comm = text.substringAfter('(').substringBeforeLast(')'),
            startTimeTicks = startTime,
            cpuTicks = if (utime != null && stime != null) utime + stime else null,
        )
    }

    fun status(dir: File): ProcStatus? =
        runCatching { File(dir, "status").readProcText(2048) }.getOrNull()?.let(::parseStatus)

    internal fun parseStatus(text: String): ProcStatus {
        var uid: Int? = null
        var tracerPid: Int? = null
        var rssKb: Long? = null
        var uidSeen = false
        var tracerSeen = false
        var rssSeen = false
        var start = 0
        while (start < text.length && !(uidSeen && tracerSeen && rssSeen)) {
            var end = start
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            fun value(key: String): String {
                var first = start + key.length
                var last = end
                while (first < last && text[first].isWhitespace()) first++
                while (last > first && text[last - 1].isWhitespace()) last--
                var tokenEnd = first
                while (tokenEnd < last && text[tokenEnd] != ' ' && text[tokenEnd] !in '\t'..'\r') tokenEnd++
                return text.substring(first, tokenEnd)
            }
            when {
                !uidSeen && text.startsWith("Uid:", start) -> {
                    uidSeen = true
                    uid = value("Uid:").toIntOrNull()
                }
                !tracerSeen && text.startsWith("TracerPid:", start) -> {
                    tracerSeen = true
                    tracerPid = value("TracerPid:").toIntOrNull()
                }
                !rssSeen && text.startsWith("VmRSS:", start) -> {
                    rssSeen = true
                    rssKb = value("VmRSS:").toLongOrNull()
                }
            }
            if (end == text.length) break
            start = end + 1
            if (text[end] == '\r' && start < text.length && text[start] == '\n') start++
        }
        return ProcStatus(uid, tracerPid, rssKb)
    }

    fun argv(dir: File): List<String>? =
        runCatching { File(dir, "cmdline").readBytes() }
            .getOrNull()
            ?.toString(Charsets.UTF_8)
            ?.split('\u0000')
            ?.dropLastWhile { it.isEmpty() }

    fun exe(dir: File): String? = runCatching { Os.readlink(File(dir, "exe").path) }.getOrNull()

    private fun statText(dir: File): String? = runCatching { File(dir, "stat").readProcText(256) }.getOrNull()

    private fun fieldsAfterName(text: String): List<String> = text.substringAfterLast(')').trim().split(' ')
}

private fun File.readProcText(bufferSize: Int): String = reader().use { it.readProcText(bufferSize) }

internal fun Reader.readProcText(bufferSize: Int): String =
    StringWriter().also { copyTo(it, bufferSize) }.toString()
