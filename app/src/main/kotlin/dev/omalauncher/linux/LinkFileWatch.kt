package dev.omalauncher.linux

import android.os.FileObserver
import dev.omalauncher.storage.DirectoryWatcher
import java.io.Closeable
import java.io.File

internal class LinkFileWatch(
    private val root: File,
    private val watcher: DirectoryWatcher,
    private val changed: () -> Unit,
) : Closeable {
    private data class Rule(val names: Set<String> = emptySet(), val prefix: String? = null) {
        fun accepts(name: String) = name in names || prefix?.let { name.startsWith(it) } == true
    }

    @Volatile
    private var rules: Map<File, Rule> = emptyMap()
    private val watches = mutableMapOf<File, DirectoryWatcher.Watch>()
    private var sources: Set<File> = emptySet()
    private var healthy = false

    fun refreshSources(identity: File, syncDir: File, reconcile: Boolean) =
        refresh(sources + identity, syncDir, reconcile)

    fun refreshEntries(files: Collection<File>, syncDir: File): Boolean =
        if (files.toSet() == sources) healthy else refresh(files, syncDir)

    fun refresh(files: Collection<File>, syncDir: File, reconcile: Boolean = false): Boolean {
        sources = files.toSet()
        val planned = mutableMapOf<File, Rule>()
        val anchor = root.absoluteFile.toPath().normalize().toFile()
        val canonicalAnchor = runCatching { anchor.canonicalFile }.getOrNull()
        var ordinaryPaths = canonicalAnchor != null
        fun addName(dir: File, name: String) {
            planned[dir] = planned.getOrDefault(dir, Rule()).let { it.copy(names = it.names + name) }
        }
        fun parents(file: File) {
            var child = file.absoluteFile.toPath().normalize().toFile()
            if (!child.toPath().startsWith(anchor.toPath())) {
                ordinaryPaths = false
                return
            }


            if (canonicalAnchor != null) {
                val expected = File(canonicalAnchor, anchor.toPath().relativize(child.toPath()).toString())
                if (runCatching { child.canonicalFile }.getOrNull() != expected) ordinaryPaths = false
            }
            while (child != anchor) {
                val parent = child.parentFile ?: break
                addName(parent, child.name)
                child = parent
            }
        }
        for (file in files) parents(file)
        parents(syncDir)
        val sync = syncDir.absoluteFile.toPath().normalize().toFile()
        planned[sync] = planned.getOrDefault(sync, Rule()).copy(prefix = "synced-")
        rules = planned.toMap()

        for ((dir, watch) in watches.toMap()) {
            if (dir !in planned || !watch.covers(dir)) {
                watch.close()
                watches.remove(dir)
            }
        }
        var healthy = ordinaryPaths
        for (dir in planned.keys.sortedBy { it.path.length }) {

            if (!dir.isDirectory) continue
            if (canonicalAnchor == null || runCatching { dir.canonicalFile.toPath().startsWith(canonicalAnchor.toPath()) }.getOrDefault(false).not()) {
                healthy = false
                continue
            }
            try {
                if (dir !in watches) {
                    watches[dir] = watcher.watch(dir, MASK) { event, name ->
                        if (event and SELF != 0 || name != null && rules[dir]?.accepts(name) == true) changed()
                    }
                } else if (reconcile) {
                    watches[dir]?.renewIfExclusive()
                }
                if (watches[dir]?.covers(dir) != true) healthy = false
            } catch (_: Exception) {
                healthy = false
            }
        }
        this.healthy = healthy && anchor in watches
        return this.healthy
    }

    override fun close() {
        rules = emptyMap()
        watches.values.forEach { it.close() }
        watches.clear()
    }

    companion object {
        private const val SELF = FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        private const val MASK = SELF or FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or FileObserver.ATTRIB or FileObserver.MODIFY
    }
}
