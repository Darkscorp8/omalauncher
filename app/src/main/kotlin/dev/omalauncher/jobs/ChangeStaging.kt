package dev.omalauncher.jobs

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

enum class ChangeKind {
    ADDED,
    MODIFIED,
    DELETED,
}

data class StagedFileChange(
    val path: String,
    val kind: ChangeKind,
    val preview: String,
    val conflict: Boolean,
)

data class StagingDiff(
    val baseRevision: String,
    val changes: List<StagedFileChange>,
    val conflicts: List<String>,
)

enum class DiffUnavailable {
    NO_COPY,
    APPLIED,
    DISCARDED,
    CHANGED_SINCE_RUN,
    NOT_IN_RUN,
    NOT_TEXT,
    TOO_LONG,
}

sealed interface FileDiff {
    data class Lines(
        val edits: List<LineEdit>,
    ) : FileDiff

    data class Unavailable(
        val reason: DiffUnavailable,
    ) : FileDiff
}

sealed interface ApplyStagingResult {
    data class Applied(
        val fileCount: Int,
    ) : ApplyStagingResult

    data class Conflict(
        val paths: List<String>,
    ) : ApplyStagingResult

    data class Failed(
        val reason: String,
    ) : ApplyStagingResult
}

object ChangeStaging {
    private const val BASE_FILE = "base.json"
    private const val CAPTURE_MARKER = "captured"
    private const val STAGING_DIR = "staging"
    private const val WORK_DIR = "work"
    private const val BASE_VERSION = 1
    private const val MAX_FILES = 2000
    private const val MAX_BYTES = 25L * 1024L * 1024L
    private const val MAX_PREVIEW_BYTES = 8192
    private const val MAX_COUNT_BYTES = 256 * 1024

    fun stageWorkspace(
        runDir: File,
        workdirHost: File,
        workCopyOverride: File? = null,
    ): Result<File> {
        if (!workdirHost.isDirectory) {
            return Result.failure(IllegalArgumentException("workspace directory does not exist"))
        }
        val stagingRoot = File(runDir, STAGING_DIR)
        val workCopy = workCopyOverride ?: File(stagingRoot, WORK_DIR)
        LauncherData.deleteTree(stagingRoot)
        if (workCopyOverride != null) LauncherData.deleteTree(workCopyOverride)
        workCopy.mkdirs()

        val hashes = LinkedHashMap<String, String>()
        var fileCount = 0
        var totalBytes = 0L

        fun copyDir(
            srcDir: File,
            relPrefix: String,
        ) {
            val children = srcDir.listFiles() ?: error("unreadable workspace directory: ${srcDir.absolutePath}")
            for (child in children) {
                if (child.name == ".git") continue
                if (Files.isSymbolicLink(child.toPath())) continue
                val rel = if (relPrefix.isEmpty()) child.name else "$relPrefix/${child.name}"
                if (child.isDirectory) {
                    File(workCopy, rel).mkdirs()
                    copyDir(child, rel)
                } else if (child.isFile) {
                    fileCount++
                    totalBytes += child.length()
                    if (fileCount > MAX_FILES || totalBytes > MAX_BYTES) {
                        error("workspace exceeds staging limit")
                    }
                    val dest = File(workCopy, rel)
                    dest.parentFile?.mkdirs()
                    val bytes = child.readBytes()
                    dest.writeBytes(bytes)
                    hashes[rel] = sha256(bytes)
                }
            }
        }

        return runCatching {
            copyDir(workdirHost, "")
            val baseRev = computeRevision(hashes)
            val hashesJson = JSONObject()
            for ((k, v) in hashes) hashesJson.put(k, v)
            val root =
                JSONObject()
                    .put("baseRevision", baseRev)
                    .put("files", hashesJson)
            Versioned.writeFile(File(stagingRoot, BASE_FILE), BASE_VERSION, root)
            if (workCopyOverride == null) {
                File(stagingRoot, CAPTURE_MARKER).writeText("ok")
            }
            workCopy
        }.onFailure {
            LauncherData.deleteTree(stagingRoot)
        }
    }

    fun isCaptured(runDir: File): Boolean {
        val stagingRoot = File(runDir, STAGING_DIR)
        return File(stagingRoot, CAPTURE_MARKER).isFile && File(stagingRoot, WORK_DIR).isDirectory
    }

