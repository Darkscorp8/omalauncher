package dev.omalauncher.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.PhoneFolders
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.coroutineContext

class FileSearchIndex(
    private val cacheFile: File,
    private val folders: PhoneFolders,
) {
    private val refreshing = FileIndexRefreshGate<FileCatalogSnapshot>()

    var revision by mutableIntStateOf(0)
        private set

    @Volatile
    private var index: FileCatalogSnapshot? = null

    @Volatile
    private var lastBuildMs = 0L

    suspend fun search(
        query: String,
        limit: Int = MAX_RESULTS,
    ): List<IndexedFile> = matches(query, limit).map { it.first }

    internal suspend fun matches(query: String, limit: Int): List<Pair<IndexedFile, Int>> {
        val current = ensureLoaded()
        val generation = folders.changes
        val trees = if (current.generation == generation) null else
            withContext(Dispatchers.IO) { folders.folders().mapTo(HashSet()) { it.tree.toString() } }
        val ctx = coroutineContext
        val hits = current.catalog.bestMatches(query, limit, fileOrder) {
            ctx.ensureActive()
            trees == null || it.tree in trees
        }
        return if (generation == folders.changes) hits else emptyList()
    }

    suspend fun refreshIfStale(maxAgeMs: Long = REFRESH_MS) {
        val current = ensureLoaded()
        if (fresh(current, maxAgeMs)) return
        refreshing.refresh(current, { index }, { fresh(it, maxAgeMs) }, ::rebuildLocked)
    }

    private fun fresh(current: FileCatalogSnapshot, maxAgeMs: Long): Boolean {
        val now = System.currentTimeMillis()
        return current.generation == folders.changes && now - lastBuildMs in 0 until maxAgeMs
    }

    suspend fun rebuild() = refreshing.force(::rebuildLocked)

    private suspend fun rebuildLocked(): FileCatalogSnapshot? {
        val changes = folders.changes
        val collected = ArrayList<IndexedFile>()
        withContext(Dispatchers.IO) {
            val roots = runCatching { folders.folders() }.getOrDefault(emptyList())
            val queue = ArrayDeque<Pair<PhoneFolders.Doc, Int>>()
            for (root in roots) queue.addLast(root.root to 0)
            while (queue.isNotEmpty() && collected.size < MAX_FILES) {
                coroutineContext.ensureActive()
                val (dir, depth) = queue.removeFirst()
                if (depth >= MAX_DEPTH) continue
                val children = runCatching { folders.list(dir) }.getOrDefault(emptyList())
                for (child in children) {
                    if (collected.size >= MAX_FILES) break
                    collected += IndexedFile(
                        tree = child.tree.toString(),
                        docId = child.id,
                        name = child.name,
                        path = child.path,
                        isDir = child.isDir,
                    )
                    if (child.isDir && depth + 1 < MAX_DEPTH) {
                        queue += child to (depth + 1)
                    }
                }
            }
        }
        if (changes != folders.changes) return null
        val built = withContext(Dispatchers.Default) { buildIndex(changes, collected, index) }
        if (changes != folders.changes) return null
        index = built
        revision++
        lastBuildMs = System.currentTimeMillis()
        save(collected)
        return built
    }

    private suspend fun buildIndex(generation: Int, files: List<IndexedFile>, previous: FileCatalogSnapshot? = null): FileCatalogSnapshot {
        val ctx = coroutineContext
        return FileCatalogSnapshot.build(generation, files, previous) { ctx.ensureActive() }
    }

    private suspend fun ensureLoaded(): FileCatalogSnapshot =
        index ?: refreshing.locked {
            index ?: withContext(Dispatchers.IO) { buildIndex(-1, load()) }.also { index = it }
        }

    private fun load(): List<IndexedFile> {
        if (!cacheFile.isFile) return emptyList()
        return try {
            val text = cacheFile.readText()
            val decoded = Versioned.read(text, VERSION) as? JSONObject ?: return emptyList()
            val arr = decoded.optJSONArray("entries") ?: return emptyList()
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tree = o.optString("tree")
                    val docId = o.optString("id")
                    val name = o.optString("name")
                    val path = o.optString("path")
                    if (tree.isEmpty() || docId.isEmpty() || name.isEmpty()) continue
                    add(IndexedFile(tree, docId, name, path, o.optBoolean("dir")))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun save(list: List<IndexedFile>) {
        withContext(Dispatchers.IO) {
            val arr = JSONArray()
            for (e in list) {
                arr.put(
                    JSONObject()
                        .put("tree", e.tree)
                        .put("id", e.docId)
                        .put("name", e.name)
                        .put("path", e.path)
                        .put("dir", e.isDir),
                )
            }
            val payload = Versioned.write(VERSION, JSONObject().put("entries", arr))
            runCatching { AtomicFiles.write(cacheFile, payload.toByteArray()) }
        }
    }

    companion object {
        private val fileOrder = compareBy<IndexedFile> { it.name.length }.thenBy { it.name.lowercase() }
        const val FILE_NAME = "search-files-index.json"
        const val VERSION = 1
        const val MAX_FILES = 5000
        const val MAX_DEPTH = 6
        const val MAX_RESULTS = 12
        const val REFRESH_MS = 5 * 60_000L
    }
}
