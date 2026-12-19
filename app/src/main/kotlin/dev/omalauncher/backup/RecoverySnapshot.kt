package dev.omalauncher.backup

import android.content.Context
import android.util.Log
import androidx.annotation.WorkerThread
import dev.omalauncher.BuildConfig
import dev.omalauncher.backup.BackupException.Reason
import dev.omalauncher.linux.HomeEditingSteps
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

class RecoverySnapshot(
    private val source: BackupSource,
    private val filesDir: File,
    private val dir: File,
    private val versionCode: Int,
    private val pendingHomeEdits: () -> List<String> = { emptyList() },
    private val freeBytes: (File) -> Long = { it.usableSpace },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun due(): Boolean = read()?.versionCode != versionCode

    @WorkerThread
    fun atStart() {
        try {
            removeLeftovers()
            val last = read()
            if (last?.versionCode == versionCode) return
            val attempts = File(dir, ATTEMPTS)
            val interrupted = attempts.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: 0
            if (interrupted >= MAX_ATTEMPTS) {
                write("not taken: $interrupted attempts were interrupted")
                attempts.delete()
                return
            }
            if (last == null && !hasUserData()) return write("no data before this version")
            val from = last?.versionCode?.let { "version $it" } ?: "an earlier version"
            dir.mkdirs()
            attempts.writeText("${interrupted + 1}")
            val outcome =
                try {
                    "taken: ${take("update from $from", Selection.beforeUpdate(pendingHomeEdits())).name}"
                } catch (e: Exception) {
                    Log.e(TAG, "the recovery copy was not taken", e)
                    "not taken: ${e.message ?: e.javaClass.simpleName}"
                }
            write(outcome)
            attempts.delete()
        } catch (e: Exception) {
            Log.e(TAG, "the recovery copy could not be checked", e)
        }
    }

    fun take(reason: String): File = take(reason, Selection.recovery)

    private fun take(
        reason: String,
        selection: Selection,
    ): File {
        dir.mkdirs()
        val plan = runBlocking { source.plan(selection, BackupSource.Linux.NotRequested, clock()) }
        val need = plan.entries.sumOf { (it.item as? Item.Regular)?.size ?: 0L } + plan.entries.size * ENTRY_BYTES + MARGIN_BYTES
        val free = freeBytes(dir)
        if (free < need) {
            throw BackupException(Reason.LIMIT, "the phone needs ${need shr 20} MB free to keep a copy of the current data, and has ${free shr 20} MB")
        }
        val labelled = Plan(plan.created, plan.appVersionCode, plan.entries, plan.left, plan.notes + "recovery copy $reason")
        val pending = File(dir, PENDING)
        try {
            val written = BackupExport.create(pending, labelled, passphrase = null)
            written.left.firstOrNull { it.omission == Omission.CHANGED }?.let {
                throw BackupException(Reason.CHANGED, "${it.detail} changed while the copy was made: stop Linux and try again")
            }
            BackupExport.check(pending, passphrase = null)
            val file = File(dir, "%015d$SUFFIX".format(clock()))
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE)
            keepNewest()
            return file
        } catch (e: Throwable) {
            pending.delete()
            throw e
        }
    }

    private fun keepNewest() {
        dir.listFiles { f -> f.name.endsWith(SUFFIX) && f.name != PENDING }
            .orEmpty()
            .sortedBy { it.name }
            .dropLast(KEEP)
            .forEach(File::delete)
    }

    private fun removeLeftovers() {
        dir.listFiles()
            .orEmpty()
            .filter { it.name == PENDING || (it.name.startsWith(".") && it.name.endsWith(".tmp")) }
            .forEach(File::delete)
    }

    private fun hasUserData(): Boolean =
        filesDir.list().orEmpty().isNotEmpty() || File(filesDir.parentFile, "shared_prefs").list().orEmpty().isNotEmpty()

    private data class State(
        val versionCode: Int,
        val outcome: String,
    )

    private fun read(): State? =
        runCatching {
            val json = Versioned.readFile(File(dir, STATE), VERSION) ?: return@runCatching null
            State(json.getInt("versionCode"), json.optString("outcome"))
        }.getOrNull()

    private fun write(outcome: String) =
        Versioned.writeFile(File(dir, STATE), VERSION, JSONObject().put("versionCode", versionCode).put("outcome", outcome))

    companion object {
        private const val TAG = "recovery"
        private const val VERSION = 1
        private const val STATE = "state.json"
        private const val ATTEMPTS = "attempts"
        private const val MAX_ATTEMPTS = 2
        private const val PENDING = "pending.omabackup"
        private const val SUFFIX = ".omabackup"
        private const val KEEP = 2
        private const val MARGIN_BYTES = 64L shl 20
        private const val ENTRY_BYTES = 1024L

        fun forApp(context: Context): RecoverySnapshot =
            RecoverySnapshot(
                source = appSource(context, context.filesDir),
                filesDir = context.filesDir,
                dir = File(context.noBackupFilesDir, "recovery"),
                versionCode = BuildConfig.VERSION_CODE,
                pendingHomeEdits = { HomeEditingSteps.pending(context.filesDir) },
            )
    }
}
