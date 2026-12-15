package dev.omalauncher.linux

import android.os.Process as AndroidProcess
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.ui.FocusSnapshot
import dev.omalauncher.ui.SurfaceKind
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

enum class GuestPriorityPolicy(
    val wire: String,
) {
    ADAPTIVE("adaptive"),
    SCHEDULING_ONLY("scheduling"),
    OFF("off"),
    ;

    companion object {
        fun of(wire: String?): GuestPriorityPolicy = entries.firstOrNull { it.wire == wire } ?: ADAPTIVE
    }
}

enum class InteractiveSourceKind {
    TERMINAL_WINDOW,
    LINUX_WINDOW,
    EMBEDDED_TERMINAL,
    TERMINAL_INPUT,
    AUDIO,
}

enum class BackgroundWorkloadKind {
    AGENT_JOB,
    WIDGET_COMMAND,
    WIDGET_STREAM,
    SYSTEM_UPDATE,
}

enum class OsPrioritySupport {
    UNTESTED,
    VERIFIED,
    UNSUPPORTED,
    IRREVERSIBLE,
    DISABLED,
}

data class GuestPrioritySnapshot(
    val requestedPolicy: GuestPriorityPolicy = GuestPriorityPolicy.ADAPTIVE,
    val interactiveActive: Boolean = false,
    val interactiveSources: Set<InteractiveSourceKind> = emptySet(),
    val thermalSaving: Boolean = false,
    val configuredJobMax: Int = 2,
    val appliedJobCap: Int = 2,
    val appliedShellDeferrableCap: Int = 2,
    val osPrioritySupport: OsPrioritySupport = OsPrioritySupport.UNTESTED,
    val trackedBackgroundCount: Int = 0,
    val adjustedProcessCount: Int = 0,
    val fallbackReason: String? = null,
)

interface ProcessPriorityBackend {
    fun getPriority(pid: Int): Int?

    fun setPriority(
        pid: Int,
        nice: Int,
    ): Boolean

    fun isSameUid(pid: Int): Boolean

    fun readStartTimeTicks(pid: Int): Long?
}

object AndroidProcessPriorityBackend : ProcessPriorityBackend {
    override fun getPriority(pid: Int): Int? = runCatching { AndroidProcess.getThreadPriority(pid) }.getOrNull()

    override fun setPriority(
        pid: Int,
        nice: Int,
    ): Boolean =
        runCatching {
            AndroidProcess.setThreadPriority(pid, nice)
            true
        }.getOrDefault(false)

    override fun isSameUid(pid: Int): Boolean {
        val status = File("/proc/$pid/status")
        val line =
            runCatching {
                status.useLines { lines -> lines.firstOrNull { it.startsWith("Uid:") } }
            }.getOrNull() ?: return false
        val uid = line.removePrefix("Uid:").trim().split(WHITESPACE).firstOrNull()?.toIntOrNull() ?: return false
        return uid == AndroidProcess.myUid()
    }

    override fun readStartTimeTicks(pid: Int): Long? {
        val stat = runCatching { File("/proc/$pid/stat").readText() }.getOrNull() ?: return null
        val rparen = stat.lastIndexOf(')')
        if (rparen < 0 || rparen + 2 >= stat.length) return null
        val rest = stat.substring(rparen + 2).trim().split(WHITESPACE)
        // /proc/<pid>/stat field 22 (starttime) is index 19 after "(comm) ".
        return rest.getOrNull(19)?.toLongOrNull()
    }

    private val WHITESPACE = Regex("\\s+")
}

fun extractProcessPid(process: Process): Int? {
    runCatching {
        val method = Process::class.java.getMethod("pid")
        val value = (method.invoke(process) as? Long)?.toInt()
        if (value != null && value > 0) return value
    }
    var cls: Class<*>? = process.javaClass
    while (cls != null) {
        runCatching {
            val field = cls.getDeclaredField("pid")
            field.isAccessible = true
            val value = (field.get(process) as? Number)?.toInt()
            if (value != null && value > 0) return value
        }
        cls = cls.superclass
    }
    return null
}

class GuestPrioritySettings(
    private val file: File,
) {
    var policy by mutableStateOf(read())
        private set

    fun choose(next: GuestPriorityPolicy) {
        if (policy == next) return
        policy = next
        runCatching { Versioned.writeFile(file, VERSION, JSONObject().put(KEY_POLICY, next.wire)) }
            .onFailure { Log.w(TAG, "cannot save guest priority policy", it) }
    }

    private fun read(): GuestPriorityPolicy =
        runCatching { Versioned.readFile(file, VERSION) }
            .getOrNull()
            ?.optString(KEY_POLICY, GuestPriorityPolicy.ADAPTIVE.wire)
            ?.let(GuestPriorityPolicy::of)
            ?: GuestPriorityPolicy.ADAPTIVE

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "guest-priority.json"
        private const val KEY_POLICY = "policy"
        private const val TAG = "guest-priority"
    }
}

