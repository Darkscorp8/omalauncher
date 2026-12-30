package dev.omalauncher.recovery

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.lang.PreparedSourceBytes
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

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

    private sealed interface Content {
        data class Valid(val bytes: ByteArray) : Content

        data object Invalid : Content

        data object Unavailable : Content
    }

    private data class Validated(
        val history: History,
        val readable: Set<String>,
        val positions: List<Int>,
    )

    @Synchronized
    fun record(
        name: String,
        bytes: ByteArray,
        compiler: String,
    ) {
        val original = history(name)
        val digest = sha256Hex(bytes)
        if (currentDigest(original, digest) && matches(name, digest, bytes)) return
        recordChanged(name, bytes, compiler, original, digest)
    }

    @Synchronized
    fun record(
        name: String,
        source: PreparedSourceBytes,
        compiler: String,
    ) {
        val original = history(name)
        val digest = source.digest
        if (currentDigest(original, digest) && validDigest(digest) &&
            matches(content(name, digest), source::contentEquals)
        ) return
        recordChanged(name, source.copyBytes(), compiler, original, digest)
    }

    private fun currentDigest(history: History, digest: String): Boolean =
        history.entries.indexOfFirst { it.digest == digest } == history.cursor &&
            history.entries.getOrNull(history.cursor)?.digest == digest

    private fun recordChanged(
        name: String,
        bytes: ByteArray,
        compiler: String,
        original: History,
        digest: String,
    ) {
        val checked = validate(name, original)
        val before = checked.history
        val at = before.entries.indexOfFirst { it.digest == digest }
        val after =
            if (at >= 0) {
                if (digest !in checked.readable) AtomicFiles.write(content(name, digest), bytes)
                before.copy(cursor = at)
            } else {
                val revision = Revision(digest, compiler, clock(), draft = false)
                keepContent(name, digest, bytes)
                insert(before, revision)
            }
        if (after != original) commit(name, original, after)
    }

    @Synchronized
    fun list(name: String): List<Revision> = revalidated(name, bestEffort = true).entries

    @Synchronized
    fun latestUsable(name: String): Revision? {
        val before = history(name)
        val invalid = HashSet<Int>()
        var latest: Revision? = null
        for (i in before.cursor downTo 0) {
            val revision = before.entries[i]
            if (revision.draft) continue
            when (inspect(name, revision)) {
                is Content.Valid -> {
                    latest = revision
                    break
                }
                Content.Invalid -> invalid += i
                Content.Unavailable -> Unit
            }
        }
        prune(name, before, withoutInvalid(before, invalid), bestEffort = true)
        return latest
    }

    @Synchronized
    fun read(
        name: String,
        revision: Revision,
    ): ByteArray? = (inspect(name, revision) as? Content.Valid)?.bytes

    @Synchronized
    fun step(
        name: String,
        file: File,
        delta: Int,
    ): Step {
        val h = history(name)
        val from = h.entries.getOrNull(h.cursor) ?: return Step.None
        val selected = h.cursor + delta
        val to = h.entries.getOrNull(selected) ?: return Step.None
        val current = runCatching { file.readBytes() }.getOrNull() ?: return Step.Changed
        if (sha256Hex(current) != from.digest) return Step.Changed
        val wanted = read(name, to) ?: return Step.Unavailable
        val checked = validate(name, h)
        val next = checked.history
        val cursor = checked.positions.indexOf(selected)
        if (from.digest !in checked.readable || to.digest !in checked.readable || checked.positions.getOrNull(next.cursor) != h.cursor || cursor < 0) {
            return Step.Unavailable
        }
        if (!matches(file, current)) return Step.Changed
        AtomicFiles.write(file, wanted)
        commit(name, h, next.copy(cursor = cursor))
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
        val original = history(key)
        val checked = validate(key, original)
        if (revision.digest !in checked.readable) return Restore.Unavailable
        val before = checked.history
        val kept = if (digest != revision.digest) insert(before, Revision(digest, compiler, clock(), draft = true)) else before
        val at = kept.entries.indexOfFirst { it.digest == revision.digest }
        if (at < 0) return Restore.Unavailable
        if (!matches(file, current)) return Restore.Changed
        if (digest != revision.digest) keepContent(key, digest, current)
        if (!matches(file, current)) return Restore.Changed
        AtomicFiles.write(file, wanted)
        commit(key, original, kept.copy(cursor = at))
        return Restore.Done(digest)
    }

    @Synchronized
    fun isRestored(key: String, file: File, revision: Revision): Boolean {
        val h = history(key)
        if (h.entries.getOrNull(h.cursor)?.digest != revision.digest) return false
        val wanted = read(key, revision) ?: return false
        return matches(file, wanted)
    }

    @Synchronized
    fun revalidate() {
        dir.listFiles().orEmpty().filter { it.isDirectory }.forEach { revalidated(it.name) }
    }

    private fun revalidated(name: String, bestEffort: Boolean = false): History {
        val before = history(name)
        val after = validate(name, before).history
        prune(name, before, after, bestEffort)
        return after
    }

    private fun prune(name: String, before: History, after: History, bestEffort: Boolean) {
        if (after == before) return
        try {
            commit(name, before, after)
        } catch (e: IOException) {
            if (!bestEffort) throw e
        } catch (e: SecurityException) {
            if (!bestEffort) throw e
        }
    }

    private fun validate(name: String, history: History): Validated {
        val invalid = HashSet<Int>()
        val readable = HashSet<String>()
        for ((i, revision) in history.entries.withIndex()) {
            when (inspect(name, revision)) {
                is Content.Valid -> readable += revision.digest
                Content.Invalid -> invalid += i
                Content.Unavailable -> Unit
            }
        }
        val positions = history.entries.indices.filter { it !in invalid }
        return Validated(withoutInvalid(history, invalid), readable, positions)
    }

    private fun withoutInvalid(history: History, invalid: Set<Int>): History {
        if (invalid.isEmpty()) return history
        val kept = history.entries.indices.filter { it !in invalid }
        return History(kept.map { history.entries[it] }, kept.count { it <= history.cursor } - 1)
    }

    private fun inspect(name: String, revision: Revision): Content {
        if (!validDigest(revision.digest)) return Content.Invalid
        val path = content(name, revision.digest).toPath()
        return try {
            if (!Files.readAttributes(path, BasicFileAttributes::class.java).isRegularFile) return Content.Invalid
            val bytes = Files.readAllBytes(path)
            if (sha256Hex(bytes) == revision.digest) Content.Valid(bytes) else Content.Invalid
        } catch (_: NoSuchFileException) {
            Content.Invalid
        } catch (_: IOException) {
            Content.Unavailable
        } catch (_: SecurityException) {
            Content.Unavailable
        }
    }

    private fun matches(name: String, digest: String, bytes: ByteArray): Boolean =
        validDigest(digest) && matches(content(name, digest), bytes)

    private fun matches(file: File, bytes: ByteArray): Boolean = matches(file) { it.contentEquals(bytes) }

    private inline fun matches(file: File, same: (ByteArray) -> Boolean): Boolean =
        try {
            same(Files.readAllBytes(file.toPath()))
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }

    private fun validDigest(digest: String) =
        digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' }

    private fun keepContent(name: String, digest: String, bytes: ByteArray) {
        val file = content(name, digest)
        if (!matches(file, bytes)) AtomicFiles.write(file, bytes)
    }

    private fun insert(history: History, revision: Revision): History {
        if (history.entries.any { it.digest == revision.digest }) return history
        val kept = (history.entries.take(history.cursor + 1) + revision).takeLast(KEEP)
        return History(kept, kept.lastIndex)
    }

    private fun commit(
        name: String,
        before: History,
        after: History,
    ) {
        save(name, after)
        before.entries.filter { r -> validDigest(r.digest) && after.entries.none { it.digest == r.digest } }.forEach { content(name, it.digest).delete() }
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
