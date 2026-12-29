package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.CompileCancelledException
import dev.omalauncher.widgets.lang.PreparedSourceBytes
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class SourceReads(
    private val length: (File) -> Long = File::length,
    private val stamp: (File) -> Long = File::lastModified,
    private val bytes: (File) -> ByteArray = File::readBytes,
    private val shareUpTo: Long = SHARE_UP_TO,
    private val checkActive: () -> Unit = {},
) {
    class Source(val stamp: Long, bytes: ByteArray) {
        val prepared = PreparedSourceBytes(bytes)
        val bytes: ByteArray get() = prepared.copyBytes()
        val text: String get() = prepared.text
        val digest: String get() = prepared.digest
    }

    private val shared = ConcurrentHashMap<File, FutureTask<Source>>()

    private fun read(file: File): Source {
        checkActive()
        val source = Source(stamp(file), bytes(file))
        checkActive()
        return source
    }

    private fun await(task: FutureTask<Source>): Source {
        while (!task.isDone) {
            checkActive()
            try {
                return task.get(50L, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
            }
        }
        return task.get()
    }

    fun source(file: File): Source {
        checkActive()
        val existing = shared[file]
        val task = if (existing != null) existing else {
            if (length(file) > shareUpTo) return read(file)
            val fresh = FutureTask { read(file) }
            shared.putIfAbsent(file, fresh) ?: fresh.also { it.run() }
        }
        val source = try {
            await(task)
        } catch (e: ExecutionException) {
            shared.remove(file, task)
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        } catch (e: CancellationException) {
            if (task.isCancelled) shared.remove(file, task)
            throw e
        }
        if (source.prepared.size.toLong() > shareUpTo) shared.remove(file, task)
        checkActive()
        return source
    }

    private companion object {
        const val SHARE_UP_TO = 1L shl 20
    }
}

internal inline fun <T> sourceReadResult(read: () -> T): Result<T> =
    runCatching(read).onFailure {
        when (it) {
            is InterruptedException -> {
                Thread.currentThread().interrupt()
                throw it
            }
            is CancellationException, is CompileCancelledException -> throw it
        }
    }
