package dev.omalauncher.upgrade

import android.util.Log
import androidx.annotation.WorkerThread
import java.io.File

/** [sync] always writes the whole set, since anything left out is treated as removed. */
class Provisioner(
    filesDir: File,
    manifest: String,
    private val sources: List<() -> List<Managed>>,
) {
    private val files = ManagedFiles(filesDir, File(filesDir, manifest))
    private val queue = ProvisioningQueue()

    /** Call after anything that changes the desired set. */
    @WorkerThread
    fun sync() = syncIf { true }

    @WorkerThread
    fun syncIf(allowed: () -> Boolean): Boolean =
        queue.sync(allowed) {
            runCatching { files.sync(sources.flatMap { it() }) }
                .onFailure { Log.e("provision", "sync failed", it) }
                .getOrDefault(false)
        }

    @WorkerThread
    fun awaitIdle() = queue.awaitIdle()

    fun isManaged(file: File): Boolean = files.records(file)

    /** A new rootfs holds none of the recorded files; forget them rather than treat them as deleted by the user. */
    @WorkerThread
    fun forgetAll() = queue.reset { files.forgetAll() }
}
