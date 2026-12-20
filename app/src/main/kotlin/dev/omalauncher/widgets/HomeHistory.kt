package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class HomeHistory(
    private val dir: File,
    private val widgets: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Entry(
        val digest: String,
        val at: Long,
        val bytes: Int,
        val sources: Map<String, String>,
    )

    sealed interface Step {
        data class To(
            val index: Int,
            val text: String,
        ) : Step

        data object None : Step

        data object Changed : Step

        data object Unavailable : Step
    }

    private var entries: List<Entry> = emptyList()
    private var cursor = -1

    init {
        load()
        revalidate()
    }

    @get:Synchronized
    val list: List<Entry> get() = entries

    @get:Synchronized
    val current: Int get() = cursor

    @Synchronized
    fun record(text: String): Boolean {
        val digest = digest(text)
        if (entries.getOrNull(cursor)?.digest == digest) return false
        val bytes = text.toByteArray()
        val content = content(digest)
        if (!content.isFile || digest(content.readText()) != digest) AtomicFiles.write(content, bytes)
        val kept = entries.take(cursor + 1) + Entry(digest, clock(), bytes.size, sourcesOf(text))
        var capped = kept
        while (capped.size > 1 && (capped.size > MAX_ENTRIES || capped.sumOf { it.bytes } > MAX_BYTES)) capped = capped.drop(1)
        entries = capped
        cursor = capped.lastIndex
        save()
        prune()
        return true
    }

    @Synchronized
    fun step(
        delta: Int,
        onDisk: String?,
    ): Step {
        val target = cursor + delta
        if (target !in entries.indices || cursor !in entries.indices) return Step.None
        if (onDisk == null || digest(onDisk) != entries[cursor].digest) return Step.Changed
        val text = read(entries[target].digest) ?: return Step.Unavailable
        return Step.To(target, text)
    }

    @Synchronized
    fun canStep(delta: Int): Boolean = cursor in entries.indices && cursor + delta in entries.indices

    @Synchronized
    fun seek(index: Int) {
        if (index !in entries.indices) return
        cursor = index
        save()
    }

    private fun revalidate() {
        val valid = entries.indices.filter { read(entries[it].digest) != null }
        if (valid.size != entries.size) {
            val before = entries.indices.count { it <= cursor && it in valid }
            entries = valid.map { entries[it] }
            cursor = before - 1
            save()
        }
        prune()
    }

    private fun prune() {
        val keep = entries.mapTo(HashSet()) { it.digest }
        dir.listFiles { f -> f.name.endsWith(CONTENT_SUFFIX) }.orEmpty().filter { it.nameWithoutExtension !in keep }.forEach { it.delete() }
    }

    private fun read(digest: String): String? =
        runCatching { content(digest).takeIf { it.isFile }?.readText() }.getOrNull()?.takeIf { digest(it) == digest }

    private fun sourcesOf(text: String): Map<String, String> {
        val decoded = HomeFile.decode(Toml.parse(text), CLASSIC_COLUMNS)
        val names = decoded.screens.values.flatMapTo(HashSet()) { layout -> layout.pages.flatMap(::namesOf) }
        return names.associateWith { name -> File(widgets, name).takeIf { it.isFile }?.let { sha256Hex(it.readBytes()) }.orEmpty() }
    }

    private fun namesOf(page: PageEntry): List<String> =
        when (page) {
            is FacePage -> listOf(page.file)
            is TilePage -> page.tiles.filterIsInstance<WidgetTile>().map { it.file }
        }

    private fun load() {
        val text = runCatching { index().takeIf { it.isFile }?.readText() }.getOrNull()
        val data = Versioned.read(text, VERSION) as? JSONObject ?: return
        val array = data.optJSONArray(ENTRIES) ?: return
        entries =
            array.mapObjects { o ->
                val sources = o.optJSONObject("sources")
                Entry(
                    digest = o.getString("digest"),
                    at = o.getLong("at"),
                    bytes = o.getInt("bytes"),
                    sources = sources?.keys()?.asSequence()?.associateWith { sources.getString(it) }.orEmpty(),
                )
            }
        cursor = data.optInt(CURSOR, -1).coerceIn(-1, entries.lastIndex)
    }

    private fun save() {
        val array =
            JSONArray(
                entries.map { e ->
                    JSONObject()
                        .put("digest", e.digest)
                        .put("at", e.at)
                        .put("bytes", e.bytes)
                        .put("sources", JSONObject(e.sources))
                },
            )
        Versioned.writeFile(index(), VERSION, JSONObject().put(CURSOR, cursor).put(ENTRIES, array))
    }

    private fun index() = File(dir, INDEX)

    private fun content(digest: String) = File(dir, digest + CONTENT_SUFFIX)

    private fun digest(text: String) = sha256Hex(text.trimEnd().toByteArray())

    companion object {
        const val VERSION = 1
        const val MAX_ENTRIES = 50
        const val MAX_BYTES = 1 shl 20
        private const val INDEX = "index.json"
        private const val CONTENT_SUFFIX = ".toml"
        private const val CURSOR = "cursor"
        private const val ENTRIES = "entries"
    }
}