    fun computeDiff(
        runDir: File,
        workdirHost: File,
    ): StagingDiff? {
        val stagingRoot = File(runDir, STAGING_DIR)
        val workCopy = File(stagingRoot, WORK_DIR)
        if (!File(stagingRoot, CAPTURE_MARKER).isFile || !workCopy.isDirectory) return null
        val baseJson = Versioned.readFile(File(stagingRoot, BASE_FILE), BASE_VERSION) ?: return null
        val baseRev = baseJson.optString("baseRevision")
        val baseFiles = readBaseFiles(baseJson)
        val stagedFiles = runCatching { scanFiles(workCopy) }.getOrNull() ?: return null

        val changes = ArrayList<StagedFileChange>()
        val conflicts = ArrayList<String>()

        for ((rel, stagedHash) in stagedFiles) {
            val baseHash = baseFiles[rel]
            if (baseHash == null) {
                val liveFile = File(workdirHost, rel)
                val conflict = liveFile.exists()
                if (conflict) conflicts += rel
                changes += StagedFileChange(rel, ChangeKind.ADDED, previewText(File(workCopy, rel)), conflict)
            } else if (baseHash != stagedHash) {
                val liveFile = File(workdirHost, rel)
                val liveHash = if (liveFile.isFile) sha256(liveFile.readBytes()) else null
                val conflict = liveHash != baseHash
                if (conflict) conflicts += rel
                changes += StagedFileChange(rel, ChangeKind.MODIFIED, previewText(File(workCopy, rel)), conflict)
            }
        }

        for ((rel, baseHash) in baseFiles) {
            if (!stagedFiles.containsKey(rel)) {
                val liveFile = File(workdirHost, rel)
                val liveHash = if (liveFile.isFile) sha256(liveFile.readBytes()) else null
                val conflict = liveHash != baseHash
                if (conflict) conflicts += rel
                changes += StagedFileChange(rel, ChangeKind.DELETED, "(deleted)", conflict)
            }
        }

        return StagingDiff(
            baseRevision = baseRev,
            changes = changes.sortedBy { it.path },
            conflicts = conflicts.sorted(),
        )
    }

    fun changedFiles(
        runDir: File,
        workdirHost: File,
    ): List<RunChangedFile>? {
        val diff = computeDiff(runDir, workdirHost) ?: return null
        val workCopy = File(File(runDir, STAGING_DIR), WORK_DIR)
        return diff.changes.map { change ->
            val oldLines =
                when {
                    change.kind == ChangeKind.ADDED -> emptyList()
                    change.conflict -> null
                    else -> linesOf(File(workdirHost, change.path))
                }
            val newLines = if (change.kind == ChangeKind.DELETED) emptyList<String>() else linesOf(File(workCopy, change.path))
            val counts = if (oldLines == null || newLines == null) null else LineDiff.counts(oldLines, newLines)
            RunChangedFile(change.path, counts?.first, counts?.second)
        }
    }

    fun fileDiff(
        runDir: File,
        workdirHost: File,
        path: String,
    ): FileDiff {
        val diff = computeDiff(runDir, workdirHost) ?: return FileDiff.Unavailable(DiffUnavailable.DISCARDED)
        val change = diff.changes.firstOrNull { it.path == path } ?: return FileDiff.Unavailable(DiffUnavailable.NOT_IN_RUN)
        if (change.conflict) return FileDiff.Unavailable(DiffUnavailable.CHANGED_SINCE_RUN)
        val live = File(workdirHost, path)
        val workCopy = File(File(runDir, STAGING_DIR), WORK_DIR)
        val old =
            when (change.kind) {
                ChangeKind.ADDED -> emptyList<String>()
                else -> if (Files.isSymbolicLink(live.toPath())) null else linesOf(live)
            }
        val new = if (change.kind == ChangeKind.DELETED) emptyList<String>() else linesOf(File(workCopy, path))
        if (old == null || new == null) return FileDiff.Unavailable(DiffUnavailable.NOT_TEXT)
        val edits = LineDiff.script(old, new) ?: return FileDiff.Unavailable(DiffUnavailable.TOO_LONG)
        return FileDiff.Lines(edits)
    }

