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
    private val asideDir: File,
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

    @MainThread
    fun setAside(name: String) {
        scope.launch(writer) {
            asideDir.deleteRecursively()
            asideDir.mkdirs()
            for ((file, aside) in places(name)) if (file.exists()) file.renameTo(aside)
        }
    }

    @MainThread
    fun takeBack(name: String) {
        scope.launch(writer) {
            for ((file, aside) in places(name)) if (aside.exists() && !file.exists()) aside.renameTo(file)
            asideDir.deleteRecursively()
        }
    }

    @MainThread
    fun dropAside() {
        scope.launch(writer) { asideDir.deleteRecursively() }
    }

    private fun places(name: String) =
        listOf(
            saved(name) to File(asideDir, "saved"),
            sealed(name) to File(asideDir, "sealed"),
            picked(name) to File(asideDir, "picked"),
        )
}
