package dev.omalauncher.recovery

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SourceRevisions(
    val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Revision(
        val digest: String,
        val compiler: String,
        val at: Long,
        val draft: Boolean,
    )

    sealed interface Restore {
        data class Done(
            val replaced: String,
        ) : Restore

        data object Changed : Restore

        data object Unavailable : Restore
    }

    sealed interface Step {
        data class Moved(
            val revision: Revision,
        ) : Step

        data object None : Step

        data object Changed : Step

        data object Unavailable : Step
    }

    private data class History(
        val entries: List<Revision>,
        val cursor: Int,
    )

    @Synchronized
    fun record(
        name: String,
        bytes: ByteArray,
        compiler: String,
    ) {
        val before = history(name)
        val digest = sha256Hex(bytes)
        val at = before.entries.indexOfFirst { it.digest == digest }
        val after = if (at >= 0) before.copy(cursor = at) else insert(name, before, bytes, Revision(digest, compiler, clock(), draft = false))
        if (after != before) commit(name, before, after)
    }

    @Synchronized
    fun list(name: String): List<Revision> = history(name).entries

    @Synchronized
    fun latestUsable(name: String): Revision? {
        val h = history(name)
        return h.entries.take(h.cursor + 1).lastOrNull { !it.draft }
    }

    @Synchronized
    fun read(
        name: String,
        revision: Revision,
    ): ByteArray? = content(name, revision.digest).takeIf { it.isFile }?.readBytes()?.takeIf { sha256Hex(it) == revision.digest }

    @Synchronized
    fun step(
        name: String,
        file: File,
        delta: Int,
    ): Step {
        val h = history(name)
        val from = h.entries.getOrNull(h.cursor) ?: return Step.None
        val to = h.entries.getOrNull(h.cursor + delta) ?: return Step.None
        val current = runCatching { file.readBytes() }.getOrNull() ?: return Step.Changed
        if (sha256Hex(current) != from.digest) return Step.Changed
        val wanted = read(name, to) ?: return Step.Unavailable
        AtomicFiles.write(file, wanted)
        commit(name, h, h.copy(cursor = h.cursor + delta))
        return Step.Moved(to)
    }

    @Synchronized
    fun restore(
        key: String,
        file: File,
        revision: Revision,
        seen: String,
        compiler: String,
    ): Restore {
        val current = runCatching { file.readBytes() }.getOrNull() ?: return Restore.Unavailable
        val digest = sha256Hex(current)
        if (digest != seen) return Restore.Changed
        val wanted = read(key, revision) ?: return Restore.Unavailable
        val before = history(key)
        val kept = if (digest != revision.digest) insert(key, before, current, Revision(digest, compiler, clock(), draft = true)) else before
        val at = kept.entries.indexOfFirst { it.digest == revision.digest }
        if (at < 0) return Restore.Unavailable
        AtomicFiles.write(file, wanted)
        commit(key, before, kept.copy(cursor = at))
        return Restore.Done(digest)
    }

    @Synchronized
    fun revalidate() {
        dir.listFiles().orEmpty().filter { it.isDirectory }.forEach { revalidate(it.name) }
    }

    private fun revalidate(name: String) {
        val before = history(name)
        val valid = before.entries.indices.filter { read(name, before.entries[it]) != null }
        if (valid.size == before.entries.size) return
        val cursor = valid.count { it <= before.cursor } - 1
        commit(name, before, History(valid.map { before.entries[it] }, cursor))
    }

    private fun insert(
        name: String,
        history: History,
        bytes: ByteArray,
        revision: Revision,
    ): History {
        if (history.entries.any { it.digest == revision.digest }) return history
        val file = content(name, revision.digest)
        if (!file.isFile || sha256Hex(file.readBytes()) != revision.digest) AtomicFiles.write(file, bytes)
        val kept = (history.entries.take(history.cursor + 1) + revision).takeLast(KEEP)
        return History(kept, kept.lastIndex)
    }

    private fun commit(
        name: String,
        before: History,
        after: History,
    ) {
        save(name, after)
        before.entries.filter { r -> after.entries.none { it.digest == r.digest } }.forEach { content(name, it.digest).delete() }
    }

    private fun history(name: String): History {
        val index = index(name)
        if (!index.isFile) return History(emptyList(), -1)
        val data = Versioned.read(runCatching { index.readText() }.getOrNull(), VERSION, ::migrate) as? JSONObject ?: return History(emptyList(), -1)
        val entries =
            data.optJSONArray(ENTRIES)?.mapObjects { o ->
                Revision(o.getString("digest"), o.optString("compiler"), o.getLong("at"), o.getBoolean("draft"))
            }.orEmpty()
        return History(entries, data.optInt(CURSOR, -1).coerceIn(-1, entries.lastIndex))
    }

    private fun save(
        name: String,
        history: History,
    ) {
        val array =
            JSONArray(
                history.entries.map { r ->
                    JSONObject().put("digest", r.digest).put("compiler", r.compiler).put("at", r.at).put("draft", r.draft)
                },
            )
        Versioned.writeFile(index(name), VERSION, JSONObject().put(CURSOR, history.cursor).put(ENTRIES, array))
    }

    private fun index(name: String) = File(File(dir, name), INDEX)

    private fun content(
        name: String,
        digest: String,
    ) = File(File(dir, name), "$digest.owl")

    companion object {
        const val VERSION = 2
        const val KEEP = 10
        private const val INDEX = "index.json"
        private const val CURSOR = "cursor"
        private const val ENTRIES = "entries"

            private fun migrate(
            from: Int,
            data: Any,
        ): Any {
            if (from == 0) return data
            val array = data as JSONArray
            return JSONObject().put(CURSOR, array.length() - 1).put(ENTRIES, array)
        }
    }
}
