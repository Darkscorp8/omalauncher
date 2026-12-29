package dev.omalauncher.backup

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.system.Os
import android.util.Log
import androidx.core.content.edit
import dev.omalauncher.R
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.Subsystem
import dev.omalauncher.linux.pacmanInstall
import dev.omalauncher.linux.trackedJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface RestoreState {
    data object Idle : RestoreState

    data object Reading : RestoreState

    data class NeedsPassphrase(
        val wrong: Boolean,
    ) : RestoreState

    data class Ready(
        val preview: RestorePreview,
    ) : RestoreState

    data object Working : RestoreState

    data class Done(
        val report: RestoreReport,
    ) : RestoreState

    data class Undone(
        val report: RestoreReport,
    ) : RestoreState

    data class Failed(val failure: RestoreFailure) : RestoreState
}

class RestoreRun(
    private val context: Context,
    private val proot: Proot,
    private val pacman: Pacman,
    private val scope: CoroutineScope,
    private val installed: () -> Boolean,
    private val managed: (File) -> Boolean,
    private val onRestoreBlocked: (Boolean) -> Unit = {},
    private val onPackagesChanged: () -> Unit = {},
) {
    private val recovery = RecoverySnapshot.forApp(context)
    private val env = AndroidEnv()
    private val restore = BackupRestore(env)
    private val lock = Mutex()
    private val file = File(context.cacheDir, "restore/pending.omabackup")
    private val _state = MutableStateFlow<RestoreState>(RestoreState.Idle)
    val state: StateFlow<RestoreState> = _state.asStateFlow()
    private val _status = MutableStateFlow<RestoreStatus?>(null)
    val status: StateFlow<RestoreStatus?> = _status.asStateFlow()
    private val _packages = MutableStateFlow<JobState>(JobState.Idle)
    val packages: StateFlow<JobState> = _packages.asStateFlow()

    fun refresh() {
        scope.launch(Dispatchers.IO) { lock.withLock { _status.value = restore.status() } }
    }

    fun recover() {
        scope.launch(Dispatchers.IO) {
            recoverNow()
        }
    }

    suspend fun recoverNow() {
        lock.withLock {
            onRestoreBlocked(true)
            try {
                if (restore.recover()) Log.w(TAG, "an earlier restore was interrupted and was put back")
                _status.value = restore.status()
            } finally {
                onRestoreBlocked(restore.hasPendingInvalidation())
            }
        }
    }

    fun pick(uri: Uri) {
        if (busy()) return
        scope.launch(Dispatchers.IO) {
            _state.value = RestoreState.Reading
            try {
                lock.withLock {
                    copy(uri)
                    read(null)
                }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun unlock(passphrase: CharArray) {
        if (busy()) return
        scope.launch(Dispatchers.IO) {
            _state.value = RestoreState.Reading
            try {
                lock.withLock { read(passphrase) }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private fun read(passphrase: CharArray?) {
        _state.value = RestoreState.Ready(restore.preview(file, passphrase))
    }

    private fun fail(e: Exception) {
        Log.w(TAG, "backup could not be read", e)
        _state.value = when ((e as? BackupException)?.reason) {
            BackupException.Reason.PASSPHRASE_NEEDED -> RestoreState.NeedsPassphrase(wrong = false)
            BackupException.Reason.PASSPHRASE_WRONG -> RestoreState.NeedsPassphrase(wrong = true)
            else -> RestoreState.Failed(RestoreFailure(RestorePhase.READ, e))
        }
    }

    private fun busy() = _state.value == RestoreState.Working || _state.value == RestoreState.Reading

    fun confirm() {
        val preview = (_state.value as? RestoreState.Ready)?.preview ?: return
        _state.value = RestoreState.Working
        scope.launch(Dispatchers.IO) {
            var phase = RestorePhase.RECOVER
            try {
                lock.withLock {
                    onRestoreBlocked(true)
                    try {
                        val report = restore.restore(preview) { phase = it }
                        phase = RestorePhase.STATUS
                        _status.value = restore.status()
                        _state.value = RestoreState.Done(report)
                    } finally {
                        onRestoreBlocked(restore.hasPendingInvalidation())
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "restore failed at $phase", e)
                _state.value = RestoreState.Failed(RestoreFailure(phase, e))
            } finally {
                discard()
            }
        }
    }

    fun undo() {
        if (busy()) return
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                onRestoreBlocked(true)
                try {
                    _state.value = RestoreState.Working
                    val report = restore.undo()
                    _status.value = restore.status()
                    _state.value = report?.let { RestoreState.Undone(it) } ?: RestoreState.Idle
                } finally {
                    onRestoreBlocked(restore.hasPendingInvalidation())
                }
            }
        }
    }

    suspend fun applyWaiting(): RestoreReport? =
        lock.withLock {
            restore.applyPendingGuest()?.also { _status.value = restore.status() }
        }

    fun reinstallPackages() {
        scope.launch(Dispatchers.IO) {
            val list = lock.withLock { restore.packageList() }
            if (list.isEmpty()) return@launch
            val (ok, _) =
                try {
                    proot.trackedJob(
                        R.string.backup_packages_job,
                        pacmanInstall(list, refresh = true),
                        GuestOwner.System(Subsystem.BACKUP),
                        pacman.lock,
                    ) { _packages.value = it }
                } finally {
                    onPackagesChanged()
                }
            if (ok) {
                lock.withLock {
                    restore.packagesInstalled()
                    _status.value = restore.status()
                }
            }
        }
    }

    fun dismiss() {
        if (busy()) return
        _state.value = RestoreState.Idle
        discard()
    }

    private fun discard() {
        file.delete()
    }

    private fun copy(uri: Uri) {
        file.parentFile?.mkdirs()
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("the chosen file cannot be read")
        input.use { source -> file.outputStream().use { source.copyTo(it, BackupFormat.COPY_BYTES) } }
    }

    private inner class AndroidEnv : RestoreEnv {
        override val filesDir: File get() = proot.filesDir

        override fun prefs(name: String): RestorePrefs = Shared(BackupPreferences.open(context, name))

        override fun linuxHome(): File? = if (installed()) proot.home else null

        override fun isGuestManaged(file: File): Boolean = managed(file)

        override fun isInstalled(packageName: String): Boolean = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.isSuccess

        override fun chmod(
            file: File,
            mode: Int,
        ) = Os.chmod(file.path, mode)

        override fun freeBytes(): Long = filesDir.usableSpace

        override fun keepRecoveryCopy(reason: String) {
            recovery.take(reason)
        }
    }

    private class Shared(
        private val prefs: SharedPreferences,
    ) : RestorePrefs {
        override fun all(): Map<String, Any?> = prefs.all

        override fun replace(
            gone: Set<String>,
            put: Map<String, Any?>,
        ) {
            prefs.edit(commit = true) {
                for (key in gone) remove(key)
                for ((key, value) in put) {
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is String -> putString(key, value)
                        is Set<*> -> putStringSet(key, value.map { it as String }.toSet())
                        else -> error("$key holds a type preferences cannot store")
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "restore"
    }
}