    fun apply(
        runDir: File,
        workdirHost: File,
    ): ApplyStagingResult {
        if (!workdirHost.isDirectory) return ApplyStagingResult.Failed("target directory does not exist")
        val diff = computeDiff(runDir, workdirHost) ?: return ApplyStagingResult.Failed("no staged changes")
        if (diff.conflicts.isNotEmpty()) return ApplyStagingResult.Conflict(diff.conflicts)
        val workCopy = File(File(runDir, STAGING_DIR), WORK_DIR)
        return runCatching {
            for (change in diff.changes) {
                val target = File(workdirHost, change.path)
                when (change.kind) {
                    ChangeKind.ADDED, ChangeKind.MODIFIED -> {
                        target.parentFile?.mkdirs()
                        AtomicFiles.write(target, File(workCopy, change.path).readBytes())
                    }
                    ChangeKind.DELETED -> target.delete()
                }
            }
            ApplyStagingResult.Applied(diff.changes.size)
        }.getOrElse {
            ApplyStagingResult.Failed(it.message ?: "apply failed")
        }
    }

    fun captureGuestWorkCopy(
        runDir: File,
        guestWorkCopy: File,
    ) {
        val stagingRoot = File(runDir, STAGING_DIR)
        val durableWork = File(stagingRoot, WORK_DIR)
        if (!guestWorkCopy.isDirectory) {
            error("staged guest directory missing: ${guestWorkCopy.absolutePath}")
        }
        if (guestWorkCopy == durableWork) {
            File(stagingRoot, CAPTURE_MARKER).writeText("ok")
            return
        }
        LauncherData.deleteTree(durableWork)
        durableWork.mkdirs()
        copyTree(guestWorkCopy, durableWork)
        File(stagingRoot, CAPTURE_MARKER).writeText("ok")
        LauncherData.deleteTree(guestWorkCopy)
    }

    private fun copyTree(
        src: File,
        dst: File,
    ) {
        val children = src.listFiles() ?: error("unreadable staged directory: ${src.absolutePath}")
        for (c in children) {
            if (c.name == ".git" || Files.isSymbolicLink(c.toPath())) continue
            val target = File(dst, c.name)
            if (c.isDirectory) {
                target.mkdirs()
                copyTree(c, target)
            } else if (c.isFile) {
                target.parentFile?.mkdirs()
                target.writeBytes(c.readBytes())
            }
        }
    }

    fun discard(runDir: File) {
        LauncherData.deleteTree(File(runDir, STAGING_DIR))
    }

    private fun readBaseFiles(baseJson: JSONObject): Map<String, String> {
        val obj = baseJson.optJSONObject("files") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k)
            if (v.isNotEmpty()) out[k] = v
        }
        return out
    }

    private fun scanFiles(root: File): Map<String, String> {
        if (!root.isDirectory) error("missing staged directory: ${root.absolutePath}")
        val out = LinkedHashMap<String, String>()
        fun walk(
            dir: File,
            prefix: String,
        ) {
            val children = dir.listFiles() ?: error("unreadable directory: ${dir.absolutePath}")
            for (c in children) {
                if (c.name == ".git" || Files.isSymbolicLink(c.toPath())) continue
                val rel = if (prefix.isEmpty()) c.name else "$prefix/${c.name}"
                if (c.isDirectory) {
                    walk(c, rel)
                } else if (c.isFile) {
                    out[rel] = sha256(c.readBytes())
                }
            }
        }
        walk(root, "")
        return out
    }

    private fun linesOf(file: File): List<String>? {
        if (!file.isFile || file.length() > MAX_COUNT_BYTES) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.any { it == 0.toByte() }) return null
        if (bytes.isEmpty()) return emptyList()
        return bytes.decodeToString().removeSuffix("\n").lines()
    }

    private fun previewText(file: File): String {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return "(unreadable)"
        if (bytes.any { it == 0.toByte() }) return "(binary, ${bytes.size} bytes)"
        val text = bytes.decodeToString()
        return if (text.length > MAX_PREVIEW_BYTES) text.take(MAX_PREVIEW_BYTES) + "\n..." else text
    }

    private fun computeRevision(hashes: Map<String, String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (k in hashes.keys.sorted()) {
            md.update(k.toByteArray())
            md.update(0)
            md.update(hashes.getValue(k).toByteArray())
            md.update(0)
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
