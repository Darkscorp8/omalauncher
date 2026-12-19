package dev.omalauncher.linux

import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * Ends a proot started with [Proot.process] and every guest process under it. [Process.destroy] only sends
 * SIGTERM, which proot ignores, so a stream or a hung shell kept running after the launcher let go of it; and
 * a SIGKILLed proot leaves its tracees running on untraced (a `while :; do echo; done` spins at full speed), so
 * each process in the tree is SIGKILLed, children before the proot that would otherwise reap them.
 */
fun killTree(process: Process) {
    val root = pidOf(process)
    if (root != null && process.isAlive) {
        killTree(root)
    } else {
        // The proot died on its own (killed by Android, say) while its guest ran a command: that command's
        // processes went to init, out of the tree, and spin untraced until the phone restarts (#317).
        killUntracedGuests()
    }
    process.destroy()
}

internal fun killTree(
    root: Int,
    proc: File = ProcFs.ROOT,
    kill: (Int) -> Unit = ::sigkill,
) {
    // A few rounds: a shell may fork a new child between reading /proc and the kill.
    repeat(3) {
        val tree = descendants(root, proc)
        if (tree.isEmpty()) return@repeat
        for (pid in tree) kill(pid)
    }
    kill(root)
}

/**
 * SIGKILLs every guest process no proot traces any more. Proot never lets go of a live tracee (a guest's own
 * PTRACE_DETACH is emulated), so one without a tracer is always left from a proot that died.
 */
internal fun killUntracedGuests(
    proc: File = ProcFs.ROOT,
    exe: (File) -> String? = ProcFs::exe,
    kill: (Int) -> Unit = ::sigkill,
) {
    for (pid in ProcFs.pids(proc)) {
        val dir = File(proc, pid.toString())
        if (untracedGuest(exe(dir), ProcFs.status(dir))) kill(pid)
    }
}

internal fun untracedGuest(
    exe: String?,
    status: ProcStatus?,
): Boolean {
    if (exe == null || status == null || !exe.endsWith("/libproot-loader.so")) return false
    return status.tracerPid == 0
}

internal fun sigkill(pid: Int) {
    runCatching { Os.kill(pid, OsConstants.SIGKILL) }
}

/** Android's Process says its pid only in its text, "Process[pid=1234, hasExited=false]". */
private fun pidOf(process: Process): Int? = Regex("""pid=(\d+)""").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()

internal fun descendants(
    root: Int,
    proc: File = ProcFs.ROOT,
): List<Int> {
    val children = HashMap<Int, MutableList<Int>>()
    for (pid in ProcFs.pids(proc)) {
        val dir = File(proc, pid.toString())
        val ppid = ProcFs.stat(dir)?.ppid ?: continue
        children.getOrPut(ppid) { ArrayList() }.add(pid)
        val tracer = ProcFs.status(dir)?.tracerPid ?: 0
        if (tracer > 0 && tracer != ppid) children.getOrPut(tracer) { ArrayList() }.add(pid)
    }
    val out = LinkedHashSet<Int>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        for (c in children[queue.removeFirst()].orEmpty()) {
            if (out.add(c)) queue.add(c)
        }
    }
    return out.toList()
}
