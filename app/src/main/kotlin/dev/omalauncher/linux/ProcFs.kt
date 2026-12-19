package dev.omalauncher.linux

import android.system.Os
import android.system.OsConstants
import java.io.File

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

    private val WHITESPACE = Regex("\\s+")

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

    fun stat(dir: File): ProcStat? {
        val text = statText(dir) ?: return null
        val fields = fieldsAfterName(text)
        val ppid = fields.getOrNull(1)?.toIntOrNull() ?: return null
        val utime = fields.getOrNull(11)?.toLongOrNull()
        val stime = fields.getOrNull(12)?.toLongOrNull()
        return ProcStat(
            ppid = ppid,
            state = fields[0],
            comm = text.substringAfter('(').substringBeforeLast(')'),
            startTimeTicks = fields.getOrNull(19)?.toLongOrNull(),
            cpuTicks = if (utime != null && stime != null) utime + stime else null,
        )
    }

    fun status(dir: File): ProcStatus? {
        val lines = runCatching { File(dir, "status").readLines() }.getOrNull() ?: return null
        fun value(key: String) = lines.firstOrNull { it.startsWith(key) }?.removePrefix(key)?.trim()?.split(WHITESPACE)?.firstOrNull()
        return ProcStatus(
            uid = value("Uid:")?.toIntOrNull(),
            tracerPid = value("TracerPid:")?.toIntOrNull(),
            rssKb = value("VmRSS:")?.toLongOrNull(),
        )
    }

    fun argv(dir: File): List<String>? =
        runCatching { File(dir, "cmdline").readBytes() }
            .getOrNull()
            ?.toString(Charsets.UTF_8)
            ?.split('\u0000')
            ?.dropLastWhile { it.isEmpty() }

    fun exe(dir: File): String? = runCatching { Os.readlink(File(dir, "exe").path) }.getOrNull()

    private fun statText(dir: File): String? = runCatching { File(dir, "stat").readText() }.getOrNull()

    private fun fieldsAfterName(text: String): List<String> = text.substringAfterLast(')').trim().split(' ')
}
