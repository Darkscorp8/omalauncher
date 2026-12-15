package dev.omalauncher.widgets.runtime

import android.app.Notification
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import dev.omalauncher.R
import dev.omalauncher.system.NotifyAction
import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyDestinationResult
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyMode
import dev.omalauncher.system.NotifyProducer
import dev.omalauncher.system.NotifyProducerKind
import dev.omalauncher.system.NotifyRequest
import dev.omalauncher.system.NotifyStyle
import dev.omalauncher.system.NotifyUrgency
import dev.omalauncher.widgets.WidgetConnections
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.lang.textOrNull
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.math.floor
import kotlin.math.roundToInt

internal object NotificationDataValidator {
    const val MAX_DEPTH = 8
    const val MAX_NODES = 128
    const val MAX_BYTES = 16 * 1024

    data class Result(
        val ok: Boolean,
        val value: Value? = null,
        val reason: String? = null,
    )

    fun validate(value: Value?): Result {
        if (value == null || value == Null) return Result(ok = true, value = null)
        val counter = intArrayOf(0)
        val check = checkNode(value, depth = 0, counter = counter)
        if (check != null) return Result(ok = false, reason = check)
        val encoded = runCatching { Json.write(value, MAX_BYTES + 1) }.getOrNull()
            ?: return Result(ok = false, reason = "dataUnserializable")
        if (encoded.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            return Result(ok = false, reason = "dataTooLarge")
        }
        return Result(ok = true, value = value)
    }

    private fun checkNode(
        value: Value,
        depth: Int,
        counter: IntArray,
    ): String? {
        if (depth > MAX_DEPTH) return "dataTooDeep"
        if (++counter[0] > MAX_NODES) return "dataTooLarge"
        return when (value) {
            Null, is Bool, is Str -> null
            is Num -> if (value.v.isFinite()) null else "dataInvalidNumber"
            is Lst -> {
                for (item in value.items) {
                    val err = checkNode(item, depth + 1, counter)
                    if (err != null) return err
                }
                null
            }
            is Obj -> {
                for ((_, v) in value.fields) {
                    val err = checkNode(v, depth + 1, counter)
                    if (err != null) return err
                }
                null
            }
            else -> "dataUnsupportedType"
        }
    }
}

internal object NotificationStyleCapabilities {
    data class Resolution(
        val style: NotifyStyle,
        val fallbackFrom: String? = null,
        val fallbackReason: String? = null,
    )

    fun resolve(
        requestedKind: String?,
        producerKind: NotifyProducerKind,
        sdkInt: Int,
        text: String?,
        bigText: String?,
        lines: List<String>,
        summaryText: String?,
        picture: Bitmap?,
        messages: List<NotifyStyle.ConversationMessage>,
        conversationTitle: String?,
        progress: NotificationProgressRecord?,
    ): Resolution {
        val kind = requestedKind?.lowercase()?.takeIf { it.isNotBlank() } ?: inferKind(bigText, lines, picture, messages, progress)
        return when (kind) {
            "standard" -> Resolution(NotifyStyle.Standard)
            "text", "bigtext" -> Resolution(NotifyStyle.BigText(bigText ?: text.orEmpty()))
            "list", "inbox" -> Resolution(NotifyStyle.Inbox(lines, summaryText))
            "picture", "image" ->
                if (picture != null && !picture.isRecycled) {
                    Resolution(NotifyStyle.Picture(picture, summaryText))
                } else {
                    Resolution(NotifyStyle.Standard, fallbackFrom = "picture", fallbackReason = "imageUnavailable")
                }
            "conversation", "messaging" ->
                Resolution(NotifyStyle.Conversation(messages, conversationTitle))
            "progress" ->
                if (progress != null) {
                    Resolution(NotifyStyle.Progress(progress.value, progress.max, progress.indeterminate))
                } else {
                    Resolution(NotifyStyle.Standard, fallbackFrom = "progress", fallbackReason = "missingProgress")
                }
            "liveupdate", "live_update" -> {
                val eligible = producerKind == NotifyProducerKind.TASK || producerKind == NotifyProducerKind.SERVICE
                val fallbackStyle =
                    if (progress != null) {
                        NotifyStyle.Progress(progress.value, progress.max, progress.indeterminate)
                    } else {
                        NotifyStyle.Standard
                    }
                when {
                    !eligible -> Resolution(fallbackStyle, fallbackFrom = "liveUpdate", fallbackReason = "ineligibleProducer")
                    sdkInt < 36 -> Resolution(fallbackStyle, fallbackFrom = "liveUpdate", fallbackReason = "unsupportedOnApi")
                    progress != null -> Resolution(NotifyStyle.LiveUpdate(progress.value, progress.max, progress.indeterminate))
                    else -> Resolution(NotifyStyle.Standard, fallbackFrom = "liveUpdate", fallbackReason = "missingProgress")
                }
            }
            "media" ->
                if (producerKind == NotifyProducerKind.SERVICE) {
                    Resolution(NotifyStyle.Media)
                } else {
                    Resolution(NotifyStyle.Standard, fallbackFrom = "media", fallbackReason = "ineligibleProducer")
                }
            "call" ->
                if (producerKind == NotifyProducerKind.SERVICE) {
                    Resolution(NotifyStyle.Call)
                } else {
                    Resolution(NotifyStyle.Standard, fallbackFrom = "call", fallbackReason = "ineligibleProducer")
                }
            else -> Resolution(NotifyStyle.Standard, fallbackFrom = kind, fallbackReason = "unknownStyle")
        }
    }

