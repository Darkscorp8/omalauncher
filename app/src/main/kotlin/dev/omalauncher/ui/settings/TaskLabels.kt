package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.system.TaskState

@StringRes
internal fun TaskState.label(): Int =
    when (this) {
        TaskState.QUEUED -> R.string.tasks_state_queued
        TaskState.RUNNING -> R.string.tasks_state_running
        TaskState.WAITING_FOR_USER -> R.string.tasks_state_waiting
        TaskState.DONE -> R.string.tasks_state_done
        TaskState.FAILED -> R.string.tasks_state_failed
        TaskState.CANCELLED -> R.string.tasks_state_cancelled
        TaskState.INTERRUPTED -> R.string.tasks_state_interrupted
    }

@StringRes
internal fun RunStatus.label(): Int =
    when (this) {
        RunStatus.QUEUED -> R.string.tasks_state_queued
        RunStatus.RUNNING -> R.string.tasks_state_running
        RunStatus.WAITING_FOR_USER -> R.string.tasks_state_waiting
        RunStatus.DONE -> R.string.tasks_state_done
        RunStatus.FAILED -> R.string.tasks_state_failed
        RunStatus.CANCELLED -> R.string.tasks_state_cancelled
        RunStatus.INTERRUPTED -> R.string.tasks_state_interrupted
        RunStatus.SKIPPED -> R.string.tasks_state_skipped
    }

@StringRes
internal fun JobMode.label(): Int =
    when (this) {
        JobMode.READ_ONLY -> R.string.jobs_mode_read_only
        JobMode.ASK -> R.string.jobs_mode_ask
        JobMode.FULL -> R.string.jobs_mode_full
    }