class GuestPriorityController(
    private val settings: GuestPrioritySettings,
    private val backend: ProcessPriorityBackend = AndroidProcessPriorityBackend,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val minChangeIntervalMs: Long = DEFAULT_MIN_CHANGE_INTERVAL_MS,
    private val terminalInputWindowMs: Long = DEFAULT_TERMINAL_INPUT_WINDOW_MS,
    private val minBackgroundJobs: Int = 1,
    private val minBackgroundShells: Int = 1,
) {
    private data class TrackedProcess(
        val key: String,
        val pid: Int,
        val startTimeTicks: Long,
        val kind: BackgroundWorkloadKind,
        var priorNice: Int? = null,
        var adjustedNice: Int? = null,
    )

    private val lock = Any()
    private val interactiveHandles = HashMap<String, InteractiveSourceKind>()
    private val terminalInputs = HashMap<String, Long>()
    private val tracked = HashMap<String, TrackedProcess>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private var thermalSaving = false
    private var lastConfiguredJobMax = 2
    private var osSupport = OsPrioritySupport.UNTESTED
    private var fallbackReason: String? = null
    private var lastOsAdjustmentMs = Long.MIN_VALUE / 2
    private var lastEffectiveThrottled = false

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun policy(): GuestPriorityPolicy = settings.policy

    fun choosePolicy(next: GuestPriorityPolicy) {
        settings.choose(next)
        reconcile(forceRestore = true)
    }

    fun onFocusChanged(snapshot: FocusSnapshot?) {
        val kind =
            when (snapshot?.kind) {
                SurfaceKind.TERMINAL_WINDOW -> InteractiveSourceKind.TERMINAL_WINDOW
                SurfaceKind.LINUX_WINDOW -> InteractiveSourceKind.LINUX_WINDOW
                SurfaceKind.EMBEDDED_TERMINAL -> InteractiveSourceKind.EMBEDDED_TERMINAL
                else -> null
            }
        synchronized(lock) {
            if (kind != null) {
                interactiveHandles[HANDLE_FOCUS] = kind
            } else {
                interactiveHandles.remove(HANDLE_FOCUS)
            }
        }
        reconcile(forceRestore = true)
    }

    fun setInteractiveSource(
        key: String,
        kind: InteractiveSourceKind,
        active: Boolean,
    ) {
        synchronized(lock) {
            if (active) interactiveHandles[key] = kind else interactiveHandles.remove(key)
        }
        reconcile(forceRestore = !active)
    }

    fun setVisibleLinuxWindows(count: Int) {
        setInteractiveSource(HANDLE_VISIBLE_WINDOWS, InteractiveSourceKind.LINUX_WINDOW, count > 0)
    }

    fun setAudioActive(active: Boolean) {
        setInteractiveSource(HANDLE_AUDIO, InteractiveSourceKind.AUDIO, active)
    }

    fun noteTerminalInput(sessionKey: String) {
        synchronized(lock) {
            terminalInputs[sessionKey] = clockMs()
        }
        reconcile()
    }

    fun clearTerminalInput(sessionKey: String) {
        synchronized(lock) {
            terminalInputs.remove(sessionKey)
        }
        reconcile(forceRestore = true)
    }

    fun onThermalChanged(saving: Boolean) {
        synchronized(lock) {
            if (thermalSaving == saving) return
            thermalSaving = saving
        }
        reconcile(forceRestore = !saving)
    }

    fun registerProcess(
        key: String,
        process: Process,
        kind: BackgroundWorkloadKind,
    ): Boolean {
        val pid = extractProcessPid(process) ?: return false
        return registerProcess(key, pid, kind)
    }

    fun registerProcess(
        key: String,
        pid: Int,
        kind: BackgroundWorkloadKind,
    ): Boolean {
        if (pid <= 0) return false
        if (!backend.isSameUid(pid)) return false
        val startTicks = backend.readStartTimeTicks(pid) ?: return false
        synchronized(lock) {
            tracked[key] = TrackedProcess(key = key, pid = pid, startTimeTicks = startTicks, kind = kind)
        }
        reconcile()
        return true
    }

    fun unregisterProcess(key: String) {
        val removed = synchronized(lock) { tracked.remove(key) } ?: return
        if (removed.adjustedNice != null) {
            restoreProcess(removed)
        }
    }

    fun onLinuxStopped() {
        val toRestore =
            synchronized(lock) {
                interactiveHandles.clear()
                terminalInputs.clear()
                tracked.values.toList().also { tracked.clear() }
            }
        for (entry in toRestore) {
            if (entry.adjustedNice != null) restoreProcess(entry)
        }
        notifyIfChanged(throttledNow())
    }

    fun isInteractiveActive(): Boolean = synchronized(lock) { activeSourcesLocked().isNotEmpty() }

    fun effectiveJobConcurrency(
        configuredMax: Int,
        thermalSaving: Boolean = this.thermalSaving,
    ): Int {
        val clamped = configuredMax.coerceAtLeast(1)
        synchronized(lock) {
            lastConfiguredJobMax = clamped
            this.thermalSaving = thermalSaving
            if (settings.policy == GuestPriorityPolicy.OFF) return clamped
            return if (activeSourcesLocked().isNotEmpty() || thermalSaving) {
                minOf(clamped, minBackgroundJobs).coerceAtLeast(1)
            } else {
                clamped
            }
        }
    }

    fun effectiveShellDeferrableCap(
        slots: Int = DEFAULT_SHELL_SLOTS,
        reserved: Int = DEFAULT_SHELL_RESERVED,
        thermalSaving: Boolean = this.thermalSaving,
    ): Int {
        val base = (slots - reserved).coerceAtLeast(1)
        synchronized(lock) {
            if (settings.policy == GuestPriorityPolicy.OFF) return base
            return if (activeSourcesLocked().isNotEmpty() || thermalSaving) {
                minOf(base, minBackgroundShells).coerceAtLeast(1)
            } else {
                base
            }
        }
    }

    fun snapshot(
        configuredJobMax: Int = lastConfiguredJobMax,
        shellSlots: Int = DEFAULT_SHELL_SLOTS,
        shellReserved: Int = DEFAULT_SHELL_RESERVED,
    ): GuestPrioritySnapshot =
        synchronized(lock) {
            val sources = activeSourcesLocked()
            val policy = settings.policy
            val throttled = policy != GuestPriorityPolicy.OFF && (sources.isNotEmpty() || thermalSaving)
            val clampedJob = configuredJobMax.coerceAtLeast(1)
            val appliedJob = if (throttled) minOf(clampedJob, minBackgroundJobs).coerceAtLeast(1) else clampedJob
            val shellBase = (shellSlots - shellReserved).coerceAtLeast(1)
            val appliedShell = if (throttled) minOf(shellBase, minBackgroundShells).coerceAtLeast(1) else shellBase
            val support =
                when (policy) {
                    GuestPriorityPolicy.OFF, GuestPriorityPolicy.SCHEDULING_ONLY -> OsPrioritySupport.DISABLED
                    GuestPriorityPolicy.ADAPTIVE -> osSupport
                }
            GuestPrioritySnapshot(
                requestedPolicy = policy,
                interactiveActive = sources.isNotEmpty(),
                interactiveSources = sources,
                thermalSaving = thermalSaving,
                configuredJobMax = clampedJob,
                appliedJobCap = appliedJob,
                appliedShellDeferrableCap = appliedShell,
                osPrioritySupport = support,
                trackedBackgroundCount = tracked.size,
                adjustedProcessCount = tracked.values.count { it.adjustedNice != null },
                fallbackReason = fallbackReason,
            )
        }

    fun reconcile(forceRestore: Boolean = false) {
        val throttled = throttledNow()
        val policy = settings.policy
        val lowerOs = policy == GuestPriorityPolicy.ADAPTIVE && throttled
        val entriesToRestore = ArrayList<TrackedProcess>()
        val entriesToLower = ArrayList<TrackedProcess>()
        synchronized(lock) {
            pruneExpiredInputsLocked()
            if (!lowerOs) {
                for (entry in tracked.values) {
                    if (entry.adjustedNice != null) entriesToRestore += entry
                }
            } else if (osSupport == OsPrioritySupport.UNTESTED || osSupport == OsPrioritySupport.VERIFIED) {
                val now = clockMs()
                if (forceRestore || now - lastOsAdjustmentMs >= minChangeIntervalMs) {
                    for (entry in tracked.values) {
                        if (entry.adjustedNice == null) entriesToLower += entry
                    }
                }
            }
        }
        for (entry in entriesToRestore) {
            restoreProcess(entry)
        }
        if (lowerOs && entriesToLower.isNotEmpty()) {
            applyBackgroundPriority(entriesToLower)
        }
        notifyIfChanged(throttled)
    }

    private fun applyBackgroundPriority(entries: List<TrackedProcess>) {
        var appliedAny = false
        for (entry in entries) {
            if (!isVerifiedOwned(entry)) {
                synchronized(lock) { tracked.remove(entry.key) }
                continue
            }
            val currentSupport = synchronized(lock) { osSupport }
            if (currentSupport == OsPrioritySupport.UNSUPPORTED || currentSupport == OsPrioritySupport.IRREVERSIBLE) break
            val prior = backend.getPriority(entry.pid)
            if (prior == null) {
                synchronized(lock) {
                    osSupport = OsPrioritySupport.UNSUPPORTED
                    fallbackReason = "priority_read_unavailable"
                }
                break
            }
            if (prior >= BACKGROUND_NICE) continue
            if (!backend.setPriority(entry.pid, BACKGROUND_NICE)) {
                synchronized(lock) {
                    osSupport = OsPrioritySupport.UNSUPPORTED
                    fallbackReason = "priority_write_denied"
                }
                break
            }
            if (currentSupport == OsPrioritySupport.UNTESTED) {
                val restored = backend.setPriority(entry.pid, prior) && backend.getPriority(entry.pid) == prior
                if (!restored) {
                    synchronized(lock) {
                        osSupport = OsPrioritySupport.IRREVERSIBLE
                        fallbackReason = "priority_restore_failed"
                    }
                    break
                }
                if (!backend.setPriority(entry.pid, BACKGROUND_NICE)) {
                    synchronized(lock) {
                        osSupport = OsPrioritySupport.UNSUPPORTED
                        fallbackReason = "priority_write_denied"
                    }
                    break
                }
                synchronized(lock) {
                    osSupport = OsPrioritySupport.VERIFIED
                    fallbackReason = null
                }
            }
            synchronized(lock) {
                tracked[entry.key]?.let {
                    it.priorNice = prior
                    it.adjustedNice = BACKGROUND_NICE
                }
            }
            appliedAny = true
        }
        if (appliedAny) {
            synchronized(lock) { lastOsAdjustmentMs = clockMs() }
        }
    }

    private fun restoreProcess(entry: TrackedProcess) {
        val prior = entry.priorNice ?: return
        if (isVerifiedOwned(entry)) {
            backend.setPriority(entry.pid, prior)
        }
        synchronized(lock) {
            tracked[entry.key]?.let {
                it.priorNice = null
                it.adjustedNice = null
            }
        }
    }

    private fun isVerifiedOwned(entry: TrackedProcess): Boolean {
        if (!backend.isSameUid(entry.pid)) return false
        val currentTicks = backend.readStartTimeTicks(entry.pid) ?: return false
        return currentTicks == entry.startTimeTicks
    }

    private fun activeSourcesLocked(): Set<InteractiveSourceKind> {
        pruneExpiredInputsLocked()
        val out = HashSet<InteractiveSourceKind>(interactiveHandles.values)
        if (terminalInputs.isNotEmpty()) out += InteractiveSourceKind.TERMINAL_INPUT
        return out
    }

    private fun pruneExpiredInputsLocked() {
        if (terminalInputs.isEmpty()) return
        val now = clockMs()
        val it = terminalInputs.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > terminalInputWindowMs) it.remove()
        }
    }

    private fun throttledNow(): Boolean =
        synchronized(lock) {
            settings.policy != GuestPriorityPolicy.OFF && (activeSourcesLocked().isNotEmpty() || thermalSaving)
        }

    private fun notifyIfChanged(throttled: Boolean) {
        val changed =
            synchronized(lock) {
                val c = throttled != lastEffectiveThrottled
                lastEffectiveThrottled = throttled
                c
            }
        if (changed) {
            for (listener in listeners) listener()
        }
    }

    companion object {
        const val BACKGROUND_NICE = 10
        const val DEFAULT_MIN_CHANGE_INTERVAL_MS = 500L
        const val DEFAULT_TERMINAL_INPUT_WINDOW_MS = 2_000L
        private const val DEFAULT_SHELL_SLOTS = 3
        private const val DEFAULT_SHELL_RESERVED = 1
        private const val HANDLE_FOCUS = "focus"
        private const val HANDLE_VISIBLE_WINDOWS = "visible-windows"
        private const val HANDLE_AUDIO = "audio"
    }
}
