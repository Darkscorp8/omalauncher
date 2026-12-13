package dev.omalauncher.storage

import dev.omalauncher.storage.Entry.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID

enum class Conflict { RENAME, SKIP, FAIL, REPLACE }

enum class Why { CANT_CARRY, CHANGED }

data class Kept(
    val name: String,
    val why: Why,
    val path: String,
)

data class Report(
    val copied: Int,
    val skipped: List<String>,
    val kept: List<Kept>,
    val written: List<String>,
)

data class Pick(
    val path: String,
    val name: String? = null,
)

enum class ConflictCause { EXISTS, CHANGED, MISSING }

class TransferConflict(
    val name: String,
    val reason: ConflictCause,
) : IOException(name)

class TransferUnsupported(message: String) : IOException(message)

data class Progress(
    val done: Int,
    val total: Int,
    val bytesDone: Long,
    val bytesTotal: Long,
    val current: String?,
    val report: Report? = null,
)

enum class Action { MKDIR, COPY, LINK, MOVE, RMDIR }

data class Item(
    val action: Action,
    val source: Entry,
    val target: String,
    val replace: Boolean = false,
    val expect: Long? = null,
)

data class Root(
    val source: String,
    val target: String,
)

class Plan internal constructor(
    val source: Side,
    val dest: Side,
    val move: Boolean,
    val items: List<Item>,
    val skipped: List<String>,
    val kept: List<Kept>,
    val roots: List<Root>,
    val bytes: Long,
)

class Transfer(
    private val journal: TransferJournal,
) {
    fun plan(
        source: Side,
        picks: List<Pick>,
        dest: Side,
        destDir: String,
        move: Boolean,
        conflict: Conflict,
        was: Long? = null,
    ): Plan {
        require(was == null || conflict == Conflict.REPLACE) { "a conditional write replaces a file" }
        return Planner(source, dest, move, conflict, was).plan(picks, destDir)
    }

    fun run(
        source: Side,
        picks: List<Pick>,
        dest: Side,
        destDir: String,
        move: Boolean,
        conflict: Conflict,
        was: Long? = null,
    ): Flow<Progress> =
        flow {
            val planned = plan(source, picks, dest, destDir, move, conflict, was)
            Execution(planned, journal).execute { emit(it) }
        }.flowOn(Dispatchers.IO)

    suspend fun runAndReport(
        source: Side,
        picks: List<Pick>,
        dest: Side,
        destDir: String,
        move: Boolean,
        conflict: Conflict,
        was: Long? = null,
    ): Report = run(source, picks, dest, destDir, move, conflict, was).mapNotNull { it.report }.last()

    suspend fun reconcile(sides: List<Side>): List<String> = Reconciler(journal, sides).all()
}

fun copyName(
    name: String,
    taken: (String) -> Boolean,
): String {
    if (!taken(name)) return name
    val stem = name.substringBeforeLast('.').takeIf { '.' in name && !name.startsWith('.') } ?: name
    val ext = if (stem == name) "" else "." + name.substringAfterLast('.')
    return generateSequence(1) { it + 1 }
        .map { n -> if (n == 1) "$stem (copy)$ext" else "$stem (copy $n)$ext" }
        .first { !taken(it) }
}

private const val BUFFER = 64 * 1024
private const val REPORT_EVERY = 256L * 1024

private object Discard : OutputStream() {
    override fun write(b: Int) {}

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {}
}

internal suspend fun streamDigest(
    input: InputStream,
    output: OutputStream,
    onBytes: suspend (Long) -> Unit = {},
): Pair<Long, String> {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(BUFFER)
    var count = 0L
    var reported = 0L
    input.use { i ->
        output.use { o ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = i.read(buffer)
                if (n < 0) break
                o.write(buffer, 0, n)
                digest.update(buffer, 0, n)
                count += n
                if (count - reported >= REPORT_EVERY) {
                    reported = count
                    onBytes(count)
                }
            }
        }
    }
    return count to digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun unchanged(
    now: Entry?,
    seen: Entry,
): Boolean =
    now != null &&
        seen.modified > 0 &&
        now.kind == seen.kind &&
        now.size == seen.size &&
        now.modified == seen.modified &&
        now.linkTarget == seen.linkTarget

