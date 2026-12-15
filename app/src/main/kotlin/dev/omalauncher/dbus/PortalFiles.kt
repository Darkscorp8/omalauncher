package dev.omalauncher.dbus

import android.os.FileObserver
import android.util.Log
import dev.omalauncher.system.copyUpTo
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "dbus-portal-files"

data class PortalIncomingFile(
    val name: String,
    val sizeBytes: Long? = null,
    val open: () -> InputStream,
)

sealed interface PortalStageResult {
    data class Success(
        val guestPaths: List<String>,
    ) : PortalStageResult

    data class TooLarge(
        val message: String,
    ) : PortalStageResult

    data class Failed(
        val message: String,
    ) : PortalStageResult
}

data class PortalSaveMeta(
    val displayName: String? = null,
    val lastModified: Long? = null,
)

interface PortalSaveDestination {
    fun readMeta(): PortalSaveMeta?

    fun writeFrom(file: File): Boolean
}

sealed interface PortalSaveFlushResult {
    data object Written : PortalSaveFlushResult

    data class Conflict(
        val retainedFile: File,
    ) : PortalSaveFlushResult

    data class Failed(
        val retainedFile: File,
    ) : PortalSaveFlushResult

    data object NotFound : PortalSaveFlushResult
}

class PortalFiles(
    private val hostRoot: File,
    private val guestRoot: String,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
    private val onSaveIssue: (file: File, isConflict: Boolean) -> Unit = { _, _ -> },
    private val watchSaveFile: Boolean = true,
) {
    private data class SaveSession(
        val id: String,
        val stagingFile: File,
        val destination: PortalSaveDestination,
        val initialMeta: PortalSaveMeta?,
        val closed: AtomicBoolean = AtomicBoolean(false),
        var observer: FileObserver? = null,
    )

    private val saveSessions = ConcurrentHashMap<String, SaveSession>()

    fun stageOpen(
        requestId: String,
        sources: List<PortalIncomingFile>,
    ): PortalStageResult {
        if (sources.isEmpty()) return PortalStageResult.Failed("No files selected")
        val safeId = sanitizeSegment(requestId)
        val reqDir = File(hostRoot, safeId)
        if (!reqDir.exists() && !reqDir.mkdirs()) {
            return PortalStageResult.Failed("Could not create portal directory")
        }
        val usedNames = HashSet<String>()
        val guestPaths = ArrayList<String>(sources.size)
        var totalBytes = 0L
        for (src in sources) {
            val knownSize = src.sizeBytes
            if (knownSize != null && knownSize > maxFileBytes) {
                reqDir.deleteRecursively()
                return PortalStageResult.TooLarge("${src.name} exceeds ${maxFileBytes / (1024 * 1024)} MiB limit")
            }
            val uniqueName = deduplicateName(sanitizeFileName(src.name), usedNames)
            val target = File(reqDir, uniqueName)
            val remainingBudget = (maxTotalBytes - totalBytes).coerceAtMost(maxFileBytes)
            if (remainingBudget <= 0L) {
                reqDir.deleteRecursively()
                return PortalStageResult.TooLarge("Selected files exceed ${maxTotalBytes / (1024 * 1024)} MiB total limit")
            }
            val copied =
                try {
                    src.open().use { input ->
                        target.outputStream().use { out -> input.copyUpTo(out, remainingBudget) }
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Failed staging ${src.name}", e)
                    false
                }
            if (!copied) {
                reqDir.deleteRecursively()
                return PortalStageResult.TooLarge("${src.name} exceeds portal size limit or could not be read")
            }
            totalBytes += target.length()
            guestPaths += "$guestRoot/$safeId/$uniqueName"
        }
        return PortalStageResult.Success(guestPaths)
    }

    fun prepareSave(
        requestId: String,
        suggestedName: String,
        destination: PortalSaveDestination,
    ): String? {
        val safeId = sanitizeSegment(requestId)
        val reqDir = File(hostRoot, safeId)
        if (!reqDir.exists() && !reqDir.mkdirs()) return null
        val safeName = sanitizeFileName(suggestedName)
        val stagingFile = File(reqDir, safeName)
        if (!runCatching { stagingFile.writeBytes(ByteArray(0)) }.isSuccess) return null
        val session =
            SaveSession(
                id = safeId,
                stagingFile = stagingFile,
                destination = destination,
                initialMeta = runCatching { destination.readMeta() }.getOrNull(),
            )
        if (watchSaveFile) {
            val observer =
                object : FileObserver(reqDir, CLOSE_WRITE or MOVED_TO) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path == safeName && stagingFile.isFile && stagingFile.length() > 0L) {
                            flushSave(safeId)
                        }
                    }
                }
            session.observer = observer
            runCatching { observer.startWatching() }
        }
        saveSessions[safeId] = session
        return "$guestRoot/$safeId/$safeName"
    }

    fun flushSave(requestId: String): PortalSaveFlushResult {
        val safeId = sanitizeSegment(requestId)
        val session = saveSessions[safeId] ?: return PortalSaveFlushResult.NotFound
        if (!session.stagingFile.isFile) {
            saveSessions.remove(safeId)
            session.observer?.stopWatching()
            return PortalSaveFlushResult.NotFound
        }
        if (session.stagingFile.length() > maxFileBytes) {
            onSaveIssue(session.stagingFile, false)
            return PortalSaveFlushResult.Failed(session.stagingFile)
        }
        val currentMeta = runCatching { session.destination.readMeta() }.getOrNull()
        val initialMod = session.initialMeta?.lastModified
        val currentMod = currentMeta?.lastModified
        if (initialMod != null && currentMod != null && currentMod != initialMod) {
            session.observer?.stopWatching()
            saveSessions.remove(safeId)
            onSaveIssue(session.stagingFile, true)
            return PortalSaveFlushResult.Conflict(session.stagingFile)
        }
        val ok = runCatching { session.destination.writeFrom(session.stagingFile) }.getOrDefault(false)
        session.observer?.stopWatching()
        saveSessions.remove(safeId)
        return if (ok) {
            session.stagingFile.parentFile?.deleteRecursively()
            PortalSaveFlushResult.Written
        } else {
            onSaveIssue(session.stagingFile, false)
            PortalSaveFlushResult.Failed(session.stagingFile)
        }
    }

    fun cancelSave(requestId: String) {
        val safeId = sanitizeSegment(requestId)
        val session = saveSessions.remove(safeId) ?: return
        session.observer?.stopWatching()
        session.stagingFile.parentFile?.deleteRecursively()
    }

    fun closeAll() {
        val ids = saveSessions.keys.toList()
        ids.forEach { id ->
            saveSessions.remove(id)?.observer?.stopWatching()
        }
    }

    private fun deduplicateName(
        base: String,
        used: MutableSet<String>,
    ): String {
        if (used.add(base)) return base
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ""
        var n = 1
        while (true) {
            val candidate = "$stem ($n)$ext"
            if (used.add(candidate)) return candidate
            n++
        }
    }

    companion object {
        const val MAX_FILE_BYTES = 128L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

        fun sanitizeSegment(raw: String): String {
            val clean = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
            return clean.ifEmpty { "req" }
        }

        fun sanitizeFileName(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val clean = base.replace(Regex("[\\u0000/\\\\]"), "_").trim('.')
            return clean.ifEmpty { "file" }
        }
    }
}
