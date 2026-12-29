package dev.omalauncher.linux

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicLong

internal data class ManifestStamp(
    val device: Long,
    val inode: Long,
    val size: Long,
    val changedSeconds: Long,
    val changedNanos: Long,
    val modifiedSeconds: Long,
    val modifiedNanos: Long,
)

internal fun unixManifestStamp(file: File): ManifestStamp? =
    runCatching {
        val values = Files.readAttributes(file.toPath(), "unix:dev,ino,size,ctime,lastModifiedTime,isRegularFile")
        if (values["isRegularFile"] != true) return null
        val changed = (values.getValue("ctime") as FileTime).toInstant()
        val modified = (values.getValue("lastModifiedTime") as FileTime).toInstant()
        ManifestStamp(
            (values.getValue("dev") as Number).toLong(),
            (values.getValue("ino") as Number).toLong(),
            (values.getValue("size") as Number).toLong(),
            changed.epochSecond,
            changed.nano.toLong(),
            modified.epochSecond,
            modified.nano.toLong(),
        )
    }.getOrNull()

internal class PackageOwnerCache(
    private val localDb: File,
    private val stamp: (File) -> ManifestStamp? = ::unixManifestStamp,
    private val read: (File, Set<String>) -> Set<String>? = ::readManifest,
) {
    private data class Entry(
        val stamp: ManifestStamp?,
        val paths: Set<String>,
    )

    private val generation = AtomicLong()
    private var accepted = -1L
    private var asked = emptySet<String>()
    private var entries = emptyMap<String, Entry>()
    private var result = emptyMap<String, String>()

    fun invalidate() {
        generation.incrementAndGet()
    }

    @Synchronized
    fun clear() {
        invalidate()
        asked = emptySet()
        entries = emptyMap()
        result = emptyMap()
    }

    @Synchronized
    fun owners(paths: Set<String>): Map<String, String> {
        val revision = generation.get()
        if (paths.isEmpty()) {
            asked = emptySet()
            entries = emptyMap()
            result = emptyMap()
            accepted = revision
            return result
        }
        val sameRevision = accepted == revision
        val samePaths = paths == asked
        val packages = localDb.list().orEmpty()
        val stamps = arrayOfNulls<ManifestStamp>(packages.size)
        var unchanged = sameRevision && samePaths && packages.size == entries.size
        val order = entries.keys.iterator()
        for (i in packages.indices) {
            val dir = packages[i]
            val before = stamp(File(localDb, "$dir/files"))
            stamps[i] = before
            if (unchanged && (before == null || entries[dir]?.stamp != before || !order.hasNext() || order.next() != dir)) unchanged = false
        }
        if (unchanged) return result
        val additional = if (!sameRevision) paths else if (samePaths) emptySet() else paths - asked
        val next = LinkedHashMap<String, Entry>(packages.size)
        for (i in packages.indices) {
            val dir = packages[i]
            val file = File(localDb, "$dir/files")
            val before = stamps[i]
            val old = entries[dir]?.takeIf { sameRevision && before != null && it.stamp == before }
            val entry =
                if (old != null && samePaths) {
                    old
                } else if (old != null && additional.isEmpty()) {
                    Entry(before, old.paths.filterTo(HashSet()) { it in paths })
                } else {
                    scan(file, paths, before, old, additional)
                }
            next[dir] = entry
        }
        val found = HashMap<String, String>()
        for ((dir, entry) in next) {
            val name = packageName(dir)
            for (path in entry.paths) found[path] = name
        }
        result = found
        entries = next
        if (!samePaths) asked = paths.toSet()
        accepted = revision
        return result
    }

    fun verifiedOwners(paths: Set<String>): Map<String, String>? {
        val listed = runCatching { localDb.list() }.getOrNull() ?: return null
        val verified = LinkedHashMap<File, ManifestStamp>()
        val found = HashMap<String, String>()
        for (dir in listed) {
            val packageDir = File(localDb, dir)
            val attrs = runCatching { Files.readAttributes(packageDir.toPath(), BasicFileAttributes::class.java) }.getOrNull() ?: return null
            if (!attrs.isDirectory) continue
            val file = File(packageDir, "files")
            val before = stamp(file) ?: return null
            val matched = read(file, paths) ?: return null
            if (stamp(file) != before) return null
            verified[file] = before
            val name = packageName(dir)
            for (path in matched) {
                val prior = found.put(path, name)
                if (prior != null && prior != name) return null
            }
        }
        if (verified.isEmpty() || runCatching { localDb.list() }.getOrNull()?.toSet() != listed.toSet() || verified.any { (file, before) -> stamp(file) != before }) return null
        return found
    }

    private fun scan(
        file: File,
        paths: Set<String>,
        before: ManifestStamp?,
        old: Entry?,
        additional: Set<String>,
    ): Entry {
        val matched = read(file, if (old == null) paths else additional)
        if (before == null) return Entry(null, matched.orEmpty())
        val after = stamp(file)
        if (before == after && matched != null) {
            val kept = if (old == null) matched else old.paths.filterTo(HashSet()) { it in paths }.apply { addAll(matched) }
            return Entry(before, kept)
        }
        val retry = read(file, paths)
        val finalStamp = stamp(file)
        return when {
            retry == null -> Entry(null, emptySet())
            after == null -> Entry(null, retry)
            after == finalStamp -> Entry(after, retry)
            else -> Entry(null, emptySet())
        }
    }
}

private fun readManifest(file: File, paths: Set<String>): Set<String>? {
    if (!file.isFile) return null
    val found = HashSet<String>()
    try {
        file.forEachLine { if (it in paths) found.add(it) }
    } catch (_: IOException) {
        return null
    } catch (_: SecurityException) {
        return null
    }
    return found
}