    private fun inferKind(
        bigText: String?,
        lines: List<String>,
        picture: Bitmap?,
        messages: List<NotifyStyle.ConversationMessage>,
        progress: NotificationProgressRecord?,
    ): String =
        when {
            picture != null -> "picture"
            messages.isNotEmpty() -> "conversation"
            lines.isNotEmpty() -> "list"
            progress != null -> "progress"
            bigText != null -> "text"
            else -> "standard"
        }
}

internal data class PublishedNotificationEntry(
    val scopedKey: String,
    val producer: NotifyProducer,
    val logicalId: String,
    val revision: Long,
    val generation: Long,
    val mode: NotifyMode,
    val androidId: Int?,
    val postTimeMs: Long,
    val channel: String,
    val title: String,
    val text: String,
    val subText: String?,
    val summaryText: String?,
    val bigText: String?,
    val lines: List<String>,
    val messages: List<NotificationMessageRecord>,
    val progress: NotificationProgressRecord?,
    val actions: List<NotifyAction>,
    val ongoing: Boolean,
    val silent: Boolean,
    val autoCancel: Boolean,
    val group: String?,
    val category: String?,
    val importance: String,
    val timeoutMs: Long?,
    val expiresAtMs: Long?,
    val androidResult: NotifyDestinationResult?,
    val internalResult: NotifyDestinationResult?,
    val privateData: Value?,
    val exposedKeys: Set<String>?,
    val largeIcon: Bitmap?,
    var seenOnAndroid: Boolean = false,
) {
    fun destinationValue(): Value =
        Obj(
            buildMap {
                put("mode", Str(mode.wire))
                put("android", androidResult?.toValue() ?: Null)
                put("internal", internalResult?.toValue() ?: Null)
            },
        )

    fun toNotificationRecord(
        keyOverride: String? = null,
        authorizedData: Value? = null,
    ): NotificationRecord {
        val actionRecords =
            actions.mapIndexed { idx, a ->
                val inputMode =
                    when {
                        a.reply && a.choices.isNotEmpty() -> "both"
                        a.reply -> "freeForm"
                        a.choices.isNotEmpty() -> "choices"
                        else -> "none"
                    }
                val inputs =
                    if (a.reply || a.choices.isNotEmpty()) {
                        listOf(
                            NotificationInputRecord(
                                key = a.inputKey ?: "reply",
                                label = a.replyLabel ?: a.label,
                                freeForm = a.reply,
                                choices = a.choices,
                            ),
                        )
                    } else {
                        emptyList()
                    }
                NotificationActionRecord(
                    index = idx,
                    id = a.id,
                    title = a.label,
                    reply = a.reply,
                    inputMode = inputMode,
                    inputs = inputs,
                    choices = a.choices,
                    semantic = a.semantic,
                    contextual = false,
                )
            }
        return NotificationRecord(
            key = keyOverride ?: scopedKey,
            id = androidId ?: logicalId.hashCode(),
            tag = null,
            packageName = "dev.omalauncher",
            appName = "Omalauncher",
            profile = null,
            title = title,
            text = text,
            postTimeMs = postTimeMs,
            whenMs = postTimeMs,
            clearable = !ongoing,
            ongoing = ongoing,
            foreground = false,
            summary = false,
            groupKey = group,
            group = group,
            sortKey = null,
            category = category,
            channel = channel,
            shortcut = null,
            rank = null,
            importance = importance,
            silent = silent,
            badge = !ongoing && !silent,
            subText = subText,
            summaryText = summaryText,
            bigText = bigText,
            lines = lines,
            messages = messages,
            progress = progress,
            actions = actionRecords,
            imageLoader = largeIcon?.let { bmp -> { bmp } },
            origin = producer.kind.wire,
            logicalId = logicalId,
            revision = revision,
            destination = destinationValue(),
            privateData = authorizedData,
        )
    }
}

private fun NotifyDestinationResult.toValue(): Value =
    Obj(
        buildMap {
            put("ok", bool(ok))
            put("status", Str(status))
            if (reason != null) put("reason", Str(reason))
            if (fallback != null) put("fallback", Str(fallback))
        },
    )

