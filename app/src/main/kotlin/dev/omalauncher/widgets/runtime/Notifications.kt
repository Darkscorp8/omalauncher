package dev.omalauncher.widgets.runtime

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Build
import android.os.UserHandle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import dev.omalauncher.apps.AppLabels
import dev.omalauncher.widgets.WidgetConnections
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
import dev.omalauncher.widgets.lang.textOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlin.math.floor

class Notifications(
    private val context: Context,
    private val media: Media,
    private val profile: (UserHandle) -> String?,
) {
    internal var published: PublishedNotificationStore? = null
    internal var connections: WidgetConnections? = null
    private val worker = Dispatchers.Default.limitedParallelism(1)

    private val labels = AppLabels(context)

    private val shownButtons = ShownButtons()

    private val store = NotificationSnapshotStore()

    private val images = NotificationImageCache<Bitmap> { it.allocationByteCount.toLong() }

    private fun active(listener: MediaListener): List<StatusBarNotification> {
        val all = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
        val hidden = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY
        return all.filter { it.notification.flags and hidden == 0 && (title(it) != null || text(it) != null) }.sortedByDescending { it.postTime }
    }

    private fun title(sbn: StatusBarNotification) = extra(sbn, Notification.EXTRA_TITLE)

    private fun text(sbn: StatusBarNotification) = extra(sbn, Notification.EXTRA_TEXT)

    // Another app's extras can fail to unparcel; such a notification has no title or text, so it isn't listed.
    private fun extra(
        sbn: StatusBarNotification,
        name: String,
    ) = runCatching { sbn.notification.extras.getCharSequence(name) }.getOrNull()?.toString()?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private fun sender(sbn: StatusBarNotification) =
        runCatching { sbn.notification.extras.getParcelable<ApplicationInfo>(EXTRA_APP_INFO) }.getOrNull()

    fun value(): Value = value(null)

    fun value(
        arg: Value?,
        readerWidgetId: String? = null,
        canReadNotifications: Boolean = true,
    ): Value {
        val listener = MediaListener.connected
        val available = media.granted && listener != null
        if (arg == null) {
            val shown = if (listener != null && available) active(listener) else emptyList()
            shownButtons.show(shown.associate { it.key to actions(it).map(::button) })
            val items = shown.take(MAX_ITEMS).mapNotNull { sbn -> runCatching { item(sbn) }.getOrNull() }
            return Obj(mapOf("available" to bool(available), "count" to Num(shown.size.toDouble()), "items" to Lst(items)))
        }
        refreshStore(listener, readerWidgetId, canReadNotifications)
        return store.feed(NotificationFeedOptions.from(arg))
    }

    private fun refreshStore(
        listener: MediaListener?,
        readerWidgetId: String? = null,
        canReadNotifications: Boolean = true,
    ): List<StatusBarNotification> {
        val granted = media.granted
        val connected = granted && listener != null
        val raw = if (connected && listener != null) runCatching { listener.activeNotifications }.getOrNull().orEmpty().toList() else emptyList()
        val rankingMap = if (connected && listener != null) runCatching { listener.currentRanking }.getOrNull() else null
        val matchedAndroidIds = HashSet<Int>()
        val ownPkg = context.packageName
        val pub = published
        val records =
            raw.mapNotNull { sbn ->
                runCatching {
                    val base = recordOf(sbn, rankingMap)
                    val matched =
                        if (sbn.packageName == ownPkg && pub != null) {
                            pub.recordForAndroidId(sbn.id, readerWidgetId, canReadNotifications, connections)?.also {
                                matchedAndroidIds += sbn.id
                            }
                        } else {
                            null
                        }
                    if (matched != null) {
                        val authorizedData = pub?.authorizeData(matched, readerWidgetId, canReadNotifications, connections) ?: Null
                        base.copy(
                            origin = matched.producer.kind.wire,
                            logicalId = matched.logicalId,
                            revision = matched.revision,
                            destination = matched.destinationValue(),
                            privateData = authorizedData,
                        )
                    } else {
                        base
                    }
                }.getOrNull()
            }.toMutableList()
        if (connected && pub != null) {
            pub.reconcileActiveAndroid(raw.filter { it.packageName == ownPkg }.mapTo(HashSet()) { it.id })
        }
        if (pub != null) {
            records += pub.internalRecords(readerWidgetId, canReadNotifications, connections, matchedAndroidIds)
        }
        if (connected) {
            shownButtons.show(raw.associate { it.key to actions(it).map(::button) })
        } else {
            shownButtons.show(emptyMap())
        }
        if (records.isEmpty()) images.clear()
        store.update(granted = granted, connected = connected, records = records)
        return raw
    }

    private fun recordOf(
        sbn: StatusBarNotification,
        rankingMap: RankingMap?,
    ): NotificationRecord {
        val n = sbn.notification
        val flags = n.flags
        val extras = n.extras
        val titleRaw = runCatching { extras.getCharSequence(Notification.EXTRA_TITLE) }.getOrNull()
        val textRaw = runCatching { extras.getCharSequence(Notification.EXTRA_TEXT) }.getOrNull()
        val channel = n.channelId?.takeIf { it.isNotEmpty() }
        val ranking =
            rankingMap?.let {
                val out = Ranking()
                if (it.getRanking(sbn.key, out)) out else null
            }
        val actionRecords =
            actions(sbn).mapIndexed { idx, a ->
                val inputs =
                    a.remoteInputs.orEmpty().map { ri ->
                        NotificationInputRecord(
                            key = ri.resultKey.orEmpty(),
                            label = ri.label?.toString()?.takeIf { it.isNotBlank() },
                            freeForm = ri.allowFreeFormInput,
                            choices = ri.choices.orEmpty().mapNotNull { c -> c?.toString()?.takeIf { it.isNotBlank() } },
                        )
                    }
                val hasFreeForm = inputs.any { it.freeForm }
                val choices = inputs.flatMap { it.choices }
                val inputMode =
                    when {
                        hasFreeForm && choices.isNotEmpty() -> "both"
                        hasFreeForm -> "freeForm"
                        choices.isNotEmpty() -> "choices"
                        else -> "none"
                    }
                val actionTitle = a.title?.toString().orEmpty()
                NotificationActionRecord(
                    index = idx,
                    id = "${sbn.postTime}:$idx:$actionTitle:$hasFreeForm",
                    title = actionTitle,
                    reply = hasFreeForm,
                    inputMode = inputMode,
                    inputs = inputs,
                    choices = choices,
                    semantic = semanticName(a.semanticAction),
                    contextual = a.isContextual,
                )
            }
        val progressMax = runCatching { extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) }.getOrDefault(0)
        val progressVal = runCatching { extras.getInt(Notification.EXTRA_PROGRESS, 0) }.getOrDefault(0)
        val progressInd = runCatching { extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) }.getOrDefault(false)
        val progress =
            if (progressMax > 0 || progressInd) {
                NotificationProgressRecord(value = progressVal, max = progressMax, indeterminate = progressInd)
            } else {
                null
            }
        val lines =
            runCatching { extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) }
                .getOrNull()
                ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
                ?.take(MAX_DETAIL_LINES)
                .orEmpty()
        val messages = extractMessages(extras)
        return NotificationRecord(
            key = sbn.key,
            id = sbn.id,
            tag = sbn.tag,
            packageName = sbn.packageName,
            appName = labels.get(sbn.packageName, sender(sbn)),
            profile = profile(sbn.user),
            title = titleRaw?.toString()?.takeIf { it.isNotBlank() }.orEmpty(),
            text = textRaw?.toString()?.takeIf { it.isNotBlank() }.orEmpty(),
            postTimeMs = sbn.postTime,
            whenMs = n.`when`,
            clearable = sbn.isClearable,
            ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0,
            foreground = flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            summary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
            groupKey = sbn.groupKey,
            group = n.group?.takeIf { it.isNotEmpty() },
            sortKey = n.sortKey?.takeIf { it.isNotEmpty() },
            category = n.category?.takeIf { it.isNotEmpty() },
            channel = channel,
            shortcut = n.shortcutId?.takeIf { it.isNotEmpty() },
            rank = ranking?.rank,
            importance = ranking?.importance?.let(::importanceName),
            silent = ranking?.let { it.isAmbient || it.importance <= NotificationManager.IMPORTANCE_LOW },
            badge = countsForDot(flags, channel, titleRaw, textRaw) && (ranking?.canShowBadge() != false),
            subText = extra(sbn, Notification.EXTRA_SUB_TEXT),
            summaryText = extra(sbn, Notification.EXTRA_SUMMARY_TEXT),
            bigText = extra(sbn, Notification.EXTRA_BIG_TEXT),
            lines = lines,
            messages = messages,
            progress = progress,
            actions = actionRecords,
            imageLoader = { extractBitmap(sbn) },
        )
    }

    @Suppress("DEPRECATION")
    private fun extractMessages(extras: Bundle): List<NotificationMessageRecord> {
        val raw = runCatching { extras.getParcelableArray(Notification.EXTRA_MESSAGES) }.getOrNull() ?: return emptyList()
        val selfPerson =
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
                } else {
                    extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON)
                }
            }.getOrNull()
        val selfName = selfPerson?.name?.toString() ?: runCatching { extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString() }.getOrNull()
        if (Build.VERSION.SDK_INT >= 30) {
            val parsed = runCatching { Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw) }.getOrNull().orEmpty()
            return parsed.takeLast(MAX_DETAIL_MESSAGES).mapNotNull { m ->
                val msgText = m.text?.toString()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val senderName = m.senderPerson?.name?.toString() ?: m.sender?.toString() ?: ""
                val isSelf =
                    when {
                        selfPerson?.key != null && m.senderPerson?.key != null -> selfPerson.key == m.senderPerson?.key
                        selfName != null && senderName.isNotEmpty() -> selfName == senderName
                        else -> null
                    }
                NotificationMessageRecord(
                    sender = senderName,
                    text = msgText,
                    timeSec = floor(m.timestamp / 1000.0),
                    isSelf = isSelf,
                )
            }
        }
        return raw.filterIsInstance<Bundle>().takeLast(MAX_DETAIL_MESSAGES).mapNotNull { b ->
            val msgText = b.getCharSequence("text")?.toString()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val senderPerson = b.getParcelable<Person>("sender_person")
            val senderName = senderPerson?.name?.toString() ?: b.getCharSequence("sender")?.toString() ?: ""
            val isSelf =
                when {
                    selfPerson?.key != null && senderPerson?.key != null -> selfPerson.key == senderPerson.key
                    selfName != null && senderName.isNotEmpty() -> selfName == senderName
                    else -> null
                }
            NotificationMessageRecord(
                sender = senderName,
                text = msgText,
                timeSec = floor(b.getLong("time", 0L) / 1000.0),
                isSelf = isSelf,
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun extractBitmap(sbn: StatusBarNotification): Bitmap? {
        val extras = sbn.notification.extras
        val picture =
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
                } else {
                    extras.getParcelable(Notification.EXTRA_PICTURE)
                }
            }.getOrNull()
        if (picture != null && !picture.isRecycled) return picture
        val icon: Icon = sbn.notification.getLargeIcon() ?: return null
        val drawable = runCatching { icon.loadDrawable(context) }.getOrNull() ?: return null
        return drawableToBitmap(drawable)
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        if (drawable is BitmapDrawable) {
            return drawable.bitmap?.takeIf { !it.isRecycled }
        }
        val w = drawable.intrinsicWidth.coerceIn(1, 540)
        val h = drawable.intrinsicHeight.coerceIn(1, 540)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bmp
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

    private fun item(sbn: StatusBarNotification): Value {
        val kind = profile(sbn.user)
        return Obj(
            mapOf(
                "key" to Str(sbn.key),
                "app" to Str(labels.get(sbn.packageName, sender(sbn))),
                "package" to Str(sbn.packageName),
                "profile" to (kind?.let(::Str) ?: Null),
                "icon" to Str("app:" + sbn.packageName + (kind?.let { "@$it" } ?: "")),
                "title" to Str(title(sbn).orEmpty()),
                "text" to Str(text(sbn).orEmpty()),
                "time" to Num(floor(sbn.postTime / 1000.0)),
                "clearable" to bool(sbn.isClearable),
                "actions" to Lst(actions(sbn).map { action(button(it)) }),
            ),
        )
    }

    private fun actions(sbn: StatusBarNotification): List<Notification.Action> = sbn.notification.actions.orEmpty().toList()

    private fun replies(a: Notification.Action) = a.remoteInputs.orEmpty().any { it.allowFreeFormInput }

    private fun canAcceptInput(a: Notification.Action) =
        a.remoteInputs.orEmpty().any { it.allowFreeFormInput || !it.choices.isNullOrEmpty() }

    private fun button(a: Notification.Action) = ShownButton(a.title?.toString().orEmpty(), replies(a))

    private fun action(b: ShownButton) = Obj(mapOf("title" to Str(b.title), "reply" to bool(b.reply)))

    fun updates(
        arg: Value? = null,
        readerWidgetId: String? = null,
        canReadNotifications: () -> Boolean = { true },
    ): Flow<Value> {
        val sources =
            buildList {
                add(MediaListener.changes)
                published?.let { add(it.updates) }
                connections?.let { add(it.changes) }
            }
        return sources.merge().map { withContext(worker) { value(arg, readerWidgetId, canReadNotifications()) } }.distinctUntilChanged()
    }

    fun read(
        args: List<Value>,
        readerWidgetId: String? = null,
        canReadNotifications: Boolean = true,
    ): Value {
        val op = args.getOrNull(0).textOrNull() ?: return Null
        val listener = MediaListener.connected
        return when (op) {
            "page" -> {
                val cursor = args.getOrNull(1).textOrNull() ?: return store.page("", 0)
                val limit = args.getOrNull(2)?.num()?.toInt() ?: NotificationFeedOptions.DEFAULT_LIMIT
                store.page(cursor, limit)
            }
            "detail" -> {
                val key = args.getOrNull(1).textOrNull() ?: return Obj(mapOf("available" to FALSE, "status" to Str("missing")))
                refreshStore(listener, readerWidgetId, canReadNotifications)
                store.detail(key) { record ->
                    record.imageLoader?.invoke()?.let { bmp ->
                        images.put(record.key, record.profile, record.postTimeMs, downscaleBitmap(bmp, 540))
                    }
                }
            }
            else -> Null
        }
    }

    fun image(src: String): Bitmap? = images.get(src)

    fun control(
        command: String,
        key: String?,
        arg: Value?,
    ) {
        val args = listOfNotNull(Str(command), key?.let(::Str) ?: if (arg != null) Null else null, arg)
        controlWithOutcome(args)
    }

    fun controlWithOutcome(args: List<Value>): Value {
        val command = args.getOrNull(0).textOrNull() ?: return outcome(false, "failed", "invalidInput")
        val listener = MediaListener.connected
        val targetKey = args.getOrNull(1).textOrNull()
        val pub = published
        if (targetKey != null && pub != null) {
            val sbnMatch =
                if (media.granted && listener != null) {
                    runCatching { listener.getActiveNotifications(arrayOf(targetKey)) }.getOrNull()?.firstOrNull()
                        ?.takeIf { it.packageName == context.packageName }
                } else {
                    null
                }
            val actionTarget = if (command == "reply") args.getOrNull(3) else args.getOrNull(2)
            val replyText = if (command == "reply") args.getOrNull(2).textOrNull() else null
            val inputKey = if (command == "reply") args.getOrNull(4).textOrNull() else null
            val pubResult = pub.dispatchControl(targetKey, sbnMatch?.id, command, actionTarget, replyText, inputKey)
            if (pubResult != null) return pubResult
        }
        if (!media.granted) {
            media.openAccessSettings()
            return outcome(false, "unavailable", "denied")
        }
        if (listener == null) {
            media.reconnect()
            return outcome(false, "unavailable", "disconnected")
        }
        if (command == "clear") {
            listener.cancelAllNotifications()
            images.clear()
            return outcome(true, "dispatched")
        }
        if (command == "snoozeAll") {
            val ms = snoozeMs(args.getOrNull(1).textOrNull()?.toDoubleOrNull() ?: args.getOrNull(1)?.num())
                ?: return outcome(false, "failed", "invalidInput")
            var acted = 0
            for (sbn in active(listener)) {
                if (sbn.isClearable && runCatching { listener.snoozeNotification(sbn.key, ms) }.isSuccess) acted++
            }
            return outcome(acted > 0, if (acted > 0) "dispatched" else "unavailable", if (acted > 0) null else "notClearable")
        }
        if (command == "dismissMany" || command == "snoozeMany") {
            val targets = parseTargets(args.getOrNull(1)) ?: return outcome(false, "failed", "invalidInput")
            val snoozeDuration =
                if (command == "snoozeMany") {
                    snoozeMs(args.getOrNull(2)?.num()) ?: return outcome(false, "failed", "invalidInput")
                } else {
                    0L
                }
            val activeByKey = runCatching { listener.activeNotifications }.getOrNull().orEmpty().associateBy { it.key }
            var acted = 0
            var skipped = 0
            for (target in targets) {
                val sbn = activeByKey[target.key]
                val timeMatches = target.timeSec == null || floor((sbn?.postTime ?: -1L) / 1000.0) == floor(target.timeSec)
                if (sbn == null || !timeMatches || !sbn.isClearable) {
                    skipped++
                    continue
                }
                val ok =
                    if (command == "dismissMany") {
                        runCatching { listener.cancelNotification(sbn.key) }.isSuccess.also { if (it) images.revokeKey(sbn.key) }
                    } else {
                        runCatching { listener.snoozeNotification(sbn.key, snoozeDuration) }.isSuccess
                    }
                if (ok) acted++ else skipped++
            }
            val status =
                when {
                    acted > 0 -> "dispatched"
                    targets.isEmpty() -> "failed"
                    else -> "stale"
                }
            return Obj(
                mapOf(
                    "ok" to bool(acted > 0),
                    "status" to Str(status),
                    "requested" to Num(targets.size.toDouble()),
                    "acted" to Num(acted.toDouble()),
                    "skipped" to Num(skipped.toDouble()),
                ),
            )
        }
        // Android has no unsnooze for apps, but snoozing a snoozed one again replaces its time: a moment, and it's back.
        if (command == "unsnooze" || command == "unsnoozeAll") {
            val key = args.getOrNull(1).textOrNull()
            val snoozed = runCatching { listener.snoozedNotifications }.getOrNull().orEmpty()
            var acted = 0
            for (sbn in snoozed) {
                if (command == "unsnoozeAll" || sbn.key == key) {
                    if (runCatching { listener.snoozeNotification(sbn.key, UNSNOOZE_MS) }.isSuccess) acted++
                }
            }
            return outcome(acted > 0, if (acted > 0) "dispatched" else "stale", if (acted > 0) null else "missing")
        }
        val key = args.getOrNull(1).textOrNull() ?: return outcome(false, "stale", "missing")
        val sbn = runCatching { listener.getActiveNotifications(arrayOf(key)) }.getOrNull()?.firstOrNull()
            ?: return outcome(false, "stale", "missing")
        return when (command) {
            "open" -> {
                if (send(sbn.notification.contentIntent)) {
                    autoCancel(listener, sbn)
                    outcome(true, "dispatched")
                } else {
                    outcome(false, "failed", "sendFailed")
                }
            }
            "dismiss" -> {
                if (!sbn.isClearable) return outcome(false, "unavailable", "notClearable")
                listener.cancelNotification(sbn.key)
                images.revokeKey(sbn.key)
                outcome(true, "dispatched")
            }
            "snooze" -> {
                val ms = snoozeMs(args.getOrNull(2)?.num()) ?: return outcome(false, "failed", "invalidInput")
                if (!sbn.isClearable) return outcome(false, "unavailable", "notClearable")
                if (runCatching { listener.snoozeNotification(sbn.key, ms) }.isSuccess) outcome(true, "dispatched") else outcome(false, "failed", "sendFailed")
            }
            "action" -> {
                val buttons = actions(sbn)
                val target = args.getOrNull(2)
                val action =
                    when (target) {
                        is Num -> {
                            val i = target.v.toInt()
                            if (!shownButtons.stillAt(sbn.key, i, buttons.map(::button))) return outcome(false, "stale", "changed")
                            buttons[i]
                        }
                        is Str -> {
                            val idx = findActionById(sbn, buttons, target.v) ?: return outcome(false, "stale", "changed")
                            buttons[idx]
                        }
                        else -> return outcome(false, "failed", "invalidInput")
                    }
                if (replies(action)) return outcome(false, "unavailable", "unsupported")
                if (send(action.actionIntent)) outcome(true, "dispatched") else outcome(false, "failed", "sendFailed")
            }
            "reply" -> {
                val text = args.getOrNull(2).textOrNull()?.takeIf { it.isNotBlank() } ?: return outcome(false, "failed", "invalidInput")
                val buttons = actions(sbn)
                val actionArg = args.getOrNull(3)
                val action =
                    when (actionArg) {
                        null, Null -> buttons.firstOrNull(::replies)
                        is Num -> buttons.getOrNull(actionArg.v.toInt())?.takeIf(::canAcceptInput)
                        is Str -> findActionById(sbn, buttons, actionArg.v)?.let { buttons[it] }?.takeIf(::canAcceptInput)
                        else -> null
                    } ?: return outcome(false, "stale", "changed")
                val inputKey = args.getOrNull(4).textOrNull()
                val remotes = action.remoteInputs.orEmpty()
                val primary =
                    if (inputKey != null) {
                        remotes.firstOrNull { it.resultKey == inputKey } ?: return outcome(false, "stale", "changed")
                    } else {
                        remotes.firstOrNull { it.allowFreeFormInput } ?: remotes.firstOrNull { !it.choices.isNullOrEmpty() }
                            ?: return outcome(false, "unavailable", "unsupported")
                    }
                val choices = primary.choices.orEmpty().mapNotNull { it?.toString() }
                if (!primary.allowFreeFormInput && text !in choices) {
                    return outcome(false, "failed", "invalidInput")
                }
                val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                RemoteInput.addResultsToIntent(arrayOf(primary), fill, Bundle().apply { putCharSequence(primary.resultKey, text) })
                // Typed, as from the keyboard: some apps treat a reply picked from suggestions differently.
                val source = if (!primary.allowFreeFormInput) RemoteInput.SOURCE_CHOICE else RemoteInput.SOURCE_FREE_FORM_INPUT
                RemoteInput.setResultsSource(fill, source)
                if (send(action.actionIntent, fill)) outcome(true, "dispatched") else outcome(false, "failed", "sendFailed")
            }
            else -> outcome(false, "failed", "invalidInput")
        }
    }

    private fun findActionById(
        sbn: StatusBarNotification,
        buttons: List<Notification.Action>,
        id: String,
    ): Int? {
        for ((idx, a) in buttons.withIndex()) {
            val candidate = "${sbn.postTime}:$idx:${a.title?.toString().orEmpty()}:${replies(a)}"
            if (candidate == id) return idx
        }
        return null
    }

    private data class TargetRef(
        val key: String,
        val timeSec: Double?,
    )

    private fun parseTargets(value: Value?): List<TargetRef>? {
        val items = (value as? Lst)?.items ?: return null
        return items.mapNotNull { entry ->
            when (entry) {
                is Str -> entry.v.takeIf { it.isNotEmpty() }?.let { TargetRef(it, null) }
                is Obj -> {
                    val k = entry.fields["key"].textOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val t = entry.fields["time"]?.num() ?: entry.fields["postTime"]?.num()
                    TargetRef(k, t)
                }
                else -> null
            }
        }
    }

    private fun outcome(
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

    private val UNSNOOZE_MS = 1000L

    private fun snoozeMs(seconds: Double?) = seconds?.takeIf { it > 0 }?.coerceIn(60.0, 7 * 24 * 3600.0)?.let { (it * 1000).toLong() }

    private fun send(
        intent: PendingIntent?,
        fill: Intent? = null,
    ): Boolean {
        intent ?: return false
        // Since Android 14 the sender has to say that it may start the app.
        val options =
            if (Build.VERSION.SDK_INT >= 34) {
                @Suppress("DEPRECATION")
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
            } else {
                null
            }
        return runCatching { intent.send(context, 0, fill, null, null, null, options) }.isSuccess
    }

    private fun autoCancel(
        listener: MediaListener,
        sbn: StatusBarNotification,
    ) {
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) listener.cancelNotification(sbn.key)
    }

    private fun importanceName(importance: Int): String =
        when (importance) {
            NotificationManager.IMPORTANCE_NONE -> "none"
            NotificationManager.IMPORTANCE_MIN -> "min"
            NotificationManager.IMPORTANCE_LOW -> "low"
            NotificationManager.IMPORTANCE_DEFAULT -> "default"
            NotificationManager.IMPORTANCE_HIGH -> "high"
            NotificationManager.IMPORTANCE_MAX -> "max"
            else -> "unspecified"
        }

    private fun semanticName(semantic: Int): String? =
        when (semantic) {
            Notification.Action.SEMANTIC_ACTION_REPLY -> "reply"
            Notification.Action.SEMANTIC_ACTION_MARK_AS_READ -> "markRead"
            Notification.Action.SEMANTIC_ACTION_MARK_AS_UNREAD -> "markUnread"
            Notification.Action.SEMANTIC_ACTION_DELETE -> "delete"
            Notification.Action.SEMANTIC_ACTION_ARCHIVE -> "archive"
            Notification.Action.SEMANTIC_ACTION_MUTE -> "mute"
            Notification.Action.SEMANTIC_ACTION_UNMUTE -> "unmute"
            Notification.Action.SEMANTIC_ACTION_THUMBS_UP -> "thumbsUp"
            Notification.Action.SEMANTIC_ACTION_THUMBS_DOWN -> "thumbsDown"
            Notification.Action.SEMANTIC_ACTION_CALL -> "call"
            else -> null
        }

    companion object {
        private const val MAX_ITEMS = 50
        private const val EXTRA_APP_INFO = "android.appInfo"
    private const val MAX_DETAIL_LINES = 50
        private const val MAX_DETAIL_MESSAGES = 50
    }
}

internal data class ShownButton(
    val title: String,
    val reply: Boolean,
)

internal class ShownButtons {
    @Volatile
    private var lists: Map<String, List<ShownButton>> = emptyMap()

    fun show(buttons: Map<String, List<ShownButton>>) {
        lists = buttons
    }

    fun stillAt(
        key: String,
        index: Int,
        now: List<ShownButton>,
    ): Boolean {
        val wanted = now.getOrNull(index) ?: return false
        return lists[key]?.getOrNull(index) == wanted
    }
}
