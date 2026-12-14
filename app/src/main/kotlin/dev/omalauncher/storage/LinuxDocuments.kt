package dev.omalauncher.storage

import android.os.CancellationSignal
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Base64

data class PosixStat(
    val isRegularFile: Boolean,
    val isDirectory: Boolean,
    val isSymbolicLink: Boolean,
    val nlink: Int,
    val size: Long,
    val lastModified: Long,
    val dev: Long,
    val ino: Long,
)

interface PosixOps {
    fun lstat(path: Path): PosixStat?

    fun openReadStream(path: Path): InputStream

    fun openReadFd(path: Path): FileDescriptor? = null
}

object AndroidPosixOps : PosixOps {
    override fun lstat(path: Path): PosixStat? =
        try {
            val st = Os.lstat(path.toString())
            PosixStat(
                isRegularFile = OsConstants.S_ISREG(st.st_mode),
                isDirectory = OsConstants.S_ISDIR(st.st_mode),
                isSymbolicLink = OsConstants.S_ISLNK(st.st_mode),
                nlink = st.st_nlink.toInt(),
                size = st.st_size,
                lastModified = st.st_mtime * 1000L,
                dev = st.st_dev,
                ino = st.st_ino,
            )
        } catch (_: Throwable) {
            null
        }

    override fun openReadStream(path: Path): InputStream {
        val fd = openReadFd(path) ?: throw FileNotFoundException(path.fileName?.toString() ?: "file")
        return object : FileInputStream(fd) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    runCatching { Os.close(fd) }
                }
            }
        }
    }

    override fun openReadFd(path: Path): FileDescriptor {
        val fd = Os.open(path.toString(), OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
        try {
            val st = Os.fstat(fd)
            if (!OsConstants.S_ISREG(st.st_mode) || st.st_nlink > 1L) {
                throw FileNotFoundException("not an unconfined regular file")
            }
            return fd
        } catch (t: Throwable) {
            runCatching { Os.close(fd) }
            throw t
        }
    }
}

