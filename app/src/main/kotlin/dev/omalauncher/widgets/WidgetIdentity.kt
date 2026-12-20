package dev.omalauncher.widgets

import android.util.Log
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

interface FileKeyed {
    fun renamed(
        from: String,
        to: String,
    )
}

class WidgetIdentity(
    private val store: File,
    val stateDir: File,
    val revisionsDir: File,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Record(
        val id: String,
        val file: String,
        val orphanedAt: Long? = null,
        val renamedFrom: String? = null,
        val forgetPending: Boolean = false,
        val offered: Boolean = false,
    )

    data class Move(
        val id: String,
        val from: String,
        val to: String,
    )

    data class Outcome(
        val ids: Map<String, String>,
        val renames: List<Move>,
        val orphaned: List<Record>,
    )

    private val records = mutableListOf<Record>()
    private var move: Move? = null
    private var loaded = false
    private var written: String? = null

    @Synchronized
    fun resolve(file: String): String {
        load()
        records.firstOrNull { it.orphanedAt == null && it.file == file }?.let { return it.id }
        val record = Record(newId(), file)
        records += record
        save()
        return record.id
    }

    @Synchronized
    fun linkedId(file: String): String? {
        load()
        return records.firstOrNull { it.orphanedAt == null && it.file == file }?.id
    }

    @Synchronized
    fun unoffered(): Set<String> {
        load()
        return records.filter { it.orphanedAt == null && !it.offered }.mapTo(HashSet()) { it.file }
    }

    @Synchronized
    fun markOffered(files: Set<String>) {
        load()
        var changed = false
        for (record in records.toList()) {
            if (record.orphanedAt != null || record.offered || record.file !in files) continue
            replace(record, record.copy(offered = true))
            changed = true
        }
        if (changed) save()
    }

    @Synchronized
    fun records(): List<Record> {
        load()
        return records.toList()
    }

    @Synchronized
    fun reconcile(listing: Set<String>): Outcome {
        load()
        val now = clock()
        move?.let { settle(it, listing) }
        move = null
        if (listing.isNotEmpty()) {
            for (record in records.toList()) {
                if (record.orphanedAt != null || record.file in listing) continue
                replace(record, record.copy(orphanedAt = now, forgetPending = true))
            }
            val linked = records.filter { it.orphanedAt == null }.map { it.file }.toHashSet()
            for (file in listing.sorted()) if (file !in linked) records += Record(newId(), file)
        }
        val ids = records.filter { it.orphanedAt == null && it.file in listing }.associate { it.file to it.id }
        if (listing.isNotEmpty()) {
            for ((file, id) in ids) migrateLegacy(file, id)
            discardLegacy(listing)
        }
        save()
        val renames = records.mapNotNull { r -> r.renamedFrom?.let { Move(r.id, it, r.file) } }
        val orphaned = records.filter { it.forgetPending }
        return Outcome(ids, renames, orphaned)
    }

    @Synchronized
    fun begin(
        id: String,
        to: String,
    ) {
        load()
        val record = records.firstOrNull { it.id == id && it.orphanedAt == null } ?: error("no widget with identity $id")
        move = Move(id, record.file, to)
        save()
    }

    @Synchronized
    fun cancel() {
        load()
        move = null
        save()
    }

    @Synchronized
    fun applyOutcome(
        outcome: Outcome,
        stores: List<FileKeyed>,
        forget: (String) -> Unit,
    ) {
        for (orphan in outcome.orphaned) {
            forget(orphan.file)
            acknowledgeOrphan(orphan.id)
        }
        for (move in outcome.renames) {
            stores.forEach { it.renamed(move.from, move.to) }
            acknowledge(move.id)
        }
    }

    @Synchronized
    fun acknowledge(id: String) {
        load()
        records.firstOrNull { it.id == id && it.renamedFrom != null }?.let { replace(it, it.copy(renamedFrom = null)) }
        save()
    }

    @Synchronized
    fun acknowledgeOrphan(id: String) {
        load()
        records.firstOrNull { it.id == id && it.forgetPending }?.let { replace(it, it.copy(forgetPending = false)) }
        save()
    }

    @Synchronized
    fun remove(id: String) {
        load()
        records.removeAll { it.id == id }
        if (move?.id == id) move = null
        save()
        File(stateDir, "$id.json").delete()
        File(stateDir, "$id.secret").delete()
        File(revisionsDir, id).let { if (it.isDirectory) it.deleteRecursively() }
    }

    private fun settle(
        pending: Move,
        listing: Set<String>,
    ) {
        val record = records.firstOrNull { it.id == pending.id } ?: return
        if (record.orphanedAt != null || record.file != pending.from) return
        if (pending.to in listing && pending.from !in listing) {
            val now = clock()
            for (other in records.toList()) {
                if (other.id != record.id && other.orphanedAt == null && other.file == pending.to) {
                    replace(other, other.copy(orphanedAt = now, forgetPending = true))
                }
            }
            replace(record, record.copy(file = pending.to, renamedFrom = pending.from))
        }
    }

    private fun replace(
        old: Record,
        new: Record,
    ) {
        records[records.indexOf(old)] = new
    }

    private fun migrateLegacy(
        file: String,
        id: String,
    ) {
        moveLegacy(File(stateDir, "$file.json"), File(stateDir, "$id.json"))
        moveLegacy(File(stateDir, "$file.secret"), File(stateDir, "$id.secret"))
        val legacy = File(revisionsDir, file)
        val target = File(revisionsDir, id)
        if (legacy.isDirectory) {
            if (target.exists()) legacy.deleteRecursively() else legacy.renameTo(target)
        }
    }

    private fun discardLegacy(listing: Set<String>) {
        stateDir.listFiles().orEmpty().forEach { f ->
            val file = LEGACY_STATE.find(f.name)?.groupValues?.get(1) ?: return@forEach
            if (file !in listing) f.delete()
        }
        revisionsDir.listFiles().orEmpty().filter { it.isDirectory && it.name.endsWith(".owl") && it.name !in listing }.forEach { it.deleteRecursively() }
    }

    private fun moveLegacy(
        from: File,
        to: File,
    ) {
        if (!from.isFile) return
        if (!to.isFile) {
            val bytes = from.readBytes()
            AtomicFiles.write(to, bytes)
            if (!to.readBytes().contentEquals(bytes)) error("the copy of ${from.name} doesn't match")
        }
        from.delete()
    }

    private fun load() {
        if (loaded) return
        loaded = true
        if (!store.isFile) return
        val data = Versioned.readFile(store, VERSION, ::migrate)
        if (data == null) {
            Log.e(TAG, "the widget identities can't be read; kept as $UNREADABLE")
            store.renameTo(File(store.parentFile, UNREADABLE))
            return
        }
        written = store.readText()
        val parsed = data.optJSONArray(WIDGETS)?.mapObjects(::record).orEmpty()
        val seenIds = HashSet<String>()
        val seenFiles = HashSet<String>()
        for (r in parsed.sortedBy { it.orphanedAt != null }) {
            val id = if (seenIds.add(r.id)) r.id else newId().also { seenIds += it }
            val linked = r.orphanedAt == null
            val kept = if (!linked || seenFiles.add(r.file)) r else r.copy(orphanedAt = clock())
            records += kept.copy(id = id)
        }
        move = data.optJSONObject(MOVE)?.let { m ->
            Move(m.optString(ID), m.optString(FROM), m.optString(TO)).takeIf { it.id.isNotEmpty() && it.from.isNotEmpty() && it.to.isNotEmpty() }
        }
    }

    private fun save() {
        val widgets = JSONArray()
        for (r in records) {
            widgets.put(
                JSONObject().put(ID, r.id).put(FILE, r.file).apply {
                    r.orphanedAt?.let { put(ORPHANED_AT, it) }
                    r.renamedFrom?.let { put(RENAMED_FROM, it) }
                    if (r.forgetPending) put(FORGET_PENDING, true)
                    if (r.offered) put(OFFERED, true)
                },
            )
        }
        val data = JSONObject().put(WIDGETS, widgets)
        move?.let { m -> data.put(MOVE, JSONObject().put(ID, m.id).put(FROM, m.from).put(TO, m.to)) }
        val text = Versioned.write(VERSION, data)
        if (text == written) return
        AtomicFiles.write(store, text.toByteArray())
        written = text
    }

    private fun record(o: JSONObject): Record? {
        val id = o.optString(ID).takeIf { it.isNotEmpty() } ?: return null
        val file = o.optString(FILE).takeIf { it.isNotEmpty() } ?: return null
        return Record(
            id,
            file,
            o.optLong(ORPHANED_AT, -1).takeIf { it >= 0 },
            o.optString(RENAMED_FROM).takeIf { it.isNotEmpty() },
            o.optBoolean(FORGET_PENDING, false),
            o.optBoolean(OFFERED, false),
        )
    }

    private fun migrate(
        from: Int,
        data: Any,
    ): Any =
        when (from) {
            1 -> (data as JSONObject).apply { optJSONArray(WIDGETS)?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.put(OFFERED, true) } }
            else -> error("no migration from v$from")
        }

    companion object {
        const val FILE_NAME = "widget-identity.json"
        const val VERSION = 2
        private const val UNREADABLE = "widget-identity.unreadable.json"
        private val LEGACY_STATE = Regex("""(.+\.owl)\.(?:json|secret)""")
        private const val WIDGETS = "widgets"
        private const val MOVE = "move"
        private const val ID = "id"
        private const val FILE = "file"
        private const val FROM = "from"
        private const val TO = "to"
        private const val ORPHANED_AT = "orphanedAt"
        private const val RENAMED_FROM = "renamedFrom"
        private const val FORGET_PENDING = "forgetPending"
        private const val OFFERED = "offered"
        private const val TAG = "widget-identity"
    }
}
