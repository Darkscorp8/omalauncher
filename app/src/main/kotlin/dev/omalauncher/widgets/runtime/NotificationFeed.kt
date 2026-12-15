package dev.omalauncher.widgets.runtime

import android.graphics.Bitmap
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.num
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

internal data class NotificationFeedOptions(
    val ongoing: Boolean = true,
    val summary: Boolean = true,
    val untitled: Boolean = true,
    val limit: Int = DEFAULT_LIMIT,
) {
    fun matches(r: NotificationRecord): Boolean {
        if (!ongoing && (r.ongoing || r.foreground)) return false
        if (!summary && r.summary) return false
        if (!untitled && r.title.isEmpty() && r.text.isEmpty()) return false
        return true
    }

    companion object {
        const val DEFAULT_LIMIT = 100

        fun from(arg: Value?): NotificationFeedOptions {
            val fields = (arg as? Obj)?.fields ?: return NotificationFeedOptions()
            val all = (fields["all"] as? dev.omalauncher.widgets.lang.Bool)?.v ?: true
            val ongoing = (fields["ongoing"] as? dev.omalauncher.widgets.lang.Bool)?.v ?: all
            val summary = (fields["summary"] as? dev.omalauncher.widgets.lang.Bool)?.v ?: all
            val untitled = (fields["untitled"] as? dev.omalauncher.widgets.lang.Bool)?.v ?: all
            val limit = fields["limit"]?.num()?.toInt()?.coerceIn(1, Builtins.MAX_LIST) ?: DEFAULT_LIMIT
            return NotificationFeedOptions(ongoing = ongoing, summary = summary, untitled = untitled, limit = limit)
        }
    }
}

internal data class NotificationMessageRecord(
    val sender: String,
    val text: String,
    val timeSec: Double,
    val isSelf: Boolean?,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "sender" to Str(sender),
                "text" to Str(text),
                "time" to Num(timeSec),
                "self" to (isSelf?.let(::bool) ?: Null),
            ),
        )
}

internal data class NotificationProgressRecord(
    val value: Int,
    val max: Int,
    val indeterminate: Boolean,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "value" to Num(value.toDouble()),
                "max" to Num(max.toDouble()),
                "indeterminate" to bool(indeterminate),
            ),
        )
}

internal data class NotificationInputRecord(
    val key: String,
    val label: String?,
    val freeForm: Boolean,
    val choices: List<String>,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "key" to Str(key),
                "label" to (label?.let(::Str) ?: Null),
                "freeForm" to bool(freeForm),
                "choices" to Lst(choices.map(::Str)),
            ),
        )
}

internal data class NotificationActionRecord(
    val index: Int,
    val id: String,
    val title: String,
    val reply: Boolean,
    val inputMode: String,
    val inputs: List<NotificationInputRecord>,
    val choices: List<String>,
    val semantic: String?,
    val contextual: Boolean,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "index" to Num(index.toDouble()),
                "id" to Str(id),
                "title" to Str(title),
                "reply" to bool(reply),
                "inputMode" to Str(inputMode),
                "inputs" to Lst(inputs.map { it.toValue() }),
                "choices" to Lst(choices.map(::Str)),
                "semantic" to (semantic?.let(::Str) ?: Null),
                "contextual" to bool(contextual),
            ),
        )
}