object JvmPosixOps : PosixOps {
    override fun lstat(path: Path): PosixStat? {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null
        val attrs =
            runCatching { Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
                ?: return null
        val nlink =
            runCatching { (Files.getAttribute(path, "unix:nlink", LinkOption.NOFOLLOW_LINKS) as? Number)?.toInt() }.getOrNull() ?: 1
        val dev =
            runCatching { (Files.getAttribute(path, "unix:dev", LinkOption.NOFOLLOW_LINKS) as? Number)?.toLong() }.getOrNull() ?: 0L
        val ino =
            runCatching { (Files.getAttribute(path, "unix:ino", LinkOption.NOFOLLOW_LINKS) as? Number)?.toLong() }.getOrNull() ?: 0L
        return PosixStat(
            isRegularFile = attrs.isRegularFile,
            isDirectory = attrs.isDirectory,
            isSymbolicLink = attrs.isSymbolicLink,
            nlink = nlink,
            size = if (attrs.isDirectory) 0L else attrs.size(),
            lastModified = attrs.lastModifiedTime().toMillis(),
            dev = dev,
            ino = ino,
        )
    }

    override fun openReadStream(path: Path): InputStream {
        val st = lstat(path) ?: throw FileNotFoundException(path.fileName?.toString() ?: "file")
        if (st.isSymbolicLink || !st.isRegularFile || st.nlink > 1) {
            throw FileNotFoundException("not an unconfined regular file")
        }
        return Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
    }
}

class LinuxDocuments(
    private val filesDir: File,
    private val posix: PosixOps = AndroidPosixOps,
    private val onRootsInvalidated: (oldRootIds: List<String>, oldDocIds: List<String>) -> Unit = { _, _ -> },
) {
    data class FolderConfig(
        val name: String,
        val enabled: Boolean,
        val writable: Boolean,
        val generation: Int,
    )

    data class DocumentId(
        val installGeneration: Int,
        val folderGeneration: Int,
        val folder: String,
        val relPath: String,
    )

    data class ResolvedEntry(
        val id: DocumentId,
        val encodedId: String,
        val folder: FolderConfig,
        val file: File,
        val stat: PosixStat,
        val isRoot: Boolean,
    )

    data class StagedWrite(
        val docId: String,
        val installGeneration: Int,
        val folder: FolderConfig,
        val targetFile: File,
        val originalStat: PosixStat,
        val stageFile: File,
    )

    private data class StoreState(
        val installGeneration: Int,
        val folders: Map<String, FolderConfig>,
    )

    private val lock = Any()
    private val configFile = File(filesDir, FILE_NAME)
    private val rootfs = File(filesDir, "arch")
    private val homeDir = File(rootfs, "root")
    private val stagingDir = File(filesDir, "tmp")

    var changes by mutableIntStateOf(0)
        private set

    fun isLinuxAvailable(): Boolean {
        val rootStat = posix.lstat(rootfs.toPath()) ?: return false
        if (rootStat.isSymbolicLink || !rootStat.isDirectory) return false
        val homeStat = posix.lstat(homeDir.toPath()) ?: return false
        return !homeStat.isSymbolicLink && homeStat.isDirectory
    }

    fun folders(): List<FolderConfig> =
        synchronized(lock) {
            val state = readState()
            SUGGESTED_FOLDERS.map { name -> state.folders.getValue(name) }
        }

    fun enabledFolders(): List<FolderConfig> = folders().filter { it.enabled }

    fun installGeneration(): Int = synchronized(lock) { readState().installGeneration }

    fun setEnabled(
        folder: String,
        enabled: Boolean,
    ) {
        require(folder in SUGGESTED_FOLDERS) { "unknown folder: $folder" }
        val invalidatedRoots = ArrayList<String>()
        val invalidatedDocs = ArrayList<String>()
        synchronized(lock) {
            val state = readState()
            val current = state.folders.getValue(folder)
            if (current.enabled == enabled) return
            if (enabled) {
                if (!isLinuxAvailable()) throw IOException("Linux is not installed")
                val dir = File(homeDir, folder)
                val existing = posix.lstat(dir.toPath())
                if (existing != null) {
                    if (existing.isSymbolicLink || !existing.isDirectory) throw IOException("unsafe folder: $folder")
                } else {
                    if (!dir.mkdir()) throw IOException("cannot create $folder")
                }
            } else {
                invalidatedRoots += encodeRootId(state.installGeneration, current)
                invalidatedDocs += encodeDocumentId(state.installGeneration, current, "")
            }
            val next =
                if (enabled) {
                    current.copy(enabled = true, writable = false)
                } else {
                    current.copy(enabled = false, writable = false, generation = current.generation + 1)
                }
            writeState(state.copy(folders = state.folders + (folder to next)))
        }
        changes++
        if (invalidatedRoots.isNotEmpty() || invalidatedDocs.isNotEmpty()) {
            onRootsInvalidated(invalidatedRoots, invalidatedDocs)
        }
    }

    fun setWritable(
        folder: String,
        writable: Boolean,
    ) {
        require(folder in SUGGESTED_FOLDERS) { "unknown folder: $folder" }
        val invalidatedRoots = ArrayList<String>()
        val invalidatedDocs = ArrayList<String>()
        synchronized(lock) {
            val state = readState()
            val current = state.folders.getValue(folder)
            if (!current.enabled || current.writable == writable) return
            val nextGen =
                if (!writable) {
                    invalidatedRoots += encodeRootId(state.installGeneration, current)
                    invalidatedDocs += encodeDocumentId(state.installGeneration, current, "")
                    current.generation + 1
                } else {
                    current.generation
                }
            writeState(state.copy(folders = state.folders + (folder to current.copy(writable = writable, generation = nextGen))))
        }
        changes++
        if (invalidatedRoots.isNotEmpty() || invalidatedDocs.isNotEmpty()) {
            onRootsInvalidated(invalidatedRoots, invalidatedDocs)
        }
    }

    fun rotateInstallation() {
        val invalidatedRoots = ArrayList<String>()
        val invalidatedDocs = ArrayList<String>()
        synchronized(lock) {
            val state = readState()
            for (folder in state.folders.values) {
                if (folder.enabled) {
                    invalidatedRoots += encodeRootId(state.installGeneration, folder)
                    invalidatedDocs += encodeDocumentId(state.installGeneration, folder, "")
                }
            }
            val rotated =
                state.folders.mapValues { (_, f) ->
                    f.copy(enabled = false, writable = false, generation = f.generation + 1)
                }
            writeState(StoreState(installGeneration = state.installGeneration + 1, folders = rotated))
        }
        changes++
        onRootsInvalidated(invalidatedRoots, invalidatedDocs)
    }

    fun rootId(folder: FolderConfig): String = encodeRootId(installGeneration(), folder)

    fun rootDocumentId(folder: FolderConfig): String = encodeDocumentId(installGeneration(), folder, "")

    fun decodeDocumentId(raw: String): DocumentId? =
        synchronized(lock) {
            decodeDocumentIdLocked(raw, readState())
        }

    fun resolve(rawDocId: String): ResolvedEntry =
        synchronized(lock) {
            val state = readState()
            resolveLocked(rawDocId, state)
        }

    fun listChildren(
        rawParentId: String,
        cancelled: () -> Boolean = { false },
    ): List<ResolvedEntry> {
        val parent = resolve(rawParentId)
        if (!parent.stat.isDirectory) throw FileNotFoundException("not a directory")
        val state = synchronized(lock) { readState() }
        val out = ArrayList<ResolvedEntry>()
        Files.newDirectoryStream(parent.file.toPath()).use { stream ->
            for (childPath in stream) {
                if (cancelled()) throw CancelledException()
                val name = childPath.fileName?.toString() ?: continue
                if (name.startsWith(STAGE_PREFIX)) continue
                val st = posix.lstat(childPath) ?: continue
                if (st.isSymbolicLink) continue
                if (!st.isDirectory && (!st.isRegularFile || st.nlink > 1)) continue
                val childRel = if (parent.id.relPath.isEmpty()) name else "${parent.id.relPath}/$name"
                val childId = parent.id.copy(relPath = childRel)
                val encoded = encodeDocumentId(state.installGeneration, parent.folder, childRel)
                out += ResolvedEntry(childId, encoded, parent.folder, childPath.toFile(), st, isRoot = false)
            }
        }
        return out.sortedWith(compareBy<ResolvedEntry>({ !it.stat.isDirectory }, { it.file.name.lowercase() }))
    }

    fun isChildDocument(
        rawParentId: String,
        rawDocId: String,
    ): Boolean =
        runCatching {
            val parent = resolve(rawParentId)
            val doc = resolve(rawDocId)
            if (parent.id.installGeneration != doc.id.installGeneration) return false
            if (parent.id.folderGeneration != doc.id.folderGeneration) return false
            if (parent.id.folder != doc.id.folder) return false
            if (parent.id.relPath.isEmpty()) return true
            doc.id.relPath == parent.id.relPath || doc.id.relPath.startsWith("${parent.id.relPath}/")
        }.getOrDefault(false)

    fun openReadStream(
        rawDocId: String,
        signal: CancellationSignal? = null,
    ): InputStream {
        signal?.throwIfCanceled()
        val entry = resolve(rawDocId)
        if (!entry.stat.isRegularFile || entry.stat.nlink > 1) throw FileNotFoundException("not a regular file")
        val stream = posix.openReadStream(entry.file.toPath())
        if (!isLinuxAvailable()) {
            stream.close()
            throw FileNotFoundException("Linux unavailable")
        }
        return stream
    }

    fun openReadFd(
        rawDocId: String,
        signal: CancellationSignal? = null,
    ): FileDescriptor {
        signal?.throwIfCanceled()
        val entry = resolve(rawDocId)
        if (!entry.stat.isRegularFile || entry.stat.nlink > 1) throw FileNotFoundException("not a regular file")
        return posix.openReadFd(entry.file.toPath()) ?: throw FileNotFoundException("fd unavailable")
    }

    fun createDocument(
        rawParentId: String,
        isDir: Boolean,
        displayName: String,
    ): ResolvedEntry {
        val parent = resolve(rawParentId)
        if (!parent.folder.writable) throw SecurityException("folder is read-only")
        if (!parent.stat.isDirectory) throw FileNotFoundException("parent is not a directory")
        checkName(displayName)
        val unique = uniqueName(parent.file, displayName, isDir)
        val target = File(parent.file, unique)
        if (isDir) {
            Files.createDirectory(target.toPath())
        } else {
            Files.createFile(target.toPath())
        }
        val childRel = if (parent.id.relPath.isEmpty()) unique else "${parent.id.relPath}/$unique"
        val id = encodeDocumentId(parent.id.installGeneration, parent.folder, childRel)
        return resolve(id)
    }

    fun renameDocument(
        rawDocId: String,
        displayName: String,
    ): ResolvedEntry {
        val entry = resolve(rawDocId)
        if (!entry.folder.writable) throw SecurityException("folder is read-only")
        if (entry.isRoot) throw SecurityException("cannot rename root")
        checkName(displayName)
        val parentDir = entry.file.parentFile ?: throw FileNotFoundException("no parent")
        if (entry.file.name == displayName) return entry
        val target = File(parentDir, displayName)
        if (posix.lstat(target.toPath()) != null) throw IOException("$displayName already exists")
        Files.move(entry.file.toPath(), target.toPath())
        val parentRel = entry.id.relPath.substringBeforeLast('/', "")
        val newRel = if (parentRel.isEmpty()) displayName else "$parentRel/$displayName"
        return resolve(encodeDocumentId(entry.id.installGeneration, entry.folder, newRel))
    }

    fun deleteDocument(rawDocId: String) {
        val entry = resolve(rawDocId)
        if (!entry.folder.writable) throw SecurityException("folder is read-only")
        if (entry.isRoot) throw SecurityException("cannot delete root")
        deleteSafely(entry.file.toPath())
    }

    fun prepareStagedWrite(
        rawDocId: String,
        truncate: Boolean,
    ): StagedWrite {
        val entry = resolve(rawDocId)
        if (!entry.folder.writable) throw SecurityException("folder is read-only")
        if (!entry.stat.isRegularFile || entry.stat.nlink > 1) throw FileNotFoundException("not a regular file")
        stagingDir.mkdirs()
        val stageFile = File.createTempFile(STAGE_PREFIX, ".tmp", stagingDir)
        try {
            if (!truncate) {
                posix.openReadStream(entry.file.toPath()).use { input ->
                    stageFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            return StagedWrite(
                docId = entry.encodedId,
                installGeneration = entry.id.installGeneration,
                folder = entry.folder,
                targetFile = entry.file,
                originalStat = entry.stat,
                stageFile = stageFile,
            )
        } catch (t: Throwable) {
            stageFile.delete()
            throw t
        }
    }

    fun commitStagedWrite(staged: StagedWrite): Boolean {
        try {
            val current =
                synchronized(lock) {
                    val state = readState()
                    if (state.installGeneration != staged.installGeneration) return false
                    val cfg = state.folders[staged.folder.name] ?: return false
                    if (!cfg.enabled || !cfg.writable || cfg.generation != staged.folder.generation) return false
                    runCatching { resolveLocked(staged.docId, state) }.getOrNull() ?: return false
                }
            if (!current.stat.isRegularFile || current.stat.nlink > 1) return false
            if (current.stat.dev != staged.originalStat.dev ||
                current.stat.ino != staged.originalStat.ino ||
                current.stat.size != staged.originalStat.size ||
                current.stat.lastModified != staged.originalStat.lastModified
            ) {
                return false
            }
            AtomicFiles.publish(staged.stageFile, staged.targetFile)
            return true
        } finally {
            staged.stageFile.delete()
        }
    }

    fun discardStagedWrite(staged: StagedWrite) {
        staged.stageFile.delete()
    }

    private fun deleteSafely(path: Path) {
        val st = posix.lstat(path) ?: return
        if (st.isSymbolicLink) throw IOException("refusing symlink")
        if (st.isDirectory) {
            Files.newDirectoryStream(path).use { stream ->
                for (child in stream) deleteSafely(child)
            }
        }
        Files.delete(path)
    }

    private fun resolveLocked(
        rawDocId: String,
        state: StoreState,
    ): ResolvedEntry {
        val id = decodeDocumentIdLocked(rawDocId, state) ?: throw FileNotFoundException("invalid document id")
        if (!isLinuxAvailable()) throw FileNotFoundException("Linux unavailable")
        val folderConfig = state.folders[id.folder] ?: throw FileNotFoundException("unknown folder")
        val folderDir = File(homeDir, folderConfig.name)
        val folderStat = posix.lstat(folderDir.toPath()) ?: throw FileNotFoundException("missing folder")
        if (folderStat.isSymbolicLink || !folderStat.isDirectory) throw FileNotFoundException("invalid folder")
        if (id.relPath.isEmpty()) {
            return ResolvedEntry(id, rawDocId, folderConfig, folderDir, folderStat, isRoot = true)
        }
        var currentFile = folderDir
        val segments = id.relPath.split('/')
        for (i in segments.indices) {
            currentFile = File(currentFile, segments[i])
            val st = posix.lstat(currentFile.toPath()) ?: throw FileNotFoundException("missing path")
            if (st.isSymbolicLink) throw FileNotFoundException("symlink rejected")
            val isLast = i == segments.lastIndex
            if (!isLast && !st.isDirectory) throw FileNotFoundException("not a directory")
            if (isLast) {
                if (!st.isDirectory && (!st.isRegularFile || st.nlink > 1)) {
                    throw FileNotFoundException("unsupported file")
                }
                val rootCanon = folderDir.canonicalFile
                val targetCanon = currentFile.canonicalFile
                if (!targetCanon.startsWith(rootCanon)) throw FileNotFoundException("outside root")
                return ResolvedEntry(id, rawDocId, folderConfig, currentFile, st, isRoot = false)
            }
        }
        throw FileNotFoundException("empty path")
    }

    private fun decodeDocumentIdLocked(
        raw: String,
        state: StoreState,
    ): DocumentId? {
        val parts = raw.split(':')
        if (parts.size != 5 || parts[0] != "d") return null
        val installGen = parts[1].toIntOrNull() ?: return null
        val folderGen = parts[2].toIntOrNull() ?: return null
        val folderName = parts[3]
        if (installGen != state.installGeneration) return null
        val cfg = state.folders[folderName] ?: return null
        if (!cfg.enabled || cfg.generation != folderGen) return null
        val relBytes = runCatching { Base64.getUrlDecoder().decode(parts[4]) }.getOrNull() ?: return null
        val relPath = String(relBytes, StandardCharsets.UTF_8)
        if (!isValidRelPath(relPath)) return null
        return DocumentId(installGen, folderGen, folderName, relPath)
    }

    private fun isValidRelPath(relPath: String): Boolean {
        if (relPath.isEmpty()) return true
        if ('\u0000' in relPath || '\\' in relPath) return false
        if (relPath.startsWith('/') || relPath.endsWith('/')) return false
        val parts = relPath.split('/')
        return parts.none { it.isEmpty() || it == "." || it == ".." || it.startsWith(STAGE_PREFIX) }
    }

    private fun uniqueName(
        dir: File,
        displayName: String,
        isDir: Boolean,
    ): String {
        if (posix.lstat(File(dir, displayName).toPath()) == null) return displayName
        val dot = if (isDir) -1 else displayName.lastIndexOf('.')
        val stem = if (dot > 0) displayName.substring(0, dot) else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        for (i in 1..999) {
            val candidate = "$stem ($i)$ext"
            if (posix.lstat(File(dir, candidate).toPath()) == null) return candidate
        }
        throw IOException("cannot allocate unique name")
    }

    private fun readState(): StoreState {
        val defaults = SUGGESTED_FOLDERS.associateWith { FolderConfig(it, enabled = false, writable = false, generation = 1) }
        val json = Versioned.readFile(configFile, VERSION) ?: return StoreState(1, defaults)
        val installGen = json.optInt("installGeneration", 1).coerceAtLeast(1)
        val foldersObj = json.optJSONObject("folders")
        val map =
            SUGGESTED_FOLDERS.associateWith { name ->
                val obj = foldersObj?.optJSONObject(name)
                if (obj == null) {
                    defaults.getValue(name)
                } else {
                    FolderConfig(
                        name = name,
                        enabled = obj.optBoolean("enabled", false),
                        writable = obj.optBoolean("writable", false),
                        generation = obj.optInt("generation", 1).coerceAtLeast(1),
                    )
                }
            }
        return StoreState(installGen, map)
    }

    private fun writeState(state: StoreState) {
        val foldersJson = JSONObject()
        for ((name, cfg) in state.folders) {
            foldersJson.put(
                name,
                JSONObject()
                    .put("enabled", cfg.enabled)
                    .put("writable", cfg.writable)
                    .put("generation", cfg.generation),
            )
        }
        val data =
            JSONObject()
                .put("installGeneration", state.installGeneration)
                .put("folders", foldersJson)
        Versioned.writeFile(configFile, VERSION, data)
    }

    class CancelledException : IOException("cancelled")

    companion object {
        const val FILE_NAME = "linux-documents.json"
        private const val VERSION = 1
        private const val STAGE_PREFIX = ".omalauncher-stage-"
        val SUGGESTED_FOLDERS = listOf("Downloads", "Documents", "Pictures", "Projects")

        fun encodeRootId(
            installGeneration: Int,
            folder: FolderConfig,
        ): String = "r:$installGeneration:${folder.generation}:${folder.name}"

        fun encodeDocumentId(
            installGeneration: Int,
            folder: FolderConfig,
            relPath: String,
        ): String {
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(relPath.toByteArray(StandardCharsets.UTF_8))
            return "d:$installGeneration:${folder.generation}:${folder.name}:$encoded"
        }

        private fun checkName(name: String) {
            if (name.isBlank() || '/' in name || '\\' in name || '\u0000' in name || name == "." || name == ".." || name.startsWith(STAGE_PREFIX)) {
                throw IOException("invalid name")
            }
        }
    }
}
