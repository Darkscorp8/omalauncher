package dev.omalauncher.system

import android.content.Context
import android.text.format.Formatter
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.R
import dev.omalauncher.backup.BackupRun
import dev.omalauncher.backup.BackupState
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.Bootstrap
import dev.omalauncher.linux.Gpu
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.SystemUpdates
import dev.omalauncher.theme.ThemeDownload
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.voice.ModelFiles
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
    private val backups: BackupRun,
    private val themes: ThemeStore,
    private val scope: CoroutineScope,
    private val onOpenLinux: () -> Unit,
    private val onOpenAgents: () -> Unit,
    private val onOpenPackages: () -> Unit,
    private val onOpenVoice: () -> Unit,
    private val onOpenBackup: () -> Unit,
) {
    private val activeAgentIds = HashSet<String>()
    private val activePackageIds = HashSet<String>()

    fun start() {
        syncModelDownloads()
        scope.launch { backups.state.collect(::syncBackup) }
        scope.launch { snapshotFlow { themes.download }.collect(::syncThemeDownload) }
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

    private fun syncThemeDownload(download: ThemeDownload) {
        val title = context.getString(R.string.style_theme_task)
        when (download) {
            is ThemeDownload.Running ->
                center.upsert(
                    TaskRecord(
                        id = TASK_THEMES,
                        kind = TaskKind.OTHER,
                        title = title,
                        state = TaskState.RUNNING,
                        progress = TaskProgress.Indeterminate,
                        detail = context.getString(R.string.style_downloading, download.megabytes),
                        startedAtMs = System.currentTimeMillis(),
                        requiresForegroundService = true,
                    ),
                )
            is ThemeDownload.Failed ->
                if (center.find(TASK_THEMES)?.state?.isActive == true) {
                    center.update(TASK_THEMES) {
                        it.copy(state = TaskState.FAILED, progress = TaskProgress.None, detail = download.message, result = download.message, requiresForegroundService = false)
                    }
                }
            ThemeDownload.Idle ->
                if (center.find(TASK_THEMES)?.state?.isActive == true) {
                    center.update(TASK_THEMES) { it.copy(state = TaskState.DONE, progress = TaskProgress.None, requiresForegroundService = false) }
                }
        }
    }

    private fun syncBackup(state: BackupState) {
        val id = TASK_BACKUP
        val title = context.getString(R.string.backup_full_title)
        val callbacks = TaskCallbacks(onCancel = backups::cancel, onOpen = onOpenBackup)
        fun ended(
            taskState: TaskState,
            text: String,
        ) = center.upsert(
            TaskRecord(id = id, kind = TaskKind.BACKUP, title = title, state = taskState, detail = text, result = text, startedAtMs = System.currentTimeMillis()),
            callbacks,
        )
        when (state) {
            BackupState.Idle -> Unit
            is BackupState.Working -> {
                val writing = state.stage == BackupState.Stage.WRITING && state.total > 0
                center.upsert(
                    TaskRecord(
                        id = id,
                        kind = TaskKind.BACKUP,
                        title = title,
                        state = TaskState.RUNNING,
                        progress = if (writing) TaskProgress.Fraction((state.done * 100 / state.total).toInt().coerceIn(0, 100), 100) else TaskProgress.Indeterminate,
                        detail =
                            when (state.stage) {
                                BackupState.Stage.COLLECTING -> context.getString(R.string.backup_stage_collecting)
                                BackupState.Stage.WRITING ->
                                    context.getString(R.string.backup_stage_writing, Formatter.formatShortFileSize(context, state.done), Formatter.formatShortFileSize(context, state.total))
                                BackupState.Stage.CHECKING -> context.getString(R.string.backup_stage_checking)
                                BackupState.Stage.SAVING -> context.getString(R.string.backup_stage_saving)
                            },
                        startedAtMs = System.currentTimeMillis(),
                        requiresForegroundService = true,
                        canCancel = true,
                    ),
                    callbacks,
                )
            }
            is BackupState.Done -> ended(TaskState.DONE, context.getString(R.string.backup_done_title))
            BackupState.Cancelled -> if (center.find(id)?.state?.isActive == true) ended(TaskState.CANCELLED, context.getString(R.string.backup_cancelled))
            BackupState.Failed -> ended(TaskState.FAILED, context.getString(R.string.backup_failed))
        }
    }

    private data class ModelDownload(
        val files: ModelFiles,
        val percent: Int,
        val checking: Boolean,
    )

    private fun modelTaskId(files: ModelFiles) = "model:${files.tag}"

    private fun syncModelDownloads() {
        scope.launch {
            var running = emptyMap<String, ModelFiles>()
            snapshotFlow {
                ModelFiles.downloads.map { ModelDownload(it, if (it.size > 0) (it.done * 100 / it.size).toInt().coerceIn(0, 100) else 0, it.checking) }
            }.collect { now ->
                now.forEach(::syncModelDownload)
                val current = now.associate { modelTaskId(it.files) to it.files }
                (running - current.keys).forEach { (id, files) -> finishModelDownload(id, files) }
                running = current
            }
        }
    }

    private fun syncModelDownload(download: ModelDownload) {
        val files = download.files
        center.upsert(
            TaskRecord(
                id = modelTaskId(files),
                kind = TaskKind.VOICE,
                title = context.getString(R.string.voice_model_downloading, files.title),
                state = TaskState.RUNNING,
                progress = TaskProgress.Fraction(download.percent, 100),
                detail =
                    if (download.checking) {
                        context.getString(R.string.voice_parakeet_checking)
                    } else {
                        context.getString(R.string.voice_parakeet_progress, files.size(context, files.done), files.size(context, files.size))
                    },
                startedAtMs = System.currentTimeMillis(),
                requiresForegroundService = true,
                canCancel = true,
            ),
            TaskCallbacks(onCancel = files::cancel, onOpen = onOpenVoice),
        )
    }

    private fun finishModelDownload(
        id: String,
        files: ModelFiles,
    ) {
        if (center.find(id)?.state?.isActive != true) return
        val error = files.error
        center.update(id) {
            val ended = it.copy(progress = TaskProgress.None, requiresForegroundService = false, canCancel = false)
            when {
                error != null -> context.getString(R.string.voice_parakeet_failed, error).let { text -> ended.copy(state = TaskState.FAILED, detail = text, result = text) }
                files.downloaded(context) -> ended.copy(state = TaskState.DONE)
                else -> ended.copy(state = TaskState.CANCELLED)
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
        const val TASK_BACKUP = "backup"
        const val TASK_THEMES = "themes"
    }
}
