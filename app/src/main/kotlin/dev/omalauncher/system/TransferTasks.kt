package dev.omalauncher.system

import dev.omalauncher.storage.Progress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart

private const val QUIET_MS = 3_000L

fun Flow<Progress>.inTasks(
    center: TaskCenter,
    id: String,
    title: String,
    cancel: () -> Unit,
    clock: () -> Long = System::currentTimeMillis,
): Flow<Progress> {
    val startedAt = clock()
    return onStart {
        center.upsert(
            TaskRecord(
                id = id,
                kind = TaskKind.TRANSFER,
                title = title,
                state = TaskState.RUNNING,
                progress = TaskProgress.Indeterminate,
                startedAtMs = startedAt,
                requiresForegroundService = true,
                canCancel = true,
            ),
            TaskCallbacks(onCancel = cancel),
        )
    }.onEach { p ->
        center.update(id) { if (it.state.isActive) it.copy(progress = p.fraction(), detail = p.current) else it }
    }.onCompletion { cause ->
        if (center.find(id)?.state?.isActive != true) return@onCompletion
        val ended = { state: TaskState, detail: String? ->
            center.update(id) { it.copy(state = state, progress = TaskProgress.None, detail = detail, requiresForegroundService = false, canCancel = false) }
        }
        when {
            cause == null && clock() - startedAt < QUIET_MS -> center.remove(id)
            cause == null -> ended(TaskState.DONE, null)
            cause is CancellationException -> ended(TaskState.CANCELLED, null)
            else -> ended(TaskState.FAILED, cause.message)
        }
    }
}

private fun Progress.fraction(): TaskProgress =
    when {
        bytesTotal > 0 -> TaskProgress.Fraction((bytesDone * 100 / bytesTotal).toInt().coerceIn(0, 100), 100)
        total > 0 -> TaskProgress.Fraction(done.coerceIn(0, total), total)
        else -> TaskProgress.Indeterminate
    }
