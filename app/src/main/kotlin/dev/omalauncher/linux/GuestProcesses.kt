package dev.omalauncher.linux

import android.os.Process as AndroidProcess
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface GuestOwner {
    data class Run(val runId: String) : GuestOwner

    data class Terminal(val windowId: String) : GuestOwner

    data class Voice(val sessionId: String) : GuestOwner

    data class WidgetStream(val widgetId: String) : GuestOwner

    data class WidgetAction(val widgetId: String?) : GuestOwner

    data class AppWindow(val app: String) : GuestOwner

    data class System(val subsystem: Subsystem) : GuestOwner
}

enum class Subsystem {
    SETUP,
    COMPUTER_LINK,
    DEVICE_SYNC,
    PACKAGES,
    DIAGNOSTICS,
    BACKUP,
    AUDIO,
    SESSION_BUS,
    UPDATES,
    AGENT_INSTALL,
    GPU,
    FONTS,
    THEME,
    TERMINAL_LOOK,
}

data class GuestRef(
    val pid: Int,
    val startTimeTicks: Long,
)

data class GuestProcess(
    val pid: Int,
    val ppid: Int,
    val tracerPid: Int,
    val command: String,
    val state: String,
    val startTimeTicks: Long,
    val cpuTicks: Long,
    val rssKb: Long?,
) {
    val ref: GuestRef get() = GuestRef(pid, startTimeTicks)
}

data class GuestNode(
    val process: GuestProcess,
    val detached: Boolean,
    val children: List<GuestNode>,
)

sealed interface GuestGroup {
    val roots: List<GuestNode>
}

data class OwnedGroup(
    val owner: GuestOwner,
    val proot: GuestRef,
    override val roots: List<GuestNode>,
) : GuestGroup

data class UnknownOwnerGroup(
    val proot: GuestRef,
    override val roots: List<GuestNode>,
) : GuestGroup

data class LeftOverGroup(
    override val roots: List<GuestNode>,
) : GuestGroup

data class GuestSnapshot(
    val groups: List<GuestGroup>,
)

class GuestCommand internal constructor(
    private val builder: ProcessBuilder,
    private val owner: GuestOwner,
    private val processes: GuestProcesses,
) {
    fun redirectErrorStream(enabled: Boolean): GuestCommand {
        builder.redirectErrorStream(enabled)
        return this
    }

    fun start(): Process = builder.start().also { processes.register(it, owner) }
}

class GuestProcesses {
    private class Registration(
        val owner: GuestOwner,
        val startTimeTicks: Long,
    )

    private val registrations = ConcurrentHashMap<Int, Registration>()

    fun register(
        process: Process,
        owner: GuestOwner,
    ) {
        val pid = extractProcessPid(process)
        if (pid == null) {
            Log.w(TAG, "cannot read the pid of a guest process of $owner")
            return
        }
        register(pid, owner)
    }

    fun register(
        pid: Int,
        owner: GuestOwner,
    ) {
        val startTimeTicks = ProcFs.stat(processDir(ProcFs.ROOT, pid))?.startTimeTicks
        if (startTimeTicks == null) {
            Log.w(TAG, "cannot read the start time of proot $pid of $owner")
            return
        }
        register(pid, owner, startTimeTicks)
    }

    internal fun register(
        pid: Int,
        owner: GuestOwner,
        startTimeTicks: Long,
    ) {
        registrations[pid] = Registration(owner, startTimeTicks)
    }

    fun snapshot(
        proc: File = ProcFs.ROOT,
        exe: (File) -> String? = ProcFs::exe,
        myUid: Int = AndroidProcess.myUid(),
        self: Int = AndroidProcess.myPid(),
    ): GuestSnapshot {
        val known = registrations.toMap()
        val live = known.filter { (pid, registration) -> ProcFs.stat(processDir(proc, pid))?.startTimeTicks == registration.startTimeTicks }
        for ((pid, registration) in known) {
            if (pid !in live) registrations.remove(pid, registration)
        }
        return scan(proc, exe, myUid, self, live)
    }

    fun refOf(
        pid: Int,
        proc: File = ProcFs.ROOT,
    ): GuestRef? = ProcFs.stat(processDir(proc, pid))?.startTimeTicks?.let { GuestRef(pid, it) }

    fun alive(
        ref: GuestRef,
        proc: File = ProcFs.ROOT,
    ): Boolean = ProcFs.stat(processDir(proc, ref.pid))?.startTimeTicks == ref.startTimeTicks