private class Planner(
    private val source: Side,
    private val dest: Side,
    private val move: Boolean,
    private val conflict: Conflict,
    private val was: Long?,
) {
    private val items = ArrayList<Item>()
    private val skipped = ArrayList<String>()
    private val kept = ArrayList<Kept>()
    private val roots = ArrayList<Root>()
    private var bytes = 0L
    private var destVolume: String? = null

    fun plan(
        picks: List<Pick>,
        destDir: String,
    ): Plan {
        if (dest.entry(destDir)?.kind != Kind.DIR) throw IOException("${destDir.substringAfterLast('/')} isn't a folder")
        if (was != null) {
            if (picks.size != 1) throw TransferUnsupported("it takes one file")
            if (!dest.conditionalReplace) throw TransferUnsupported("${dest.name} folders can't check a file's version before writing")
        }
        destVolume = dest.volume(destDir)
        for (pick in picks) {
            val entry = source.entry(pick.path) ?: throw IOException("${pick.path.substringAfterLast('/')} is gone")
            if (entry.kind == Kind.OTHER) throw IOException("${entry.name} isn't a file or folder")
            if (source.name == dest.name) {
                if (dest.within(destDir, pick.path)) throw IOException("can't put a folder inside itself")
                if (move && source.parent(pick.path)?.let { dest.same(it, destDir) } == true) continue
            }
            place(entry, destDir, pick.name ?: entry.name, expect = was)?.let { roots += Root(entry.path, it) }
        }
        return Plan(source, dest, move, items, skipped, kept, roots, bytes)
    }

    private fun place(
        entry: Entry,
        dir: String,
        name: String,
        expect: Long?,
    ): String? {
        var target = dest.child(dir, name)
        var existing = dest.entry(target)
        if (expect != null) {
            val now = existing ?: throw TransferConflict(name, ConflictCause.MISSING)
            if (now.kind != Kind.FILE || entry.kind != Kind.FILE) throw TransferUnsupported("it takes one file over an existing file")
            if (now.modified / 1000 != expect) throw TransferConflict(name, ConflictCause.CHANGED)
        }
        if (existing != null) {
            when (conflict) {
                Conflict.RENAME -> {
                    target = dest.child(dir, copyName(name) { dest.entry(dest.child(dir, it)) != null })
                    existing = null
                }
                Conflict.SKIP -> {
                    skipped += name
                    return null
                }
                Conflict.FAIL -> throw TransferConflict(name, ConflictCause.EXISTS)
                Conflict.REPLACE ->
                    if ((existing.kind == Kind.DIR) != (entry.kind == Kind.DIR)) {
                        throw IOException("$name can't replace a ${if (existing.kind == Kind.DIR) "folder" else "file"}")
                    }
            }
        }
        val fast = move && existing == null && source.volume(entry.path)?.let { it == destVolume } == true
        when {
            fast -> {
                items += Item(Action.MOVE, entry, target)
                bytes += entry.size
            }
            entry.kind == Kind.DIR -> {
                if (existing == null) items += Item(Action.MKDIR, entry, target)
                for (child in source.children(entry.path)) place(child, target, child.name, expect = null)
                if (move) items += Item(Action.RMDIR, entry, target)
            }
            entry.kind == Kind.FILE -> {
                items += Item(Action.COPY, entry, target, replace = existing != null, expect = expect)
                bytes += entry.size
            }
            entry.kind == Kind.LINK && dest.holdsLinks -> items += Item(Action.LINK, entry, target, replace = existing != null)
            else -> kept += Kept(entry.name, Why.CANT_CARRY, entry.path)
        }
        return target
    }
}

private sealed interface Outcome {
    data object None : Outcome

    data class Copied(
        val bytes: Long,
    ) : Outcome

    data class Kept(
        val why: Why,
    ) : Outcome
}

