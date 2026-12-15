package dev.omalauncher.system

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext

data class StagedDropFile(
    val originalName: String,
    val stagedFile: File,
    val mime: String?,
    val bytes: Long,
)

class DragDropImporter(
    private val stagingRoot: File,
    private val tasks: TaskCenter? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun cleanupStale(maxAgeMs: Long = 60L * 60L * 1000L) {
        DragDropStaging.cleanupStale(stagingRoot, maxAgeMs, clock())
    }

    suspend fun importUris(
        items: List<DropItem.UriItem>,
        resolver: ContentResolver,
        grant: DragGrantHandle?,
        title: String = "Importing dropped files",
    ): Result<List<StagedDropFile>> {
        val sources =
            items.map { item ->
                val uri = Uri.parse(item.uriString)
                DropImportSource(
                    name = item.displayName,
                    mime = item.mime,
                    open = { resolver.openInputStream(uri) ?: throw IOException("unreadable uri: ${item.uriString}") },
                )
            }
        return importSources(sources, grant, title)
    }

    suspend fun importSources(
        sources: List<DropImportSource>,
        grant: DragGrantHandle?,
        title: String = "Importing dropped files",
    ): Result<List<StagedDropFile>> {
        if (sources.isEmpty()) {
            grant?.release()
            return Result.failure(IllegalArgumentException("no items to import"))
        }
        val sessionId = "drop-${UUID.randomUUID()}"
        val sessionDir = DragDropStaging.createSessionDir(stagingRoot, sessionId)
        val taskId = tasks?.let { "transfer-$sessionId" }
        var job: Job? = null
        val cancelledFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        if (taskId != null && tasks != null) {
            job = coroutineContext[Job]
            tasks.upsert(
                TaskRecord(
                    id = taskId,
                    kind = TaskKind.TRANSFER,
                    title = title,
                    state = TaskState.RUNNING,
                    progress = TaskProgress.Fraction(0, sources.size),
                    startedAtMs = clock(),
                    canCancel = true,
                ),
                TaskCallbacks(
                    onCancel = {
                        cancelledFlag.set(true)
                        job?.cancel()
                    },
                ),
            )
        }
        return try {
            val result =
                withContext(Dispatchers.IO) {
                    withDragGrant(grant) {
                        val out = ArrayList<StagedDropFile>(sources.size)
                        var totalWritten = 0L
                        for ((index, src) in sources.withIndex()) {
                            coroutineContext.ensureActive()
                            if (cancelledFlag.get()) throw CancellationException("drop cancelled")
                            val safeName = DropNameSanitizer.sanitize(src.name)
                            val dest = DragDropStaging.uniqueFile(sessionDir, safeName)
                            val written =
                                src.open().use { input ->
                                    DragDropStaging.copyBounded(
                                        input = input,
                                        dest = dest,
                                        maxFileBytes = DropLimits.MAX_FILE_BYTES,
                                        totalWrittenBefore = totalWritten,
                                        maxTotalBytes = DropLimits.MAX_TOTAL_BYTES,
                                        isCancelled = { cancelledFlag.get() },
                                    )
                                }
                            totalWritten += written
                            out += StagedDropFile(safeName, dest, src.mime, written)
                            if (taskId != null) {
                                tasks?.update(taskId) {
                                    it.copy(
                                        progress = TaskProgress.Fraction(index + 1, sources.size),
                                        detail = safeName,
                                    )
                                }
                            }
                        }
                        out
                    }
                }
            if (taskId != null) {
                tasks?.update(taskId) {
                    it.copy(
                        state = TaskState.DONE,
                        finishedAtMs = clock(),
                        progress = TaskProgress.Fraction(sources.size, sources.size),
                    )
                }
            }
            Result.success(result)
        } catch (e: CancellationException) {
            DragDropStaging.cleanSession(sessionDir)
            if (taskId != null) {
                tasks?.update(taskId) {
                    it.copy(state = TaskState.CANCELLED, finishedAtMs = clock())
                }
            }
            throw e
        } catch (t: Throwable) {
            DragDropStaging.cleanSession(sessionDir)
            if (taskId != null) {
                tasks?.update(taskId) {
                    it.copy(state = TaskState.FAILED, finishedAtMs = clock(), result = t.message)
                }
            }
            Result.failure(t)
        }
    }

    fun launchImport(
        scope: CoroutineScope,
        sources: List<DropImportSource>,
        grant: DragGrantHandle?,
        title: String = "Importing dropped files",
        onDone: (Result<List<StagedDropFile>>) -> Unit,
    ): Job =
        scope.launch {
            val res = importSources(sources, grant, title)
            onDone(res)
        }
}

data class DropImportSource(
    val name: String?,
    val mime: String? = null,
    val open: () -> java.io.InputStream,
)
