package dev.omalauncher.system

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.R
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.Bootstrap
import dev.omalauncher.linux.Gpu
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.SystemUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TaskProducers(
    private val context: Context,
    private val center: TaskCenter,
    private val bootstrap: Bootstrap,
    private val updates: SystemUpdates,
    private val agents: AgentStore,
    private val pacman: Pacman,
    private val gpu: Gpu,
    private val scope: CoroutineScope,
    private val onOpenLinux: () -> Unit,
    private val onOpenAgents: () -> Unit,
    private val onOpenPackages: () -> Unit,
) {
    private val activeAgentIds = HashSet<String>()
    private val activePackageIds = HashSet<String>()

    fun start() {
        scope.launch {
            bootstrap.state.collectLatest { state ->
                when (state) {
                    is LinuxState.Installing -> {
                        val pct = state.progress?.let { (it * 100).toInt().coerceIn(0, 100) }
                        center.upsert(
                            TaskRecord(
                                id = TASK_ROOTFS,
                                kind = TaskKind.ROOTFS,
                                title = context.getString(R.string.linux_title),
                                state = TaskState.RUNNING,
                                progress = if (pct != null) TaskProgress.Fraction(pct, 100) else TaskProgress.Indeterminate,
                                detail = state.step ?: context.getString(state.stage.label),
                                startedAtMs = System.currentTimeMillis(),
                                requiresForegroundService = true,
                                canCancel = true,
                            ),
                            TaskCallbacks(
                                onCancel = { bootstrap.cancel() },
                                onOpen = onOpenLinux,
                            ),
                        )
                    }
                    LinuxState.Removing -> {
                        center.upsert(
                            TaskRecord(
                                id = TASK_ROOTFS,
                                kind = TaskKind.ROOTFS,
                                title = context.getString(R.string.linux_notification_removing),
                                state = TaskState.RUNNING,
                                progress = TaskProgress.Indeterminate,
                                startedAtMs = System.currentTimeMillis(),
                                requiresForegroundService = true,
                            ),
                            TaskCallbacks(onOpen = onOpenLinux),
                        )
                    }
                    is LinuxState.Failed -> {
                        center.upsert(
                            TaskRecord(
                                id = TASK_ROOTFS,
                                kind = TaskKind.ROOTFS,
                                title = context.getString(R.string.linux_title),
                                state = TaskState.FAILED,
                                detail = state.message,
                                result = state.message,
                                log = state.log,
                                startedAtMs = System.currentTimeMillis(),
                            ),
                            TaskCallbacks(onOpen = onOpenLinux),
                        )
                    }
                    LinuxState.Installed -> {
                        if (center.find(TASK_ROOTFS)?.state?.isActive == true) {
                            center.update(TASK_ROOTFS) {
                                it.copy(
                                    state = TaskState.DONE,
                                    progress = TaskProgress.None,
                                    requiresForegroundService = false,
                                    canCancel = false,
                                )
                            }
                        }
                    }
                    LinuxState.NotInstalled -> {
                        if (center.find(TASK_ROOTFS)?.state?.isActive == true) {
                            center.update(TASK_ROOTFS) {
                                it.copy(
                                    state = TaskState.DONE,
                                    progress = TaskProgress.None,
                                    requiresForegroundService = false,
                                    canCancel = false,
                                )
                            }
                        }
                    }
                    LinuxState.Checking -> Unit
                }
            }
        }
        scope.launch {
            bootstrap.updates.collectLatest { job ->
                syncJobState(
                    id = TASK_ROOTFS_STEPS,
                    kind = TaskKind.ROOTFS,
                    title = context.getString(R.string.linux_title),
                    job = job,
                    requiresForegroundService = true,
                    onOpen = onOpenLinux,
                )
            }
        }
        scope.launch {
            snapshotFlow { updates.job }.collectLatest { job ->
                syncJobState(
                    id = TASK_SYSTEM_UPDATE,
                    kind = TaskKind.SYSTEM_UPDATE,
                    title = context.getString(R.string.linux_job_updating),
                    job = job,
                    requiresForegroundService = true,
                    onOpen = onOpenLinux,
                    onRerun = { scope.launch { updates.updateAll() } },
                )
            }
        }
        scope.launch {
            snapshotFlow { gpu.state }.collectLatest { job ->
                syncJobState(
                    id = TASK_GPU,
                    kind = TaskKind.GPU,
                    title = context.getString(R.string.linux_gpu_title),
                    job = job,
                    requiresForegroundService = false,
                    onOpen = onOpenLinux,
                )
            }
        }
        scope.launch {
            snapshotFlow { agents.states.toMap() }.collectLatest { map ->
                val currentIds = map.keys.mapTo(HashSet()) { "agent:$it" }
                for (old in activeAgentIds - currentIds) {
                    if (center.find(old)?.state?.isActive == true) {
                        center.update(old) { it.copy(state = TaskState.DONE, progress = TaskProgress.None, requiresForegroundService = false) }
                    }
                }
                activeAgentIds.clear()
                activeAgentIds.addAll(currentIds)
                for ((bin, job) in map) {
                    syncJobState(
                        id = "agent:$bin",
                        kind = TaskKind.AGENT_INSTALL,
                        title = bin,
                        job = job,
                        requiresForegroundService = true,
                        onOpen = onOpenAgents,
                    )
                }
            }
        }
        scope.launch {
            snapshotFlow { pacman.states.toMap() }.collectLatest { map ->
                val currentIds = map.keys.mapTo(HashSet()) { "pkg:$it" }
                for (old in activePackageIds - currentIds) {
                    if (center.find(old)?.state?.isActive == true) {
                        center.update(old) { it.copy(state = TaskState.DONE, progress = TaskProgress.None, requiresForegroundService = false) }
                    }
                }
                activePackageIds.clear()
                activePackageIds.addAll(currentIds)
                for ((pkg, job) in map) {
                    syncJobState(
                        id = "pkg:$pkg",
                        kind = TaskKind.PACKAGE,
                        title = pkg,
                        job = job,
                        requiresForegroundService = true,
                        onOpen = onOpenPackages,
                    )
                }
            }
        }
    }

    private fun syncJobState(
        id: String,
        kind: TaskKind,
        title: String,
        job: JobState,
        requiresForegroundService: Boolean,
        onOpen: () -> Unit,
        onRerun: (() -> Unit)? = null,
    ) {
        when (job) {
            is JobState.Working -> {
                center.upsert(
                    TaskRecord(
                        id = id,
                        kind = kind,
                        title = title,
                        state = TaskState.RUNNING,
                        progress = TaskProgress.Indeterminate,
                        detail = job.log.lastOrNull() ?: context.getString(job.action),
                        log = job.log,
                        startedAtMs = System.currentTimeMillis(),
                        requiresForegroundService = requiresForegroundService,
                    ),
                    TaskCallbacks(onOpen = onOpen, onRerun = onRerun),
                )
            }
            is JobState.Failed -> {
                center.upsert(
                    TaskRecord(
                        id = id,
                        kind = kind,
                        title = title,
                        state = TaskState.FAILED,
                        detail = job.log.lastOrNull(),
                        result = job.log.lastOrNull() ?: context.getString(R.string.home_job_failed),
                        log = job.log,
                        startedAtMs = System.currentTimeMillis(),
                        requiresForegroundService = false,
                    ),
                    TaskCallbacks(onOpen = onOpen, onRerun = onRerun),
                )
            }
            JobState.Idle -> {
                if (center.find(id)?.state?.isActive == true) {
                    center.update(id) {
                        it.copy(
                            state = TaskState.DONE,
                            progress = TaskProgress.None,
                            requiresForegroundService = false,
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val TASK_ROOTFS = "rootfs"
        const val TASK_ROOTFS_STEPS = "rootfs-steps"
        const val TASK_SYSTEM_UPDATE = "system-update"
        const val TASK_GPU = "gpu-setup"
    }
}