private class Execution(
    private val plan: Plan,
    private val journal: TransferJournal,
) {
    private val source = plan.source
    private val dest = plan.dest
    private val reconciler = Reconciler(journal, listOf(plan.source, plan.dest))
    private var inFlight: Pair<String, Record>? = null

    suspend fun execute(emit: suspend (Progress) -> Unit): Report {
        val files = plan.items.count { it.action == Action.COPY || it.action == Action.LINK || it.action == Action.MOVE }
        val kept = ArrayList(plan.kept)
        var copied = 0
        var doneFiles = 0
        var doneBytes = 0L
        for (item in plan.items) {
            val name = item.source.name
            emit(Progress(doneFiles, files, doneBytes, plan.bytes, name))
            val onBytes: suspend (Long) -> Unit = { n -> emit(Progress(doneFiles, files, doneBytes + n, plan.bytes, name)) }
            val outcome =
                try {
                    perform(item, onBytes)
                } catch (e: Exception) {
                    abandon(e)
                    throw e
                }
            when (outcome) {
                Outcome.None -> {}
                is Outcome.Copied -> {
                    copied++
                    doneBytes += outcome.bytes
                }
                is Outcome.Kept -> kept += Kept(name, outcome.why, item.source.path)
            }
            if (item.action == Action.COPY || item.action == Action.LINK || item.action == Action.MOVE) doneFiles++
        }
        val written = plan.roots.filter { root -> kept.none { it.path == root.source } }.map { it.target }
        val report = Report(copied, plan.skipped, kept, written)
        emit(Progress(doneFiles, files, doneBytes, plan.bytes, null, report))
        return report
    }

    private suspend fun abandon(cause: Exception) {
        val (id, record) = inFlight ?: return
        withContext(NonCancellable) {
            runCatching { reconciler.resolve(id, record) }.exceptionOrNull()?.let(cause::addSuppressed)
        }
    }

    private suspend fun perform(
        item: Item,
        onBytes: suspend (Long) -> Unit,
    ): Outcome =
        when (item.action) {
            Action.MKDIR -> {
                if (dest.entry(item.target) == null) dest.mkdir(item.target)
                Outcome.None
            }
            Action.RMDIR -> {
                if (source.entry(item.source.path) != null && source.children(item.source.path).isEmpty()) source.delete(item.source.path)
                Outcome.None
            }
            Action.MOVE -> moveSameVolume(item)
            Action.COPY, Action.LINK -> stageAndPublish(item, onBytes)
        }

    private fun moveSameVolume(item: Item): Outcome {
        val id = UUID.randomUUID().toString()
        save(id, Record(move = true, fast = true, step = Step.PUBLISHING, sourceSide = source.name, source = item.source, targetSide = dest.name, target = item.target, staged = null, backup = null, digest = null))
        source.move(item.source.path, item.target)
        finish(id)
        return Outcome.Copied(item.source.size)
    }

    private suspend fun stageAndPublish(
        item: Item,
        onBytes: suspend (Long) -> Unit,
    ): Outcome {
        val id = UUID.randomUUID().toString()
        val parent = dest.parent(item.target) ?: throw IOException("no folder for ${item.source.name}")
        val staged = dest.child(parent, ".${item.source.name}.${UUID.randomUUID()}.part")
        var record =
            Record(move = plan.move, fast = false, step = Step.PLANNED, sourceSide = source.name, source = item.source, targetSide = dest.name, target = item.target, staged = staged, backup = null, digest = null)
        save(id, record)

        val linkTarget = item.source.linkTarget
        var at = staged
        val size: Long
        val digest: String
        if (item.action == Action.LINK) {
            dest.link(staged, linkTarget ?: throw IOException("${item.source.name} has no target"))
            size = 0
            digest = ""
        } else {
            at = dest.create(staged)
            if (at != staged) {
                record = record.copy(staged = at)
                save(id, record)
            }
            val (count, sum) = source.open(item.source.path).use { input -> streamDigest(input, dest.write(at), onBytes) }
            size = count
            digest = sum
        }
        if (!unchanged(source.entry(item.source.path), item.source)) {
            dest.delete(at)
            finish(id)
            return Outcome.Kept(Why.CHANGED)
        }

        record = record.copy(step = Step.STAGED, digest = digest, staged = at)
        save(id, record)
        val intact =
            if (item.action == Action.LINK) {
                dest.entry(at)?.let { it.kind == Kind.LINK && it.linkTarget == linkTarget } == true
            } else {
                val (count, sum) = streamDigest(dest.open(at), Discard)
                count == size && sum == digest
            }
        if (!intact) {
            dest.delete(at)
            finish(id)
            return Outcome.Kept(Why.CHANGED)
        }
        record = record.copy(step = Step.VERIFIED)
        save(id, record)

        val existing = dest.entry(item.target)
        item.expect?.let { seconds ->
            if (existing?.let { it.kind == Kind.FILE && it.modified / 1000 == seconds } != true) {
                throw TransferConflict(item.source.name, if (existing == null) ConflictCause.MISSING else ConflictCause.CHANGED)
            }
        }
        if (existing != null && !item.replace) {
            dest.delete(at)
            finish(id)
            return Outcome.Kept(Why.CHANGED)
        }
        record = record.copy(step = Step.PUBLISHING)
        save(id, record)
        val landed =
            when {
                existing == null -> dest.publish(at, item.target)
                dest.replacesAtomically -> {
                    dest.replace(at, item.target)
                    item.target
                }
                else -> {
                    val backupPath = dest.child(parent, ".${item.source.name}.${UUID.randomUUID()}.old")
                    record = record.copy(backup = existing.copy(path = backupPath))
                    save(id, record)
                    dest.rename(item.target, backupPath)
                    try {
                        dest.publish(at, item.target)
                    } catch (e: Exception) {
                        dest.rename(backupPath, item.target)
                        throw e
                    }
                }
            }
        record = record.copy(step = Step.PUBLISHED, target = landed)
        save(id, record)
        if (item.action == Action.COPY) dest.copyAttributes(item.source, landed)
        record.backup?.let { backup ->
            dest.entry(backup.path)?.takeIf { it.kind == backup.kind && it.size == backup.size }?.let { dest.delete(backup.path) }
        }
        if (!dest.same(landed, item.target)) {
            finish(id)
            return Outcome.Kept(Why.CHANGED)
        }
        if (!plan.move) {
            finish(id)
            return Outcome.Copied(size)
        }
        if (!unchanged(source.entry(item.source.path), item.source)) {
            finish(id)
            return Outcome.Kept(Why.CHANGED)
        }
        source.delete(item.source.path)
        save(id, record.copy(step = Step.SOURCE_REMOVED))
        finish(id)
        return Outcome.Copied(size)
    }

    private fun save(
        id: String,
        record: Record,
    ) {
        journal.write(id, record)
        inFlight = id to record
    }

    private fun finish(id: String) {
        journal.remove(id)
        inFlight = null
    }
}

