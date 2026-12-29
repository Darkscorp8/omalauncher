package dev.omalauncher.recovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

internal suspend fun restoreCompatibleRevision(
    revisions: SourceRevisions,
    key: String,
    file: File,
    seen: String,
    compiler: String,
    io: CoroutineDispatcher = Dispatchers.IO,
    compatible: suspend (ByteArray) -> Boolean,
    stillCurrent: suspend () -> Boolean,
    onFailure: (Exception) -> Unit = {},
): SourceRevisions.Revision? =
    withContext(io) {
        try {
            val revision = revisions.latestUsable(key) ?: return@withContext null
            val wanted = revisions.read(key, revision) ?: return@withContext null
            if (!compatible(wanted) || !stillCurrent()) return@withContext null
            coroutineContext.ensureActive()
            if (revisions.restore(key, file, revision, seen, compiler) !is SourceRevisions.Restore.Done) return@withContext null
            revision.takeIf { revisions.isRestored(key, file, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure(e)
            null
        }
    }

internal data class RevisionCompilation(
    val widgetId: String?,
    val digest: String?,
    val hasError: Boolean,
)

internal suspend fun awaitRestoredCompilation(
    widgetId: String,
    digest: String,
    states: Flow<RevisionCompilation>,
    timeoutMs: Long = 10_000L,
): Boolean =
    withTimeoutOrNull(timeoutMs) {
        val state = states.first { it.widgetId != widgetId || (!it.hasError && it.digest == digest) }
        state.widgetId == widgetId
    } == true