internal data class NotificationRecord(
    val key: String,
    val id: Int,
    val tag: String?,
    val packageName: String,
    val appName: String,
    val profile: String?,
    val title: String,
    val text: String,
    val postTimeMs: Long,
    val whenMs: Long,
    val clearable: Boolean,
    val ongoing: Boolean,
    val foreground: Boolean,
    val summary: Boolean,
    val groupKey: String?,
    val group: String?,
    val sortKey: String?,
    val category: String?,
    val channel: String?,
    val shortcut: String?,
    val rank: Int?,
    val importance: String?,
    val silent: Boolean?,
    val badge: Boolean,
    val subText: String?,
    val summaryText: String?,
    val bigText: String?,
    val lines: List<String>,
    val messages: List<NotificationMessageRecord>,
    val progress: NotificationProgressRecord?,
    val actions: List<NotificationActionRecord>,
    val imageLoader: (() -> Bitmap?)? = null,
    val origin: String? = null,
    val logicalId: String? = null,
    val revision: Long? = null,
    val destination: Value? = null,
    val privateData: Value? = null,
) {
    fun iconSrc(): String = "app:$packageName" + (profile?.let { "@$it" } ?: "")

    fun toExtendedValue(): Value =
        Obj(
            mapOf(
                "key" to Str(key),
                "id" to Num(id.toDouble()),
                "tag" to (tag?.let(::Str) ?: Null),
                "app" to Str(appName),
                "package" to Str(packageName),
                "profile" to (profile?.let(::Str) ?: Null),
                "icon" to Str(iconSrc()),
                "title" to Str(title),
                "text" to Str(text),
                "subText" to (subText?.let(::Str) ?: Null),
                "time" to Num(floor(postTimeMs / 1000.0)),
                "when" to (whenMs.takeIf { it > 0L }?.let { Num(floor(it / 1000.0)) } ?: Null),
                "clearable" to bool(clearable),
                "ongoing" to bool(ongoing),
                "foreground" to bool(foreground),
                "summary" to bool(summary),
                "groupKey" to (groupKey?.let(::Str) ?: Null),
                "group" to (group?.let(::Str) ?: Null),
                "sortKey" to (sortKey?.let(::Str) ?: Null),
                "category" to (category?.let(::Str) ?: Null),
                "channel" to (channel?.let(::Str) ?: Null),
                "shortcut" to (shortcut?.let(::Str) ?: Null),
                "rank" to (rank?.let { Num(it.toDouble()) } ?: Null),
                "importance" to (importance?.let(::Str) ?: Null),
                "silent" to (silent?.let(::bool) ?: Null),
                "badge" to bool(badge),
                "progress" to (progress?.toValue() ?: Null),
                "actions" to Lst(actions.map { it.toValue() }),
                "origin" to (origin?.let(::Str) ?: Null),
                "logicalId" to (logicalId?.let(::Str) ?: Null),
                "revision" to (revision?.let { Num(it.toDouble()) } ?: Null),
                "destination" to (destination ?: Null),
                "data" to (privateData ?: Null),
            ),
        )

    fun toDetailValue(imageHandle: String?): Value =
        Obj(
            mapOf(
                "available" to TRUE,
                "status" to Str("ok"),
                "key" to Str(key),
                "app" to Str(appName),
                "package" to Str(packageName),
                "profile" to (profile?.let(::Str) ?: Null),
                "icon" to Str(iconSrc()),
                "title" to Str(title),
                "text" to Str(text),
                "bigText" to (bigText?.let(::Str) ?: Null),
                "subText" to (subText?.let(::Str) ?: Null),
                "summaryText" to (summaryText?.let(::Str) ?: Null),
                "lines" to Lst(lines.map(::Str)),
                "messages" to Lst(messages.map { it.toValue() }),
                "progress" to (progress?.toValue() ?: Null),
                "image" to (imageHandle?.let(::Str) ?: Null),
            ),
        )
}

internal class NotificationSnapshotStore {
    private val lock = Any()
    private var revision = 0L
    private var granted = false
    private var connected = false
    private var latest: List<NotificationRecord> = emptyList()
    private val history = ArrayDeque<Pair<Long, List<NotificationRecord>>>()

    fun update(
        granted: Boolean,
        connected: Boolean,
        records: List<NotificationRecord>,
    ): Long =
        synchronized(lock) {
            this.granted = granted
            this.connected = connected
            this.latest = records.sortedByDescending { it.postTimeMs }
            revision++
            history.addLast(revision to this.latest)
            while (history.size > MAX_SNAPSHOTS) history.removeFirst()
            revision
        }

    fun feed(options: NotificationFeedOptions): Value =
        synchronized(lock) {
            if (!granted && latest.isEmpty()) return@synchronized emptyResponse("denied", available = false)
            if (!connected && latest.isEmpty()) return@synchronized emptyResponse("disconnected", available = false)
            val filtered = latest.filter { options.matches(it) }
            if (filtered.isEmpty()) return@synchronized emptyResponse("empty", available = true)
            sliceResponse(revision, filtered, offset = 0, limit = options.limit)
        }