    fun groupRef(
        owner: GuestOwner,
        proc: File = ProcFs.ROOT,
        exe: (File) -> String? = ProcFs::exe,
        myUid: Int = AndroidProcess.myUid(),
        self: Int = AndroidProcess.myPid(),
    ): GuestRef? = snapshot(proc, exe, myUid, self).groups.filterIsInstance<OwnedGroup>().singleOrNull { it.owner == owner }?.proot

    fun stop(
        ref: GuestRef,
        proc: File = ProcFs.ROOT,
        self: Int = AndroidProcess.myPid(),
        kill: (Int) -> Unit = ::sigkill,
    ) {
        if (ref.pid == self) return
        if (!alive(ref, proc)) return
        killTree(ref.pid, proc, kill)
    }

    fun stopLeftOver() = killUntracedGuests()

    private fun scan(
        proc: File,
        exe: (File) -> String?,
        myUid: Int,
        self: Int,
        live: Map<Int, Registration>,
    ): GuestSnapshot {
        val byTracer = HashMap<Int, MutableList<GuestProcess>>()
        val prootTracers = HashMap<Int, Boolean>()
        val leftOver = ArrayList<GuestProcess>()
        for (pid in ProcFs.pids(proc)) {
            if (pid == self) continue
            val dir = processDir(proc, pid)
            val status = ProcFs.status(dir) ?: continue
            if (status.uid != myUid) continue
            val tracer = status.tracerPid ?: continue
            if (tracer > 0) {
                val ours = tracer in live || prootTracers.getOrPut(tracer) { exe(processDir(proc, tracer))?.endsWith(PROOT_SUFFIX) == true }
                if (ours) guestProcess(dir, pid, tracer, status)?.let { byTracer.getOrPut(tracer) { ArrayList() }.add(it) }
            } else if (untracedGuest(exe(dir), status)) {
                guestProcess(dir, pid, tracer, status)?.let(leftOver::add)
            }
        }
        val groups = ArrayList<GuestGroup>()
        for ((pid, registration) in live.toSortedMap()) {
            groups += OwnedGroup(registration.owner, GuestRef(pid, registration.startTimeTicks), forest(byTracer[pid].orEmpty(), proot = pid))
        }
        for (tracer in byTracer.keys.filter { it !in live }.sorted()) {
            val startTimeTicks = ProcFs.stat(processDir(proc, tracer))?.startTimeTicks ?: continue
            groups += UnknownOwnerGroup(GuestRef(tracer, startTimeTicks), forest(byTracer.getValue(tracer), proot = tracer))
        }
        if (leftOver.isNotEmpty()) groups += LeftOverGroup(forest(leftOver, proot = null))
        return GuestSnapshot(groups)
    }

    private fun guestProcess(
        dir: File,
        pid: Int,
        tracer: Int,
        status: ProcStatus,
    ): GuestProcess? {
        val stat = ProcFs.stat(dir) ?: return null
        val startTimeTicks = stat.startTimeTicks ?: return null
        val cpuTicks = stat.cpuTicks ?: return null
        return GuestProcess(
            pid = pid,
            ppid = stat.ppid,
            tracerPid = tracer,
            command = ProcFs.argv(dir)?.takeIf { it.isNotEmpty() }?.joinToString(" ") ?: stat.comm,
            state = stat.state,
            startTimeTicks = startTimeTicks,
            cpuTicks = cpuTicks,
            rssKb = status.rssKb,
        )
    }

    private fun forest(
        members: List<GuestProcess>,
        proot: Int?,
    ): List<GuestNode> {
        val pids = members.mapTo(HashSet()) { it.pid }
        val children = members.groupBy { it.ppid }
        fun subtree(
            process: GuestProcess,
            detached: Boolean,
        ): GuestNode = GuestNode(process, detached, children[process.pid].orEmpty().sortedBy { it.pid }.map { subtree(it, detached = false) })
        return members
            .filter { it.ppid !in pids }
            .sortedBy { it.pid }
            .map { subtree(it, detached = proot != null && it.ppid != proot) }
    }

    private companion object {
        const val TAG = "guest-processes"
        const val PROOT_SUFFIX = "/libproot.so"

        fun processDir(
            proc: File,
            pid: Int,
        ) = File(proc, pid.toString())
    }
}
