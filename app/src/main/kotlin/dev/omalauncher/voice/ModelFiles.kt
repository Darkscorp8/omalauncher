package dev.omalauncher.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.R
import dev.omalauncher.net.openHttp
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.widgets.lang.hex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal class ModelFiles(
    val tag: String,
    val title: String,
    private val folder: String,
    private val parts: List<Part>,
    private val pref: String,
    private val archives: List<Archive> = emptyList(),
) {
    class Part(
        val name: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val shared: Boolean = false,
    ) {
        init {
            require("/resolve/main/" !in url) { "$url changes when its repository does: put a commit's id in place of main" }
        }
    }

    class Archive(
        val part: Part,
        val expectedFiles: List<String>,
        val maxExtractedBytes: Long = ArchiveExtractor.DEFAULT_MAX_EXTRACTED_BYTES,
        val maxEntries: Int = ArchiveExtractor.DEFAULT_MAX_ENTRIES,
    )

    val size = parts.sumOf { it.size } + archives.sumOf { it.part.size }

    fun dir(context: Context) = File(context.noBackupFilesDir, folder)

    private fun file(
        context: Context,
        part: Part,
    ) = File(dir(context), part.name)

    private fun archiveDone(
        context: Context,
        archive: Archive,
    ) = archive.expectedFiles.all {
        val f = File(dir(context), it)
        f.isFile && f.length() > 0L
    }

    private fun partial(
        context: Context,
        part: Part,
    ) = File("${file(context, part).path}.${part.sha256.take(8)}$PARTIAL")

    fun downloaded(context: Context) = parts.all { file(context, it).length() == it.size } && archives.all { archiveDone(context, it) }

    fun revision(context: Context): String? {
        if (!downloaded(context)) return null
        val partSig = parts.joinToString("|") {
            val f = file(context, it)
            "${it.name}:${f.length()}:${f.lastModified()}"
        }
        val archSig = archives.flatMap { it.expectedFiles }.joinToString("|") {
            val f = File(dir(context), it)
            "$it:${f.length()}:${f.lastModified()}"
        }
        return if (archSig.isEmpty()) partSig else "$partSig|$archSig"
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Volatile
    private var onState: MutableState<Boolean>? = null

    /** Compose: a write in snapshotFlow's read-only snapshot throws, and the first reader can be the drawer's. */
    internal fun onState(saved: () -> Boolean): MutableState<Boolean> = onState ?: synchronized(this) { onState ?: mutableStateOf(saved()).also { onState = it } }

    fun on(context: Context): Boolean = onState { prefs(context).getBoolean(pref, true) }.value

    fun setOn(
        context: Context,
        on: Boolean,
    ) {
        onState { on }.value = on
        prefs(context).edit { putBoolean(pref, on) }
    }

    fun used(context: Context) = on(context) && downloaded(context)

    var done by mutableLongStateOf(0L)
        private set

    var downloading by mutableStateOf(false)
        private set

    var checking by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    var changes by mutableIntStateOf(0)
        private set

    @Volatile private var cancelled = false

    private val main = Handler(Looper.getMainLooper())

    fun size(
        context: Context,
        bytes: Long,
    ): String = Formatter.formatShortFileSize(context, bytes)

    @MainThread
    fun download(context: Context) {
        if (downloading) return
        val app = context.applicationContext
        cancelled = false
        error = null
        downloading = true
        downloads.add(this)
        done = parts.sumOf { have(app, it) } + archives.sumOf { if (archiveDone(app, it)) it.part.size else have(app, it.part) }
        Thread({
            val failed =
                try {
                    fetchAll(app)
                    null
                } catch (e: Exception) {
                    if (!cancelled) Log.w(tag, "download failed", e)
                    e.message ?: e.toString()
                }
            main.post {
                downloading = false
                changes++
                if (failed == null) setOn(app, true) else if (!cancelled) error = failed
                downloads.remove(this)
            }
        }, "$tag-download").start()
    }

    fun cancel() {
        cancelled = true
    }

    @MainThread
    fun delete(context: Context) {
        cancel()
        error = null
        val dir = dir(context)
        Thread({
            if (parts.none { it.shared } && archives.isEmpty()) {
                dir.deleteRecursively()
            } else {
                for (part in parts) {
                    if (!part.shared) {
                        val f = File(dir, part.name)
                        f.delete()
                        File(f.path + PARTIAL).delete()
                        partial(context, part).delete()
                        pruneEmptyParents(f.parentFile, dir)
                    }
                }
                for (archive in archives) {
                    val archFile = File(dir, archive.part.name)
                    archFile.delete()
                    File(archFile.path + PARTIAL).delete()
                    partial(context, archive.part).delete()
                    for (rel in archive.expectedFiles) {
                        val f = File(dir, rel)
                        f.delete()
                        pruneEmptyParents(f.parentFile, dir)
                    }
                }
            }
            main.post { changes++ }
        }, "$tag-delete").start()
    }

    private fun pruneEmptyParents(
        start: File?,
        root: File,
    ) {
        var cur = start
        while (cur != null && cur != root) {
            if (cur.list()?.isEmpty() == true) cur.delete() else break
            cur = cur.parentFile
        }
    }

    private fun have(
        context: Context,
        part: Part,
    ): Long {
        val f = file(context, part)
        return if (f.length() == part.size) part.size else partial(context, part).length().coerceAtMost(part.size)
    }

    private fun fetchAll(context: Context) {
        val haveBytes = parts.sumOf { have(context, it) } + archives.sumOf { if (archiveDone(context, it)) it.part.size else have(context, it.part) }
        val missing = size - haveBytes
        val free = dir(context).apply { mkdirs() }.usableSpace
        if (free < missing + SPARE) throw IOException(context.getString(R.string.voice_parakeet_space, size(context, missing)))
        var before = 0L
        for (part in parts) {
            val start = before
            fetch(context, part) { n -> main.post { done = start + n } }
            before += part.size
        }
        for (archive in archives) {
            val start = before
            if (!archiveDone(context, archive)) {
                fetch(context, archive.part) { n -> main.post { done = start + n } }
                val archiveFile = file(context, archive.part)
                try {
                    ArchiveExtractor.extractTarBz2(
                        archiveFile = archiveFile,
                        targetDir = dir(context),
                        expectedFiles = archive.expectedFiles,
                        maxExtractedBytes = archive.maxExtractedBytes,
                        maxEntries = archive.maxEntries,
                        cancelled = { cancelled },
                    )
                } finally {
                    archiveFile.delete()
                }
            }
            before += archive.part.size
        }
    }

    private fun fetch(
        context: Context,
        part: Part,
        progress: (Long) -> Unit,
    ) {
        val target = file(context, part)
        if (target.length() == part.size) return progress(part.size)
        target.parentFile?.mkdirs()
        File(target.path + PARTIAL).delete()
        val partial = partial(context, part)
        var have = partial.length()
        if (have > part.size) {
            partial.delete()
            have = 0
        }
        if (have < part.size) {
            val c = openHttp(part.url, readTimeout = 30_000)
            try {
                c.useCaches = false
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                when (val code = c.responseCode) {
                    200 -> have = 0
                    206 -> {}
                    else -> throw IOException("HTTP $code")
                }
                FileOutputStream(partial, have > 0).use { out ->
                    c.inputStream.use { input ->
                        val buffer = ByteArray(256 * 1024)
                        var reported = have
                        while (true) {
                            if (cancelled) throw IOException("cancelled")
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            have += n
                            if (have - reported >= REPORT) {
                                reported = have
                                progress(have)
                            }
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
        }
        progress(have)
        main.post { checking = true }
        val sound =
            try {
                partial.length() == part.size && sha256(partial) == part.sha256
            } finally {
                main.post { checking = false }
            }
        if (!sound) {
            partial.delete()
            throw IOException(context.getString(R.string.voice_parakeet_damaged))
        }
        AtomicFiles.publish(partial, target)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().hex()
    }

    internal companion object {
        const val PREFS = "speech"

        val downloads = mutableStateListOf<ModelFiles>()
        private const val PARTIAL = ".part"
        private const val REPORT = 1024 * 1024L
        private const val SPARE = 200 * 1024 * 1024L
    }
}
