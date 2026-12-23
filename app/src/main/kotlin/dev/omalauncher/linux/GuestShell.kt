package dev.omalauncher.linux

import dev.omalauncher.system.Admission
import dev.omalauncher.system.AdmissionStats
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.blockingIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.Writer
import java.util.concurrent.atomic.AtomicBoolean

/** What a guest command printed, kept apart, and how it exited (124: timed out). */
data class ShellResult(
    val out: String,
    val err: String,
    val code: Int,
) {
    val timedOut get() = code == 124
}

class GuestShell internal constructor(
    private val start: () -> Process,
    private val kill: (Process) -> Unit,
) {
    constructor(
        proot: Proot,
        owner: GuestOwner,
    ) : this({ proot.process("exec bash --noprofile --norc", owner).start() }, ::killTree)

    private val mutex = Mutex()
    private val lock = Any()
    private var process: Process? = null
    private var stdin: Writer? = null
    private var stdout: BufferedReader? = null
    private var counter = 0

    /**
     * Runs [command]. If the shell died, it restarts; with [retry] the command
     * then runs again, which is only safe for commands without side effects.
     */
    suspend fun run(
        command: String,
        timeoutSeconds: Int = 10,
        retry: Boolean = true,
        interruptible: Boolean = true,
    ): ShellResult =
        mutex.withLock {
            val aborted = AtomicBoolean(false)
            val attempt = {
                try {
                    exec(command, timeoutSeconds, aborted)
                } catch (e: Exception) {
                    stop()
                    if (!retry || aborted.get()) throw e
                    exec(command, timeoutSeconds, aborted)
                }
            }
            if (interruptible) {
                blockingIo(abort = { aborted.set(true); stop() }, block = attempt)
            } else {
                withContext(Dispatchers.IO) { attempt() }
            }
        }

    private fun exec(
        command: String,
        timeoutSeconds: Int,
        aborted: AtomicBoolean,
    ): ShellResult {
        ensureStarted(aborted)
        val marker = "__omarchy_done_${counter++}__"
        stdin!!.apply {
            write(guestScript(command, timeoutSeconds, marker))
            flush()
        }
        val out = StringBuilder()
        var code: Int
        while (true) {
            val line = readLine()
            if (line.startsWith("$marker ")) {
                code = line.substringAfter(' ').toIntOrNull() ?: -1
                break
            }
            out.appendLine(line)
        }
        val err = StringBuilder()
        while (true) {
            val line = readLine()
            if (line == marker) break
            err.appendLine(line)
        }
        return ShellResult(out.toString().trimEnd(), err.toString().trim(), code)
    }

    private fun readLine() = stdout!!.readLine() ?: error("guest shell exited")

    private fun ensureStarted(aborted: AtomicBoolean) {
        synchronized(lock) {
            if (aborted.get()) throw IOException("the command was cancelled before its shell started")
            if (process?.isAlive == true) return
            val p = start()
            process = p
            stdin = p.outputStream.bufferedWriter()
            stdout = p.inputStream.bufferedReader()
            stdin!!.apply {
                write("__err=/tmp/.guest-shell-err-\$\$ __out=/tmp/.guest-shell-out-\$\$\n")
                flush()
            }
        }
    }

    private fun stop() {
        val p = synchronized(lock) { process.also { process = null } } ?: return
        kill(p)
    }
}

private const val MAX_OUT_KB = 4096

private const val BACKGROUND_WAIT_S = 1

/**
 * bash: a process [command] leaves in the background keeps the pipe to cat open, so only [BACKGROUND_WAIT_S] is waited for
 * its end. head and dd would hold back or cut off small writes. Files such a process still writes to are replaced.
 */
internal fun guestScript(
    command: String,
    timeoutSeconds: Int,
    marker: String,
): String =
    "exec 3< <({ { timeout $timeoutSeconds bash -c ${shellQuote(command)} </dev/null 2>\"\$__err\" 4>&-; printf '%d\\n' \"\$?\" >&4; } | " +
        "(trap '' XFSZ; ulimit -f $MAX_OUT_KB; exec cat >\"\$__out\"); } 4>&1 2>/dev/null); " +
        "read -r __code <&3; read -t $BACKGROUND_WAIT_S -r _ <&3; __left=\$?; exec 3<&-; " +
        "cat \"\$__out\"; printf '\\n%s %d\\n' $marker \"\${__code:--1}\"; " +
        "head -c 8192 \"\$__err\"; printf '\\n%s\\n' $marker; " +
        "[ \$__left -gt 128 ] && rm -f \"\$__out\" \"\$__err\"\n"

class ShellPool internal constructor(
    size: Int,
    reserved: Int,
    newShell: () -> GuestShell,
    private val guestPriority: GuestPriorityController? = null,
) {
    constructor(
        proot: Proot,
        owner: GuestOwner,
        size: Int,
        reserved: Int,
        guestPriority: GuestPriorityController? = null,
    ) : this(size, reserved, { GuestShell(proot, owner) }, guestPriority)

    private val admission =
        Admission(
            name = "guest-commands",
            slots = size,
            reserved = reserved,
            maxDeferred = MAX_DEFERRED_COMMANDS,
            agingNanos = AGING_NANOS,
            deferrableCap = { guestPriority?.effectiveShellDeferrableCap(size, reserved) ?: (size - reserved) },
        )

    init {
        guestPriority?.addListener { admission.nudge() }
    }
    private val idle = Channel<GuestShell>(size).apply { repeat(size) { trySend(newShell()) } }

    fun stats(): AdmissionStats = admission.stats()

    suspend fun run(
        command: String,
        priority: WorkPriority,
        timeoutSeconds: Int = 10,
        retry: Boolean = true,
    ): ShellResult =
        admission.run(priority) {
            val shell = idle.receive()
            try {
                shell.run(command, timeoutSeconds, retry)
            } finally {
                idle.trySend(shell)
            }
        }
}

private const val MAX_DEFERRED_COMMANDS = 32
private const val AGING_NANOS = 5_000_000_000L
