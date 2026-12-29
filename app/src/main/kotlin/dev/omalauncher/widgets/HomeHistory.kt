package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException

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
    private var pendingValidation = true
    private var unreadableIndex: Exception? = null

    init {
        if (load()) prune()
    }

    @get:Synchronized
    val list: List<Entry> get() = entries

    @get:Synchronized
    val current: Int get() = cursor

    @Synchronized
    fun record(text: String): Boolean {
        if (unreadableIndex != null) {
            load()
            unreadableIndex?.let { throw it }
        }
        val digest = digest(text)
        val currentDigest = entries.getOrNull(cursor)?.digest
        if (currentDigest == digest) {
            when (val current = read(digest)) {
                is Revision.Valid -> return false
                is Revision.Unreadable -> throw current.cause
                Revision.Damaged -> {}
            }
        }
        if (pendingValidation || currentDigest == digest) {
            revalidate()
            pendingValidation = false
        }
        val existing = read(digest)
        if (existing is Revision.Unreadable) throw existing.cause
        val bytes = text.toByteArray()
        if (existing !is Revision.Valid) AtomicFiles.write(content(digest), bytes)
        val kept = entries.take(cursor + 1) + Entry(digest, clock(), bytes.size, sourcesOf(text))
        var capped = kept
        while (capped.size > 1 && (capped.size > MAX_ENTRIES || capped.sumOf { it.bytes } > MAX_BYTES)) capped = capped.drop(1)
        publish(capped, capped.lastIndex)
        prune()
        return true
    }

    @Synchronized
    fun step(
        delta: Int,
        onDisk: String?,
    ): Step {
        if (unreadableIndex != null) return Step.Unavailable
        val target = cursor + delta
        if (target !in entries.indices || cursor !in entries.indices) return Step.None
        if (onDisk == null || digest(onDisk) != entries[cursor].digest) return Step.Changed
        val wanted = entries[target].digest
        return when (val revision = read(wanted)) {
            is Revision.Valid -> Step.To(target, revision.text)
            Revision.Damaged -> {
                try {
                    retain(entries.indices.filter { entries[it].digest != wanted })
                } catch (_: IOException) {
                } catch (_: SecurityException) {
                }
                Step.Unavailable
            }
            is Revision.Unreadable -> Step.Unavailable
        }
    }

    @Synchronized
    fun canStep(delta: Int): Boolean = cursor in entries.indices && cursor + delta in entries.indices

    @Synchronized
    fun seek(index: Int) {
        if (index !in entries.indices) return
        publish(entries, index)
    }

    private fun revalidate() {
        val damaged = entries.map { it.digest }.distinct().filterTo(HashSet()) { read(it) == Revision.Damaged }
        retain(entries.indices.filter { entries[it].digest !in damaged })
    }

    private fun retain(valid: List<Int>) {
        if (valid.size == entries.size) return
        val before = valid.count { it <= cursor }
        publish(valid.map { entries[it] }, before - 1)
        prune()
    }

    private fun publish(next: List<Entry>, nextCursor: Int) {
        save(next, nextCursor)
        entries = next
        cursor = nextCursor
    }

    private fun prune() {
        val keep = entries.mapTo(HashSet()) { it.digest }
        dir.listFiles { f -> f.name.endsWith(CONTENT_SUFFIX) }.orEmpty().filter { it.nameWithoutExtension !in keep }.forEach { it.delete() }
    }

    private sealed interface Revision {
        data class Valid(val text: String) : Revision

        data object Damaged : Revision

        data class Unreadable(val cause: Exception) : Revision
    }

    private fun read(digest: String): Revision =
        try {
            val text = Files.readAllBytes(content(digest).toPath()).toString(Charsets.UTF_8)
            if (digest(text) == digest) Revision.Valid(text) else Revision.Damaged
        } catch (_: NoSuchFileException) {
            Revision.Damaged
        } catch (e: IOException) {
            Revision.Unreadable(e)
        } catch (e: SecurityException) {
            Revision.Unreadable(e)
        }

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

    private fun load(): Boolean {
        unreadableIndex = null
        val text =
            try {
                Files.readAllBytes(index().toPath()).toString(Charsets.UTF_8)
            } catch (_: NoSuchFileException) {
                return false
            } catch (e: IOException) {
                unreadableIndex = e
                return false
            } catch (e: SecurityException) {
                unreadableIndex = e
                return false
            }
        val data = Versioned.read(text, VERSION) as? JSONObject ?: return false
        val array = data.optJSONArray(ENTRIES) ?: return false
        val valid =
            (0 until array.length()).mapNotNull { i ->
                runCatching {
                    val o = array.getJSONObject(i)
                    val digest = o.getString("digest")
                    require(digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' })
                    val sources = o.optJSONObject("sources")
                    i to Entry(
                        digest = digest,
                        at = o.getLong("at"),
                        bytes = o.getInt("bytes"),
                        sources = sources?.keys()?.asSequence()?.associateWith { sources.getString(it) }.orEmpty(),
                    )
                }.getOrNull()
            }
        val rawCursor = data.optInt(CURSOR, -1).coerceIn(-1, array.length() - 1)
        entries = valid.map { it.second }
        cursor = valid.count { it.first <= rawCursor } - 1
        return valid.size == array.length()
    }

    private fun save(next: List<Entry>, nextCursor: Int) {
        val array =
            JSONArray(
                next.map { e ->
                    JSONObject()
                        .put("digest", e.digest)
                        .put("at", e.at)
                        .put("bytes", e.bytes)
                        .put("sources", JSONObject(e.sources))
                },
            )
        Versioned.writeFile(index(), VERSION, JSONObject().put(CURSOR, nextCursor).put(ENTRIES, array))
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
