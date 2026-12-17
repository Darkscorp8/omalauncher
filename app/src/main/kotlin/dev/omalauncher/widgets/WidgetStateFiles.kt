package dev.omalauncher.widgets

import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class WidgetStateFiles(
    private val stateDir: File,
    private val pickedDir: File,
    private val scope: CoroutineScope,
) {
    val writer = Dispatchers.IO.limitedParallelism(1)

    fun saved(id: String) = File(stateDir, "$id.json")

    fun sealed(id: String) = File(stateDir, "$id.secret")

    fun picked(name: String) = File(pickedDir, name)

    @WorkerThread
    fun kept(
        program: Program,
        services: Services,
        id: String,
    ) = WidgetInstance.kept(program, services, saved(id), sealed(id))

    suspend fun settled() = withContext(writer) {}

    @MainThread
    fun stop(instance: WidgetInstance) {
        val write = instance.stop()
        scope.launch(writer) { write() }
    }

    @MainThread
    fun forget(name: String) {
        scope.launch(writer) { picked(name).deleteRecursively() }
    }

    @MainThread
    fun discard(id: String) {
        scope.launch(writer) {
            saved(id).delete()
            sealed(id).delete()
        }
    }
}