private class Reconciler(
    private val journal: TransferJournal,
    sides: List<Side>,
) {
    private val byName = sides.associateBy { it.name }

    suspend fun all(): List<String> =
        journal.entries().mapNotNull { (id, record) ->
            runCatching {
                if (record == null) "transfer journal $id can't be read and is kept" else resolve(id, record)
            }.getOrElse { "transfer $id couldn't be reconciled and is kept for the next start: ${it.message}" }
        }

    suspend fun resolve(
        id: String,
        record: Record,
    ): String? {
        val source = byName[record.sourceSide]
        val dest = byName.getValue(record.targetSide)
        val message =
            when {
                record.fast -> resolveMove(record, byName.getValue(record.sourceSide), dest)
                record.step == Step.PUBLISHING -> resolvePublishing(record, source, dest)
                record.step == Step.PUBLISHED -> resolvePublished(record, source, dest)
                record.step == Step.SOURCE_REMOVED -> null
                else -> discardStaged(record, source, dest)
            }
        journal.remove(id)
        return message
    }

    private fun resolveMove(
        record: Record,
        source: Side,
        dest: Side,
    ): String? {
        if (source.entry(record.source.path) == null || dest.entry(record.target) == null) return null
        if (source.sameObject(record.source.path, record.target)) {
            source.delete(record.source.path)
            return null
        }
        return "kept ${record.source.path} and ${record.target}: both are there"
    }

    private suspend fun resolvePublishing(
        record: Record,
        source: Side?,
        dest: Side,
    ): String? {
        if (matches(dest, record.target, record)) {
            return listOfNotNull(discardStaged(record, source, dest), resolvePublished(record, source, dest)).joinToString("; ").ifEmpty { null }
        }
        restoreBackup(record, dest)
        if (record.staged?.let { dest.entry(it) } != null) return discardStaged(record, source, dest)
        return if (dest.entry(record.target) == null) null else "kept ${record.target}: it isn't the copy"
    }

    private suspend fun resolvePublished(
        record: Record,
        source: Side?,
        dest: Side,
    ): String? {
        if (!matches(dest, record.target, record)) return "kept ${record.target}: it isn't the copy"
        record.backup?.let { backup ->
            dest.entry(backup.path)?.takeIf { it.kind == backup.kind && it.size == backup.size }?.let { dest.delete(backup.path) }
        }
        if (!record.move) return null
        val side = source ?: return "kept ${record.source.path}: ${record.sourceSide} isn't available to check it"
        val now = side.entry(record.source.path) ?: return null
        if (!unchanged(now, record.source)) return "kept ${record.source.path}: it changed"
        side.delete(record.source.path)
        return null
    }

    private fun discardStaged(
        record: Record,
        source: Side?,
        dest: Side,
    ): String? {
        val staged = record.staged ?: return null
        if (dest.entry(staged) == null) return null
        if (source == null) {
            if (record.move) return "kept $staged: ${record.sourceSide} isn't available to check ${record.source.path}"
        } else if (!unchanged(source.entry(record.source.path), record.source)) {
            return "kept $staged: ${record.source.path} changed"
        }
        dest.delete(staged)
        return null
    }

    private fun restoreBackup(
        record: Record,
        dest: Side,
    ) {
        val backup = record.backup ?: return
        if (dest.entry(record.target) != null || dest.entry(backup.path) == null) return
        dest.rename(backup.path, record.target)
    }

    private suspend fun matches(
        side: Side,
        path: String,
        record: Record,
    ): Boolean {
        val now = side.entry(path) ?: return false
        return when (record.source.kind) {
            Kind.LINK -> now.kind == Kind.LINK && now.linkTarget == record.source.linkTarget
            Kind.FILE -> now.kind == Kind.FILE && now.size == record.source.size && streamDigest(side.open(path), Discard).second == record.digest
            else -> false
        }
    }
}