    fun page(
        cursor: String,
        limit: Int,
        options: NotificationFeedOptions = NotificationFeedOptions(),
    ): Value =
        synchronized(lock) {
            if (!granted && latest.isEmpty()) return@synchronized emptyResponse("denied", available = false)
            if (!connected && latest.isEmpty()) return@synchronized emptyResponse("disconnected", available = false)
            val parts = cursor.split(':')
            val rev = parts.getOrNull(0)?.toLongOrNull()
            val offset = parts.getOrNull(1)?.toIntOrNull()
            if (rev == null || offset == null || offset < 0) {
                return@synchronized emptyResponse("stale", available = true, complete = false)
            }
            val snapshot = history.firstOrNull { it.first == rev }?.second
                ?: return@synchronized emptyResponse("stale", available = true, complete = false)
            val filtered = snapshot.filter { options.matches(it) }
            sliceResponse(rev, filtered, offset = offset, limit = limit.coerceIn(1, Builtins.MAX_LIST))
        }

    fun detail(
        key: String,
        registerImage: (NotificationRecord) -> String?,
    ): Value {
        val (isGranted, isConnected, record) =
            synchronized(lock) {
                Triple(granted, connected, latest.firstOrNull { it.key == key })
            }
        if (record == null) {
            if (!isGranted) return Obj(mapOf("available" to FALSE, "status" to Str("denied")))
            if (!isConnected) return Obj(mapOf("available" to FALSE, "status" to Str("disconnected")))
            return Obj(mapOf("available" to FALSE, "status" to Str("missing")))
        }
        val handle = registerImage(record)
        return record.toDetailValue(handle)
    }

    private fun emptyResponse(
        status: String,
        available: Boolean,
        complete: Boolean = true,
    ): Value =
        Obj(
            mapOf(
                "available" to bool(available),
                "status" to Str(status),
                "count" to Num(0.0),
                "total" to Num(0.0),
                "complete" to bool(complete),
                "cursor" to Null,
                "revision" to Num(revision.toDouble()),
                "items" to Lst(emptyList()),
            ),
        )

    private fun sliceResponse(
        rev: Long,
        filtered: List<NotificationRecord>,
        offset: Int,
        limit: Int,
    ): Value {
        val total = filtered.size
        val start = offset.coerceAtMost(total)
        val end = (start + limit).coerceAtMost(total)
        val slice = filtered.subList(start, end)
        val complete = end >= total
        val cursor = if (complete) Null else Str("$rev:$end")
        return Obj(
            mapOf(
                "available" to TRUE,
                "status" to Str("ok"),
                "count" to Num(total.toDouble()),
                "total" to Num(total.toDouble()),
                "complete" to bool(complete),
                "cursor" to cursor,
                "revision" to Num(rev.toDouble()),
                "items" to Lst(slice.map { it.toExtendedValue() }),
            ),
        )
    }

    companion object {
        private const val MAX_SNAPSHOTS = 6
    }
}

internal class NotificationImageCache<T : Any>(
    private val maxEntries: Int = 16,
    private val maxBytes: Long = 8L * 1024 * 1024,
    private val sizeOf: (T) -> Long,
) {
    private class Entry<T : Any>(
        val key: String,
        val profile: String?,
        val postTimeMs: Long,
        val image: T,
        val bytes: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private var totalBytes = 0L
    private var nextToken = 1L

    fun put(
        key: String,
        profile: String?,
        postTimeMs: Long,
        image: T,
    ): String {
        val bytes = sizeOf(image).coerceAtLeast(1L)
        synchronized(lock) {
            val existing = entries.entries.firstOrNull {
                it.value.key == key && it.value.profile == profile && it.value.postTimeMs == postTimeMs
            }
            if (existing != null) return existing.key
            val token = "notif:${nextToken++}"
            entries[token] = Entry(key, profile, postTimeMs, image, bytes)
            totalBytes += bytes
            trimLocked()
            return token
        }
    }

    fun get(src: String): T? =
        synchronized(lock) {
            entries[src]?.image
        }

    fun revokeKey(key: String) =
        synchronized(lock) {
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.key == key) {
                    totalBytes -= e.value.bytes
                    it.remove()
                }
            }
        }

    fun revokeProfile(profile: String?) =
        synchronized(lock) {
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value.profile == profile) {
                    totalBytes -= e.value.bytes
                    it.remove()
                }
            }
        }

    fun clear() =
        synchronized(lock) {
            entries.clear()
            totalBytes = 0L
        }

    private fun trimLocked() {
        val it = entries.entries.iterator()
        while (it.hasNext() && (entries.size > maxEntries || totalBytes > maxBytes)) {
            val e = it.next()
            totalBytes -= e.value.bytes
            it.remove()
        }
    }
}
