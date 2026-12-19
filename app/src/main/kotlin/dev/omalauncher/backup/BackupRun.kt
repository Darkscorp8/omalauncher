package dev.omalauncher.backup

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import android.util.Log
import dev.omalauncher.BuildConfig
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.Subsystem
import dev.omalauncher.linux.run
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal fun appSource(
    context: Context,
    filesDir: File,
) = BackupSource(
    filesDir = filesDir,
    preferences = { name -> BackupPreferences.open(context, name).all },
    modeOf = { path -> Os.lstat(path.toString()).st_mode and 0xFFF },
    appVersionCode = BuildConfig.VERSION_CODE,
)

sealed interface BackupState {
    data object Idle : BackupState

    data class Working(
        val stage: Stage,
        val done: Long,
        val total: Long,
    ) : BackupState

    data class Done(
        val areas: Set<Area>,
        val left: List<Left>,
        val bytes: Long,
    ) : BackupState

    data object Cancelled : BackupState

    data object Failed : BackupState

    enum class Stage { COLLECTING, WRITING, CHECKING, SAVING }
}

class BackupRun(
    private val context: Context,
    private val proot: Proot,
    private val scope: CoroutineScope,
    private val installed: () -> Boolean,
    private val running: () -> Boolean,
) {
    private val source = appSource(context, proot.filesDir)
    private val work = File(context.cacheDir, "backup")
    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()
    private var job: Job? = null

    fun start(
        destination: Uri,
        passphrase: CharArray?,
    ) {
        if (job?.isActive == true) return
        val linux = linux()
        val saf = SafDestination(context.contentResolver, destination)
        val file = File(work, PENDING)
        job =
            scope.launch(Dispatchers.IO) {
                val active = currentCoroutineContext()
                try {
                    _state.value = BackupState.Working(BackupState.Stage.COLLECTING, 0, 0)
                    work.mkdirs()
                    val plan = source.plan(Selection.portable(encrypted = passphrase != null), linux = linux, created = System.currentTimeMillis())
                    val written =
                        BackupExport.create(file, plan, passphrase) { done, total ->
                            active.ensureActive()
                            _state.value = BackupState.Working(BackupState.Stage.WRITING, done, total)
                        }
                    _state.value = BackupState.Working(BackupState.Stage.CHECKING, 0, 0)
                    BackupExport.check(file, passphrase)
                    val bytes = file.length()
                    _state.value = BackupState.Working(BackupState.Stage.SAVING, 0, 0)
                    BackupExport.publish(file, saf)
                    _state.value = BackupState.Done(written.areas, written.left, bytes)
                } catch (e: CancellationException) {
                    saf.removeQuietly()
                    _state.value = BackupState.Cancelled
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "backup failed", e)
                    saf.removeQuietly()
                    _state.value = BackupState.Failed
                } finally {
                    file.delete()
                    passphrase?.fill('\u0000')
                }
            }
    }

    fun cancel() {
        job?.cancel()
    }

    private fun linux(): BackupSource.Linux =
        when {
            !installed() -> BackupSource.Linux.NotInstalled
            !running() -> BackupSource.Linux.NotRunning
            else -> BackupSource.Linux.Running { command -> guest(command) }
        }

    private suspend fun guest(command: String): GuestAnswer =
        withContext(Dispatchers.IO) {
            val out = StringBuilder()
            val code = proot.run(command, GuestOwner.System(Subsystem.BACKUP)) { out.append(it).append('\n') }
            GuestAnswer(code, out.toString())
        }

    private class SafDestination(
        private val resolver: ContentResolver,
        private val uri: Uri,
    ) : BackupExport.Destination {
        override fun openWrite() = resolver.openOutputStream(uri, "wt") ?: throw IOException("the chosen file cannot be written")

        override fun openRead() = resolver.openInputStream(uri) ?: throw IOException("the saved file cannot be read")

        override fun remove() {
            DocumentsContract.deleteDocument(resolver, uri)
        }

        fun removeQuietly() {
            runCatching { remove() }.onFailure { Log.w(TAG, "could not remove the unfinished backup", it) }
        }
    }

    private companion object {
        const val TAG = "backup"
        const val PENDING = "pending.omabackup"
    }
}
