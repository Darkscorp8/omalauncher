package dev.omalauncher.storage

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

class ConfigTransaction(
    private val dir: File,
    private val root: File,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val at: (Point) -> Unit = {},
) {
    enum class Point { COPIED, STAGED, APPLYING, PUBLISHED, APPLIED, REVERTING, RESTORED, UNJOURNALED }

    class Edit(
        val file: File,
        val base: String?,
        val next: ByteArray?,
    )

    sealed interface Outcome {
        class Committed(
            val files: Int,
        ) : Outcome

        class Refused(
            val reasons: List<String>,
        ) : Outcome

        class Reverted(
            val reasons: List<String>,
            val review: List<File>,
        ) : Outcome
    }

    class Recovery(
        val completed: Int,
        val reverted: Int,
        val review: List<File>,
        val problems: List<String>,
    )

    private enum class Phase { STAGED, APPLYING, REVERTING }

    private enum class State { BASE, NEXT, OTHER }

    private data class Item(
        val rel: String,
        val base: String?,
        val next: String?,
    )

    private data class Journal(
        val id: String,
        val phase: Phase,
        val items: List<Item>,
    )

    private val journalFile get() = File(dir, JOURNAL)
    private val unreadableFile get() = File(dir, UNREADABLE)
    private val reviewDir get() = File(dir, REVIEW)

    @Synchronized
    fun commit(
        edits: List<Edit>,
        check: (Map<File, ByteArray?>) -> List<String>,
    ): Outcome {
        if (edits.isEmpty()) return Outcome.Committed(0)
        if (journalFile.exists()) return Outcome.Refused(listOf("an earlier change is still being recovered"))
        val reasons = validate(edits).toMutableList()
        if (reasons.isEmpty()) reasons += check(edits.associate { it.file to it.next })
        if (reasons.isEmpty()) reasons += limits(edits)
        if (reasons.isNotEmpty()) return Outcome.Refused(reasons)

        val id = UUID.randomUUID().toString().replace("-", "")
        val work = File(dir, id)
        val journal =
            Journal(
                id,
                Phase.STAGED,
                edits.map { Item(relative(it.file)!!, it.base, it.next?.let(::sha256Hex)) },
            )
        try {
            stageCopies(journal, work, edits)
            at(Point.COPIED)
            writeJournal(journal)
            at(Point.STAGED)
            writeJournal(journal.copy(phase = Phase.APPLYING))
            at(Point.APPLYING)
        } catch (e: IOException) {
            discard(journal, work)
            return Outcome.Refused(listOf("can't stage the change: ${e.message}"))
        }
        return finish(journal.copy(phase = Phase.APPLYING), Phase.APPLYING)
    }

    @Synchronized
    fun recover(): Recovery {
        val problems = ArrayList<String>()
        val review = ArrayList<File>()
        var completed = 0
        var reverted = 0
        if (journalFile.exists()) {
            val journal = readJournal()
            if (journal == null) {
                unreadableFile.delete()
                journalFile.renameTo(unreadableFile)
                problems += "the change journal can't be read; kept as ${unreadableFile.path}; the files it names were left as they are"
            } else {
                try {
                    if (journal.phase == Phase.STAGED) {
                        discard(journal, File(dir, journal.id))
                    } else {
                        when (val outcome = finish(journal, journal.phase)) {
                            is Outcome.Committed -> completed += outcome.files
                            is Outcome.Reverted -> {
                                reverted += 1
                                review += outcome.review
                                problems += outcome.reasons
                            }
                            is Outcome.Refused -> problems += outcome.reasons
                        }
                    }
                } catch (e: IOException) {
                    problems += "can't finish the change ${journal.id}: ${e.message}; it is tried again at the next start"
                }
            }
        }
        if (!journalFile.exists() && !unreadableFile.exists()) {
            dir.listFiles().orEmpty().filter { it.isDirectory && it.name != REVIEW }.forEach { it.deleteRecursively() }
        }
        return Recovery(completed, reverted, review, problems)
    }

    private fun validate(edits: List<Edit>): List<String> {
        val reasons = ArrayList<String>()
        val seen = HashSet<String>()
        for (edit in edits) {
            val rel = relative(edit.file)
            when {
                rel == null -> reasons += "${edit.file.name} is outside the launcher's files"
                !seen.add(rel) -> reasons += "$rel is in the change twice"
                digest(edit.file) != edit.base -> reasons += "$rel changed since it was read"
            }
        }
        return reasons
    }

    private fun limits(edits: List<Edit>): List<String> {
        if (edits.size > MAX_FILES) return listOf("a change may touch $MAX_FILES files at most, not ${edits.size}")
        val bytes = edits.sumOf { (it.next?.size?.toLong() ?: 0L) + (if (it.base != null) it.file.length() else 0L) }
        if (bytes > MAX_BYTES) return listOf("a change may hold ${MAX_BYTES shr 20} MiB at most, not ${bytes shr 10} KiB")
        val needed = 2 * bytes + SPARE_BYTES
        val free = freeSpace(root)
        return if (free < needed) listOf("not enough free space: the change needs ${needed shr 10} KiB, ${free shr 10} KiB are free") else emptyList()
    }

    private fun stageCopies(
        journal: Journal,
        work: File,
        edits: List<Edit>,
    ) {
        work.mkdirs()
        for ((i, edit) in edits.withIndex()) {
            val base = journal.items[i].base
            if (base != null) stage(File(work, "$BASE_COPY$i"), edit.file.readBytes(), base)
            val next = journal.items[i].next
            if (next != null) stage(File(work, "$NEXT_COPY$i"), edit.next!!, next)
        }
    }

    private fun stage(
        file: File,
        bytes: ByteArray,
        digest: String,
    ) {
        AtomicFiles.write(file, bytes)
        if (sha256Hex(file.readBytes()) != digest) throw IOException("the copy of ${file.name} doesn't match")
    }

    private fun finish(
        journal: Journal,
        from: Phase,
    ): Outcome {
        val work = File(dir, journal.id)
        val failure = if (from == Phase.APPLYING) publish(journal, work) else null
        if (failure == null && from != Phase.REVERTING) {
            at(Point.APPLIED)
            discard(journal, work)
            return Outcome.Committed(journal.items.size)
        }
        if (from != Phase.REVERTING) writeJournal(journal.copy(phase = Phase.REVERTING))
        at(Point.REVERTING)
        val conflicts = journal.items.filter { state(it) == State.OTHER }.map { "${it.rel} was changed by someone else during the change; it was left as it is" }
        val review = revert(journal, work)
        discard(journal, work)
        return Outcome.Reverted((listOfNotNull(failure) + conflicts).distinct(), review)
    }

    private fun publish(
        journal: Journal,
        work: File,
    ): String? {
        for ((i, item) in journal.items.withIndex()) {
            when (state(item)) {
                State.NEXT -> continue
                State.OTHER -> return "${item.rel} was changed by someone else during the change; it was left as it is"
                State.BASE -> {
                    val target = File(root, item.rel)
                    try {
                        val next = item.next?.let { read(File(work, "$NEXT_COPY$i"), it) }
                        if (next == null) target.delete() else AtomicFiles.write(target, next)
                    } catch (e: IOException) {
                        return "${item.rel} can't be written: ${e.message}"
                    }
                    at(Point.PUBLISHED)
                }
            }
        }
        return null
    }

    private fun revert(
        journal: Journal,
        work: File,
    ): List<File> {
        val review = ArrayList<File>()
        reviewDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_REVIEW).forEach { it.delete() }
        for ((i, item) in journal.items.withIndex()) {
            val target = File(root, item.rel)
            when (state(item)) {
                State.BASE -> continue
                State.OTHER -> {
                    val next = item.next ?: continue
                    reviewDir.mkdirs()
                    val copy = File(reviewDir, "${journal.id}-$i-${target.name}")
                    AtomicFiles.write(copy, read(File(work, "$NEXT_COPY$i"), next))
                    review += copy
                }
                State.NEXT -> {
                    val base = item.base
                    if (base == null) target.delete() else AtomicFiles.write(target, read(File(work, "$BASE_COPY$i"), base))
                    at(Point.RESTORED)
                }
            }
        }
        return review
    }

    private fun discard(
        journal: Journal,
        work: File,
    ) {
        journalFile.delete()
        at(Point.UNJOURNALED)
        work.deleteRecursively()
    }

    private fun state(item: Item): State {
        val current = digest(File(root, item.rel))
        return when (current) {
            item.next -> State.NEXT
            item.base -> State.BASE
            else -> State.OTHER
        }
    }

    private fun read(
        file: File,
        digest: String,
    ): ByteArray {
        val bytes = file.readBytes()
        if (sha256Hex(bytes) != digest) throw IOException("the copy of ${file.name} doesn't match")
        return bytes
    }

    private fun digest(file: File): String? = file.takeIf { it.isFile }?.let { sha256Hex(it.readBytes()) }

    private fun relative(file: File): String? {
        val rel = runCatching { file.canonicalFile.relativeTo(root.canonicalFile).invariantSeparatorsPath }.getOrNull() ?: return null
        return rel.takeIf { safe(it) }
    }

    private fun safe(rel: String) = rel.isNotEmpty() && !rel.startsWith("..") && !rel.contains("/../") && !File(rel).isAbsolute

    private fun writeJournal(journal: Journal) {
        val items =
            JSONArray(
                journal.items.map { item ->
                    JSONObject().put(FILE, item.rel).putOpt(BASE, item.base).putOpt(NEXT, item.next)
                },
            )
        val data = JSONObject().put(ID, journal.id).put(PHASE, journal.phase.name).put(ITEMS, items)
        Versioned.writeFile(journalFile, VERSION, data)
    }

    private fun readJournal(): Journal? {
        val data = Versioned.readFile(journalFile, VERSION) ?: return null
        return runCatching {
            val id = data.getString(ID)
            if (!ID_PATTERN.matches(id)) return null
            val items = data.getJSONArray(ITEMS)
            val parsed =
                (0 until items.length()).map { i ->
                    val item = items.getJSONObject(i)
                    val rel = item.getString(FILE)
                    if (!safe(rel)) return null
                    Item(rel, item.optString(BASE).takeIf { item.has(BASE) }, item.optString(NEXT).takeIf { item.has(NEXT) })
                }
            Journal(id, Phase.valueOf(data.getString(PHASE)), parsed)
        }.getOrNull()
    }

    private companion object {
        const val VERSION = 1
        const val JOURNAL = "journal.json"
        const val UNREADABLE = "journal.unreadable.json"
        const val REVIEW = "review"
        const val BASE_COPY = "base-"
        const val NEXT_COPY = "next-"
        const val ID = "id"
        const val PHASE = "phase"
        const val ITEMS = "items"
        const val FILE = "file"
        const val BASE = "base"
        const val NEXT = "next"
        const val MAX_FILES = 64
        const val MAX_REVIEW = 32
        const val MAX_BYTES = 8L * 1024 * 1024
        const val SPARE_BYTES = 1024L * 1024
        val ID_PATTERN = Regex("[0-9a-f]{32}")
    }
}