internal class PublishedNotificationStore(
    private val hub: NotifyHub,
    private val backend: NotifyBackend,
    private val channelTitle: String,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val onOwnerEvent: (producer: NotifyProducer, event: Value) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, PublishedNotificationEntry>()
    private val androidIdToKey = HashMap<Int, String>()
    private val newBurstByProducer = HashMap<String, ArrayDeque<Long>>()
    private val updateBurstByKey = HashMap<String, ArrayDeque<Long>>()
    private var nextOneShot = 1L
    private var nextGeneration = 1L

    private val updatesFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 32)
    val updates: SharedFlow<Unit> = updatesFlow.asSharedFlow()

    fun publish(
        producer: NotifyProducer,
        args: List<Value>,
        imageLoader: (String) -> Bitmap? = { null },
    ): Value {
        val now = clockMs()
        val wallNow = wallClockMs()
        val parsed = parsePublishArgs(producer, args, imageLoader, wallNow)
        if (parsed.error != null) {
            return failureResult(parsed.logicalId.orEmpty(), 0L, parsed.error, parsed.mode)
        }
        val spec = parsed.spec!!
        val scopedKey = producer.scopedKey(spec.logicalId)

        val (revision, generation, existingAndroidId, rateLimited) =
            synchronized(lock) {
                pruneExpiredLocked(now)
                val existing = entries[scopedKey]
                if (existing == null) {
                    val q = newBurstByProducer.getOrPut(producer.scopePrefix()) { ArrayDeque() }
                    pruneWindow(q, now, WINDOW_MS)
                    if (q.size >= MAX_NEW_PER_WINDOW) {
                        return@synchronized Quad(0L, 0L, null, true)
                    }
                    q.addLast(now)
                } else {
                    val q = updateBurstByKey.getOrPut(scopedKey) { ArrayDeque() }
                    pruneWindow(q, now, WINDOW_MS)
                    if (q.size >= MAX_UPDATES_PER_WINDOW) {
                        return@synchronized Quad(existing.revision, existing.generation, existing.androidId, true)
                    }
                    q.addLast(now)
                }
                val rev = (existing?.revision ?: 0L) + 1L
                val gen = nextGeneration++
                Quad(rev, gen, existing?.androidId, false)
            }

        if (rateLimited) {
            val blocked = NotifyDestinationResult(ok = false, status = "rateLimited", reason = "rateLimited")
            return Obj(
                mapOf(
                    "ok" to FALSE,
                    "id" to Str(spec.logicalId),
                    "revision" to Num(revision.toDouble()),
                    "android" to if (spec.mode != NotifyMode.INTERNAL) blocked.toValue() else Null,
                    "internal" to if (spec.mode != NotifyMode.ANDROID) blocked.toValue() else Null,
                    "warnings" to Lst(listOf(Str("rateLimited"))),
                ),
            )
        }

        val warnings = spec.warnings.toMutableList()
        var androidRes: NotifyDestinationResult? = null
        var androidId: Int? = null
        if (spec.mode == NotifyMode.ANDROID || spec.mode == NotifyMode.BOTH) {
            val request =
                NotifyRequest(
                    channel = spec.channel,
                    channelName = spec.channelName,
                    title = spec.title,
                    text = spec.text.ifEmpty { null },
                    importance = spec.urgency.importance,
                    key = scopedKey,
                    group = spec.group,
                    timeoutMs = spec.timeoutMs,
                    autoCancel = spec.autoCancel,
                    onlyAlertOnce = spec.onlyAlertOnce,
                    largeIcon = spec.largeIcon,
                    actions = spec.actions,
                    producer = producer,
                    logicalId = spec.logicalId,
                    revision = revision,
                    style = spec.style,
                    ongoing = spec.ongoing,
                    silent = spec.silent,
                    subText = spec.subText,
                    summaryText = spec.summaryText,
                    category = spec.category,
                    onTap = {
                        dispatchOwnerEvent(scopedKey, revision, generation, "tap", null, null, null, consume = spec.autoCancel)
                    },
                    onAction = { actionId ->
                        dispatchOwnerEvent(scopedKey, revision, generation, "action", actionId, null, null, consume = spec.autoCancel)
                    },
                    onReply = { actionId, replyText, inputKey ->
                        dispatchOwnerEvent(scopedKey, revision, generation, "reply", actionId, replyText, inputKey, consume = spec.autoCancel)
                    },
                    onDismiss = {
                        dispatchOwnerEvent(scopedKey, revision, generation, "dismiss", null, null, null, consume = true)
                    },
                )
            val posted = hub.postWithResult(backend, request)
            androidRes =
                if (spec.fallbackFrom != null && posted.ok) {
                    posted.copy(fallback = spec.fallbackReason)
                } else {
                    posted
                }
            androidId = posted.androidId
            if (!posted.ok && posted.reason != null) warnings += posted.reason
        } else if (existingAndroidId != null) {
            hub.cancelByKey(backend, scopedKey)
        }

        val internalRes =
            if (spec.mode == NotifyMode.INTERNAL || spec.mode == NotifyMode.BOTH) {
                NotifyDestinationResult(ok = true, status = if (revision > 1L) "updated" else "sent")
            } else {
                null
            }

        synchronized(lock) {
            val prev = entries[scopedKey]
            if (prev?.androidId != null && prev.androidId != androidId) {
                androidIdToKey.remove(prev.androidId)
            }
            if (spec.mode == NotifyMode.INTERNAL || spec.mode == NotifyMode.BOTH || (spec.mode == NotifyMode.ANDROID && androidId != null)) {
                val entry =
                    PublishedNotificationEntry(
                        scopedKey = scopedKey,
                        producer = producer,
                        logicalId = spec.logicalId,
                        revision = revision,
                        generation = generation,
                        mode = spec.mode,
                        androidId = androidId,
                        postTimeMs = wallNow,
                        channel = spec.channel,
                        title = spec.title,
                        text = spec.text,
                        subText = spec.subText,
                        summaryText = spec.summaryText,
                        bigText = spec.bigText,
                        lines = spec.lines,
                        messages = spec.messages.map { NotificationMessageRecord(it.sender, it.text, it.timeMs / 1000.0, it.isSelf) },
                        progress = spec.progress,
                        actions = spec.actions,
                        ongoing = spec.ongoing,
                        silent = spec.silent,
                        autoCancel = spec.autoCancel,
                        group = spec.group?.let { producer.scopedGroup(it) },
                        category = spec.category,
                        importance = importanceName(spec.urgency.importance),
                        timeoutMs = spec.timeoutMs,
                        expiresAtMs = spec.timeoutMs?.let { now + it },
                        androidResult = androidRes,
                        internalResult = internalRes,
                        privateData = spec.privateData,
                        exposedKeys = spec.exposedKeys ?: prev?.exposedKeys,
                        largeIcon = spec.largeIcon,
                    )
                entries[scopedKey] = entry
                if (androidId != null) androidIdToKey[androidId] = scopedKey
            } else {
                entries.remove(scopedKey)
            }
        }
        updatesFlow.tryEmit(Unit)

        val overallOk =
            when (spec.mode) {
                NotifyMode.ANDROID -> androidRes?.ok == true
                NotifyMode.INTERNAL -> internalRes?.ok == true
                NotifyMode.BOTH -> androidRes?.ok == true || internalRes?.ok == true
            }
        return Obj(
            mapOf(
                "ok" to bool(overallOk),
                "id" to Str(spec.logicalId),
                "revision" to Num(revision.toDouble()),
                "android" to (androidRes?.toValue() ?: Null),
                "internal" to (internalRes?.toValue() ?: Null),
                "warnings" to Lst(warnings.distinct().map(::Str)),
            ),
        )
    }

    fun cancel(
        producer: NotifyProducer,
        logicalId: String,
    ): Value {
        if (logicalId.isBlank()) {
            return Obj(mapOf("ok" to FALSE, "id" to Str(""), "android" to Null, "internal" to Null))
        }
        val scopedKey = producer.scopedKey(logicalId)
        val removed =
            synchronized(lock) {
                val e = entries.remove(scopedKey)
                if (e?.androidId != null) androidIdToKey.remove(e.androidId)
                e
            }
        val androidCancelled = hub.cancelByKey(backend, scopedKey)
        if (removed != null || androidCancelled) updatesFlow.tryEmit(Unit)
        val androidOut =
            if (androidCancelled || removed?.androidId != null) {
                NotifyDestinationResult(ok = true, status = "cancelled").toValue()
            } else {
                Null
            }
        val internalOut =
            if (removed != null && removed.mode != NotifyMode.ANDROID) {
                NotifyDestinationResult(ok = true, status = "cancelled").toValue()
            } else {
                Null
            }
        return Obj(
            mapOf(
                "ok" to bool(removed != null || androidCancelled),
                "id" to Str(logicalId),
                "android" to androidOut,
                "internal" to internalOut,
            ),
        )
    }

    fun forgetProducer(
        kind: NotifyProducerKind,
        producerId: String,
    ) {
        val toCancel =
            synchronized(lock) {
                val keys = entries.values.filter { it.producer.kind == kind && it.producer.id == producerId }.map { it.scopedKey }
                keys.mapNotNull { k ->
                    entries.remove(k)?.also { e ->
                        if (e.androidId != null) androidIdToKey.remove(e.androidId)
                    }
                }
            }
        for (e in toCancel) {
            hub.cancelByKey(backend, e.scopedKey)
        }
        if (toCancel.isNotEmpty()) updatesFlow.tryEmit(Unit)
    }

    fun clear() {
        val keys =
            synchronized(lock) {
                val list = entries.keys.toList()
                entries.clear()
                androidIdToKey.clear()
                newBurstByProducer.clear()
                updateBurstByKey.clear()
                list
            }
        for (k in keys) hub.cancelByKey(backend, k)
        updatesFlow.tryEmit(Unit)
    }

    fun hasInternalRecords(): Boolean {
        val now = clockMs()
        return synchronized(lock) {
            pruneExpiredLocked(now)
            entries.values.any { it.mode != NotifyMode.ANDROID }
        }
    }

    fun recordForAndroidId(
        androidId: Int,
        readerWidgetId: String?,
        canReadNotifications: Boolean,
        connections: WidgetConnections?,
    ): PublishedNotificationEntry? {
        val now = clockMs()
        return synchronized(lock) {
            pruneExpiredLocked(now)
            val key = androidIdToKey[androidId] ?: return@synchronized null
            val entry = entries[key] ?: return@synchronized null
            entry.seenOnAndroid = true
            entry
        }
    }

    fun authorizeData(
        entry: PublishedNotificationEntry,
        readerWidgetId: String?,
        canReadNotifications: Boolean,
        connections: WidgetConnections?,
    ): Value {
        val raw = entry.privateData ?: return Null
        if (readerWidgetId == null) return Null
        if (entry.producer.kind == NotifyProducerKind.WIDGET && entry.producer.id == readerWidgetId) {
            return raw
        }
        if (!canReadNotifications || connections == null) return Null
        val allowed =
            connections.outgoing(entry.producer.id, PORT_NOTIFICATIONS).any { it.enabled && it.targetId == readerWidgetId } ||
                connections.outgoing(entry.producer.id, PORT_NOTIFICATION_DATA).any { it.enabled && it.targetId == readerWidgetId }
        if (!allowed) return Null
        val keys = entry.exposedKeys ?: return Null
        if (raw is Obj) {
            return Obj(raw.fields.filterKeys { it in keys })
        }
        return raw
    }

    fun internalRecords(
        readerWidgetId: String?,
        canReadNotifications: Boolean,
        connections: WidgetConnections?,
        matchedAndroidIds: Set<Int>,
    ): List<NotificationRecord> {
        val now = clockMs()
        val snapshot =
            synchronized(lock) {
                pruneExpiredLocked(now)
                entries.values.filter { e ->
                    e.mode != NotifyMode.ANDROID && (e.androidId == null || e.androidId !in matchedAndroidIds)
                }
            }
        return snapshot.map { e ->
            val data = authorizeData(e, readerWidgetId, canReadNotifications, connections)
            e.toNotificationRecord(authorizedData = data)
        }
    }

    fun reconcileActiveAndroid(activeAndroidIds: Set<Int>) {
        val now = clockMs()
        var changed = false
        synchronized(lock) {
            pruneExpiredLocked(now)
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val e = it.next().value
                val aid = e.androidId
                if (aid != null && e.seenOnAndroid && aid !in activeAndroidIds) {
                    androidIdToKey.remove(aid)
                    it.remove()
                    changed = true
                }
            }
        }
        if (changed) updatesFlow.tryEmit(Unit)
    }

    fun dispatchControl(
        key: String,
        androidId: Int?,
        command: String,
        actionTarget: Value?,
        replyText: String?,
        inputKey: String?,
    ): Value? {
        val now = clockMs()
        val entry =
            synchronized(lock) {
                pruneExpiredLocked(now)
                entries[key] ?: androidId?.let { id -> androidIdToKey[id]?.let { entries[it] } }
            } ?: return null

        if (entry.producer.kind == NotifyProducerKind.TASK && (command == "action" || command == "reply")) {
            return outcomeObj(false, "unavailable", "taskApprovalBlocked")
        }

        return when (command) {
            "open" -> {
                dispatchOwnerEvent(entry.scopedKey, entry.revision, entry.generation, "tap", null, null, null, consume = entry.autoCancel)
                outcomeObj(true, "dispatched")
            }
            "dismiss" -> {
                if (entry.ongoing) return outcomeObj(false, "unavailable", "notClearable")
                dispatchOwnerEvent(entry.scopedKey, entry.revision, entry.generation, "dismiss", null, null, null, consume = true)
                outcomeObj(true, "dispatched")
            }
            "action" -> {
                val act = resolveAction(entry.actions, actionTarget, wantReply = false)
                    ?: return outcomeObj(false, "stale", "changed")
                if (act.reply) return outcomeObj(false, "unavailable", "unsupported")
                dispatchOwnerEvent(entry.scopedKey, entry.revision, entry.generation, "action", act.id, null, null, consume = entry.autoCancel)
                outcomeObj(true, "dispatched")
            }
            "reply" -> {
                val text = replyText?.takeIf { it.isNotBlank() } ?: return outcomeObj(false, "failed", "invalidInput")
                val act = resolveAction(entry.actions, actionTarget, wantReply = true)
                    ?: return outcomeObj(false, "stale", "changed")
                if (!act.reply && text !in act.choices) return outcomeObj(false, "failed", "invalidInput")
                dispatchOwnerEvent(entry.scopedKey, entry.revision, entry.generation, "reply", act.id, text, inputKey ?: act.inputKey, consume = entry.autoCancel)
                outcomeObj(true, "dispatched")
            }
            else -> outcomeObj(false, "failed", "invalidInput")
        }
    }

    private fun resolveAction(
        actions: List<NotifyAction>,
        target: Value?,
        wantReply: Boolean,
    ): NotifyAction? =
        when (target) {
            null, Null -> if (wantReply) actions.firstOrNull { it.reply || it.choices.isNotEmpty() } else null
            is Num -> actions.getOrNull(target.v.toInt())
            is Str -> actions.firstOrNull { it.id == target.v }
            else -> null
        }

    fun dispatchOwnerEvent(
        scopedKey: String,
        revision: Long,
        generation: Long,
        kind: String,
        actionId: String?,
        replyText: String?,
        inputKey: String?,
        consume: Boolean,
    ) {
        val entry =
            synchronized(lock) {
                val cur = entries[scopedKey] ?: return
                if (cur.revision != revision || cur.generation != generation) return
                if (consume) {
                    entries.remove(scopedKey)
                    if (cur.androidId != null) androidIdToKey.remove(cur.androidId)
                }
                cur
            }
        if (consume) {
            hub.cancelByKey(backend, scopedKey)
            updatesFlow.tryEmit(Unit)
        }
        val event =
            Obj(
                buildMap {
                    put("id", Str(entry.logicalId))
                    put("revision", Num(entry.revision.toDouble()))
                    put("kind", Str(kind))
                    put("origin", Str(entry.producer.kind.wire))
                    put("actionId", actionId?.let(::Str) ?: Null)
                    put("reply", replyText?.let(::Str) ?: Null)
                    put("inputKey", inputKey?.let(::Str) ?: Null)
                },
            )
        onOwnerEvent(entry.producer, event)
    }

    private fun pruneExpiredLocked(now: Long) {
        val expired = mutableListOf<PublishedNotificationEntry>()
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next().value
            val exp = e.expiresAtMs
            if (exp != null && now >= exp) {
                if (e.androidId != null) androidIdToKey.remove(e.androidId)
                it.remove()
                expired += e
            }
        }
        for (e in expired) {
            hub.cancelByKey(backend, e.scopedKey)
        }
    }

    private data class ParsedSpec(
        val logicalId: String,
        val mode: NotifyMode,
        val channel: String,
        val channelName: String,
        val urgency: NotifyUrgency,
        val title: String,
        val text: String,
        val subText: String?,
        val summaryText: String?,
        val bigText: String?,
        val lines: List<String>,
        val messages: List<NotifyStyle.ConversationMessage>,
        val progress: NotificationProgressRecord?,
        val actions: List<NotifyAction>,
        val ongoing: Boolean,
        val silent: Boolean,
        val autoCancel: Boolean,
        val onlyAlertOnce: Boolean,
        val group: String?,
        val category: String?,
        val timeoutMs: Long?,
        val largeIcon: Bitmap?,
        val style: NotifyStyle,
        val fallbackFrom: String?,
        val fallbackReason: String?,
        val privateData: Value?,
        val exposedKeys: Set<String>?,
        val warnings: List<String>,
    )

    private data class ParseResult(
        val spec: ParsedSpec? = null,
        val logicalId: String? = null,
        val mode: NotifyMode = NotifyMode.ANDROID,
        val error: String? = null,
    )

    private fun parsePublishArgs(
        producer: NotifyProducer,
        args: List<Value>,
        imageLoader: (String) -> Bitmap?,
        wallNow: Long,
    ): ParseResult {
        val first = args.getOrNull(0) ?: return ParseResult(error = "invalidTitle")
        if (first !is Obj) {
            val title = first.textOrNull()?.takeIf { it.isNotBlank() } ?: return ParseResult(error = "invalidTitle")
            val text = args.getOrNull(1).textOrNull().orEmpty()
            val logicalId = "oneshot:${nextOneShot++}"
            return ParseResult(
                spec =
                    ParsedSpec(
                        logicalId = logicalId,
                        mode = NotifyMode.ANDROID,
                        channel = WIDGETS_CHANNEL,
                        channelName = channelTitle,
                        urgency = NotifyUrgency.NORMAL,
                        title = title,
                        text = text,
                        subText = null,
                        summaryText = null,
                        bigText = null,
                        lines = emptyList(),
                        messages = emptyList(),
                        progress = null,
                        actions = emptyList(),
                        ongoing = false,
                        silent = false,
                        autoCancel = true,
                        onlyAlertOnce = false,
                        group = null,
                        category = null,
                        timeoutMs = null,
                        largeIcon = null,
                        style = NotifyStyle.Standard,
                        fallbackFrom = null,
                        fallbackReason = null,
                        privateData = null,
                        exposedKeys = null,
                        warnings = emptyList(),
                    ),
            )
        }

        val f = first.fields
        val modeRaw = f["mode"].textOrNull()
        val mode = NotifyMode.parse(modeRaw) ?: return ParseResult(error = "invalidMode")
        val logicalId = f["id"].textOrNull()?.takeIf { it.isNotBlank() }?.take(MAX_ID_LEN) ?: "oneshot:${nextOneShot++}"
        val title = f["title"].textOrNull()?.takeIf { it.isNotBlank() } ?: return ParseResult(logicalId = logicalId, mode = mode, error = "invalidTitle")
        val text = f["text"].textOrNull().orEmpty()
        val subText = f["subText"].textOrNull()
        val summaryText = f["summaryText"].textOrNull()
        val bigText = f["bigText"].textOrNull()
        val group = f["group"].textOrNull()?.takeIf { it.isNotBlank() }?.take(MAX_ID_LEN)
        val category = f["category"].textOrNull()?.takeIf { it.isNotBlank() }
        val ongoing = (f["ongoing"] as? Bool)?.v ?: false
        val silent = (f["silent"] as? Bool)?.v ?: false
        val autoCancel = (f["autoCancel"] as? Bool)?.v ?: !ongoing
        val onlyAlertOnce = (f["onlyAlertOnce"] as? Bool)?.v ?: false

        val timeoutSec = f["timeout"]?.num()
        if (timeoutSec != null && (!timeoutSec.isFinite() || timeoutSec < 0.0)) {
            return ParseResult(logicalId = logicalId, mode = mode, error = "invalidTimeout")
        }
        val timeoutMs = timeoutSec?.takeIf { it > 0.0 }?.let { (it * 1000.0).toLong() }

        val (channel, urgency) = parseChannel(f["channel"].textOrNull(), f["importance"].textOrNull())

        val lines =
            (f["lines"] as? Lst)?.items?.mapNotNull { it.textOrNull()?.takeIf { s -> s.isNotBlank() } }?.take(MAX_LINES).orEmpty()

        val progress =
            when (val p = f["progress"]) {
                null, Null -> null
                is Num -> {
                    if (!p.v.isFinite() || p.v < 0.0) return ParseResult(logicalId = logicalId, mode = mode, error = "invalidProgress")
                    val max = f["max"]?.num()?.roundToInt() ?: 100
                    val value = p.v.roundToInt()
                    if (max < 0 || value > max) return ParseResult(logicalId = logicalId, mode = mode, error = "invalidProgress")
                    NotificationProgressRecord(value = value, max = max, indeterminate = false)
                }
                is Obj -> {
                    val ind = (p.fields["indeterminate"] as? Bool)?.v ?: false
                    val max = p.fields["max"]?.num()?.roundToInt() ?: 100
                    val value = p.fields["value"]?.num()?.roundToInt() ?: 0
                    if (max < 0 || (!ind && (value < 0 || (max > 0 && value > max)))) {
                        return ParseResult(logicalId = logicalId, mode = mode, error = "invalidProgress")
                    }
                    NotificationProgressRecord(value = value, max = max, indeterminate = ind)
                }
                else -> return ParseResult(logicalId = logicalId, mode = mode, error = "invalidProgress")
            }

        val rawMessages = (f["messages"] as? Lst)?.items.orEmpty().takeLast(MAX_MESSAGES)
        val styleMessages = ArrayList<NotifyStyle.ConversationMessage>(rawMessages.size)
        for (m in rawMessages) {
            val mf = (m as? Obj)?.fields ?: continue
            val mText = mf["text"].textOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val sender = mf["sender"].textOrNull().orEmpty()
            val timeMs = mf["time"]?.num()?.let { (it * 1000.0).toLong() } ?: wallNow
            val isSelf = (mf["self"] as? Bool)?.v ?: false
            styleMessages += NotifyStyle.ConversationMessage(sender = sender, text = mText, timeMs = timeMs, isSelf = isSelf)
        }
        val conversationTitle = f["conversationTitle"].textOrNull() ?: f["person"].textOrNull()

        val actions = ArrayList<NotifyAction>(MAX_ACTIONS)
        for (a in (f["actions"] as? Lst)?.items.orEmpty().take(MAX_ACTIONS)) {
            val af = (a as? Obj)?.fields ?: return ParseResult(logicalId = logicalId, mode = mode, error = "invalidAction")
            val aid = af["id"].textOrNull()?.takeIf { it.isNotBlank() } ?: return ParseResult(logicalId = logicalId, mode = mode, error = "invalidAction")
            val alabel = af["label"].textOrNull()?.takeIf { it.isNotBlank() }
                ?: af["title"].textOrNull()?.takeIf { it.isNotBlank() }
                ?: return ParseResult(logicalId = logicalId, mode = mode, error = "invalidAction")
            val reply = (af["reply"] as? Bool)?.v ?: false
            val replyLabel = af["replyLabel"].textOrNull()
            val choices = (af["choices"] as? Lst)?.items?.mapNotNull { it.textOrNull()?.takeIf { s -> s.isNotBlank() } }?.take(10).orEmpty()
            val inputKey = af["inputKey"].textOrNull()?.takeIf { it.isNotBlank() }
            val semantic = af["semantic"].textOrNull()?.takeIf { it.isNotBlank() }
            actions += NotifyAction(id = aid, label = alabel, reply = reply, replyLabel = replyLabel, choices = choices, inputKey = inputKey, semantic = semantic)
        }

        val dataCheck = NotificationDataValidator.validate(f["data"])
        if (!dataCheck.ok) {
            return ParseResult(logicalId = logicalId, mode = mode, error = dataCheck.reason ?: "invalidData")
        }

        val exposedKeys =
            (f["expose"] as? Lst)?.items?.mapNotNull { it.textOrNull()?.takeIf { s -> s.isNotBlank() } }?.toSet()

        val warnings = mutableListOf<String>()
        val imageSrc = f["image"].textOrNull()?.takeIf { it.isNotBlank() }
        val loadedBitmap =
            if (imageSrc != null) {
                val raw = runCatching { imageLoader(imageSrc) }.getOrNull()
                if (raw != null && !raw.isRecycled) downscaleBitmap(raw, MAX_IMAGE_SIDE) else {
                    warnings += "imageUnavailable"
                    null
                }
            } else {
                null
            }

        val resolution =
            NotificationStyleCapabilities.resolve(
                requestedKind = f["style"].textOrNull(),
                producerKind = producer.kind,
                sdkInt = sdkInt,
                text = text,
                bigText = bigText,
                lines = lines,
                summaryText = summaryText,
                picture = loadedBitmap,
                messages = styleMessages,
                conversationTitle = conversationTitle,
                progress = progress,
            )
        if (resolution.fallbackReason != null) warnings += resolution.fallbackReason

        val largeIconSrc = f["icon"].textOrNull()?.takeIf { it.isNotBlank() }
        val largeIcon =
            if (largeIconSrc != null) {
                runCatching { imageLoader(largeIconSrc) }.getOrNull()?.takeIf { !it.isRecycled }?.let { downscaleBitmap(it, MAX_IMAGE_SIDE) }
            } else {
                null
            }

        return ParseResult(
            spec =
                ParsedSpec(
                    logicalId = logicalId,
                    mode = mode,
                    channel = channel,
                    channelName = channelTitle,
                    urgency = urgency,
                    title = title,
                    text = text,
                    subText = subText,
                    summaryText = summaryText,
                    bigText = bigText,
                    lines = lines,
                    messages = styleMessages,
                    progress = progress,
                    actions = actions,
                    ongoing = ongoing,
                    silent = silent,
                    autoCancel = autoCancel,
                    onlyAlertOnce = onlyAlertOnce,
                    group = group,
                    category = category,
                    timeoutMs = timeoutMs,
                    largeIcon = largeIcon,
                    style = resolution.style,
                    fallbackFrom = resolution.fallbackFrom,
                    fallbackReason = resolution.fallbackReason,
                    privateData = dataCheck.value,
                    exposedKeys = exposedKeys,
                    warnings = warnings,
                ),
        )
    }

    private fun parseChannel(
        channel: String?,
        importance: String?,
    ): Pair<String, NotifyUrgency> =
        when (importance?.lowercase() ?: channel?.lowercase()) {
            "low", "widgets-low" -> "widgets-low" to NotifyUrgency.LOW
            "high", "widgets-high" -> "widgets-high" to NotifyUrgency.HIGH
            else -> (channel?.takeIf { it.isNotBlank() } ?: WIDGETS_CHANNEL) to NotifyUrgency.NORMAL
        }

    private fun downscaleBitmap(
        bitmap: Bitmap,
        maxSide: Int,
    ): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = maxOf(w, h)
        if (longest <= maxSide || w <= 0 || h <= 0) return bitmap
        val ratio = maxSide.toFloat() / longest.toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, nw, nh, true)
    }

    private fun failureResult(
        id: String,
        revision: Long,
        reason: String,
        mode: NotifyMode,
    ): Value {
        val res = NotifyDestinationResult(ok = false, status = "failed", reason = reason).toValue()
        return Obj(
            mapOf(
                "ok" to FALSE,
                "id" to Str(id),
                "revision" to Num(revision.toDouble()),
                "android" to if (mode != NotifyMode.INTERNAL) res else Null,
                "internal" to if (mode != NotifyMode.ANDROID) res else Null,
                "warnings" to Lst(listOf(Str(reason))),
            ),
        )
    }

    private fun outcomeObj(
        ok: Boolean,
        status: String,
        reason: String? = null,
    ): Value =
        Obj(
            buildMap {
                put("ok", bool(ok))
                put("status", Str(status))
                if (reason != null) put("reason", Str(reason))
            },
        )

    private fun importanceName(importance: Int): String =
        when (importance) {
            android.app.NotificationManager.IMPORTANCE_LOW -> "low"
            android.app.NotificationManager.IMPORTANCE_HIGH -> "high"
            else -> "default"
        }

    private fun pruneWindow(
        queue: ArrayDeque<Long>,
        now: Long,
        windowMs: Long,
    ) {
        while (queue.isNotEmpty() && now - queue.first() > windowMs) {
            queue.removeFirst()
        }
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )

    companion object {
        const val WIDGETS_CHANNEL = "widgets"
        const val PORT_NOTIFICATIONS = "notifications"
        const val PORT_NOTIFICATION_DATA = "notificationData"
        private const val MAX_ID_LEN = 128
        private const val MAX_LINES = 7
        private const val MAX_MESSAGES = 20
        private const val MAX_ACTIONS = 3
        private const val MAX_IMAGE_SIDE = 540
        private const val WINDOW_MS = 2_000L
        private const val MAX_NEW_PER_WINDOW = 8
        private const val MAX_UPDATES_PER_WINDOW = 20
    }
}
