package dev.omalauncher.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import dev.omalauncher.MainActivity
import dev.omalauncher.ProcessTextActivity
import dev.omalauncher.R

enum class NotifyUrgency(
    val importance: Int,
) {
    LOW(NotificationManager.IMPORTANCE_LOW),
    NORMAL(NotificationManager.IMPORTANCE_DEFAULT),
    HIGH(NotificationManager.IMPORTANCE_HIGH),
}

enum class NotifyProducerKind(
    val wire: String,
) {
    WIDGET("widget"),
    LINUX("linux"),
    TASK("task"),
    SERVICE("service"),
}

data class NotifyProducer(
    val kind: NotifyProducerKind,
    val id: String,
    val installationId: String = "default",
    val profile: String = "personal",
) {
    fun scopePrefix(): String = "${kind.wire}:$installationId:$profile:$id"

    fun scopedKey(logicalId: String): String = "${scopePrefix()}:$logicalId"

    fun scopedGroup(group: String): String = "${scopePrefix()}:$group"
}

enum class NotifyMode(
    val wire: String,
) {
    ANDROID("android"),
    INTERNAL("internal"),
    BOTH("both"),
    ;

    companion object {
        fun parse(raw: String?): NotifyMode? =
            when (raw?.lowercase()) {
                null, "android" -> ANDROID
                "internal" -> INTERNAL
                "both" -> BOTH
                else -> null
            }
    }
}

sealed interface NotifyStyle {
    val wire: String

    data object Standard : NotifyStyle {
        override val wire: String = "standard"
    }

    data class BigText(
        val bigText: String,
    ) : NotifyStyle {
        override val wire: String = "text"
    }

    data class Inbox(
        val lines: List<String>,
        val summaryText: String? = null,
    ) : NotifyStyle {
        override val wire: String = "list"
    }

    data class Picture(
        val bitmap: Bitmap?,
        val summaryText: String? = null,
    ) : NotifyStyle {
        override val wire: String = "picture"
    }

    data class ConversationMessage(
        val sender: String,
        val text: String,
        val timeMs: Long,
        val isSelf: Boolean = false,
    )

    data class Conversation(
        val messages: List<ConversationMessage>,
        val title: String? = null,
        val selfName: String = "You",
    ) : NotifyStyle {
        override val wire: String = "conversation"
    }

    data class Progress(
        val value: Int,
        val max: Int,
        val indeterminate: Boolean = false,
    ) : NotifyStyle {
        override val wire: String = "progress"
    }

    data class LiveUpdate(
        val value: Int,
        val max: Int,
        val indeterminate: Boolean = false,
    ) : NotifyStyle {
        override val wire: String = "liveUpdate"
    }

    data object Media : NotifyStyle {
        override val wire: String = "media"
    }

    data object Call : NotifyStyle {
        override val wire: String = "call"
    }
}

data class NotifyDestinationResult(
    val ok: Boolean,
    val status: String,
    val reason: String? = null,
    val androidId: Int? = null,
    val fallback: String? = null,
)

data class NotifyAction(
    val id: String,
    val label: String,
    val launcherWord: String? = null,
    val reply: Boolean = false,
    val replyLabel: String? = null,
    val choices: List<String> = emptyList(),
    val inputKey: String? = null,
    val semantic: String? = null,
    val opensScreen: Boolean = false,
)

data class NotifyRequest(
    val channel: String,
    val channelName: String,
    val title: String,
    val text: String? = null,
    val importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    val key: String? = null,
    val replaceId: Int? = null,
    val group: String? = null,
    val timeoutMs: Long? = null,
    val autoCancel: Boolean = true,
    val onlyAlertOnce: Boolean = false,
    val smallIconRes: Int = R.drawable.ic_notification,
    val largeIcon: Bitmap? = null,
    val actions: List<NotifyAction> = emptyList(),
    val tapTarget: PendingIntent? = null,
    val onTap: (() -> Unit)? = null,
    val onAction: ((String) -> Unit)? = null,
    val onDismiss: (() -> Unit)? = null,
    val producer: NotifyProducer? = null,
    val logicalId: String? = null,
    val revision: Long = 0L,
    val style: NotifyStyle = NotifyStyle.Standard,
    val ongoing: Boolean = false,
    val silent: Boolean = false,
    val subText: String? = null,
    val summaryText: String? = null,
    val category: String? = null,
    val onReply: ((actionId: String, text: String, inputKey: String?) -> Unit)? = null,
    val promote: Boolean = false,
    val shortText: String? = null,
    val bubble: NotifyBubble? = null,
)

enum class ChannelState {
    OK,
    BLOCKED,
}

interface NotifyBackend {
    fun areNotificationsEnabled(): Boolean

    fun ensureChannel(
        id: String,
        name: String,
        importance: Int,
    ): Boolean

    fun checkChannel(
        id: String,
        name: String,
        importance: Int,
    ): ChannelState = if (ensureChannel(id, name, importance)) ChannelState.OK else ChannelState.BLOCKED

    fun post(
        id: Int,
        request: NotifyRequest,
    )

    fun cancel(id: Int)
}

class NotifyHub {
    private data class Callbacks(
        val autoCancel: Boolean,
        val onTap: (() -> Unit)?,
        val onAction: ((String) -> Unit)?,
        val onDismiss: (() -> Unit)?,
        val onReply: ((String, String, String?) -> Unit)?,
        val onBubbleGone: (() -> Unit)?,
    )

    private val lock = Any()
    private val keyToId = HashMap<String, Int>()
    private val idToKey = HashMap<Int, String>()
    private val callbacks = HashMap<Int, Callbacks>()

    fun post(
        backend: NotifyBackend,
        request: NotifyRequest,
    ): Int? = postWithResult(backend, request).androidId

    fun postWithResult(
        backend: NotifyBackend,
        request: NotifyRequest,
    ): NotifyDestinationResult {
        val invalidReason = validateRequest(request)
        if (invalidReason != null) {
            return NotifyDestinationResult(ok = false, status = "failed", reason = invalidReason)
        }
        if (!backend.areNotificationsEnabled()) {
            return NotifyDestinationResult(ok = false, status = "denied", reason = "notificationsDisabled")
        }
        if (backend.checkChannel(request.channel, request.channelName, request.importance) != ChannelState.OK) {
            return NotifyDestinationResult(ok = false, status = "blocked", reason = "channelDisabled")
        }
        val effectiveKey = request.key ?: request.producer?.let { p -> request.logicalId?.let { p.scopedKey(it) } }
        val effectiveGroup = request.group?.let { g -> request.producer?.scopedGroup(g) ?: g }
        val scopedRequest =
            if (effectiveKey == request.key && effectiveGroup == request.group) {
                request
            } else {
                request.copy(key = effectiveKey, group = effectiveGroup)
            }
        val (id, isUpdate) =
            synchronized(lock) {
                val existingId = request.replaceId ?: effectiveKey?.let { keyToId[it] }
                val chosen = existingId ?: NotificationIds.next()
                if (effectiveKey != null) {
                    idToKey[chosen]?.let { oldKey ->
                        if (oldKey != effectiveKey) keyToId.remove(oldKey)
                    }
                    keyToId[effectiveKey] = chosen
                    idToKey[chosen] = effectiveKey
                }
                if (scopedRequest.onTap != null || scopedRequest.onAction != null || scopedRequest.onDismiss != null || scopedRequest.onReply != null || scopedRequest.bubble != null) {
                    callbacks[chosen] = Callbacks(scopedRequest.autoCancel, scopedRequest.onTap, scopedRequest.onAction, scopedRequest.onDismiss, scopedRequest.onReply, scopedRequest.bubble?.onGone)
                } else {
                    callbacks.remove(chosen)
                }
                chosen to (existingId != null)
            }
        backend.post(id, scopedRequest)
        return NotifyDestinationResult(
            ok = true,
            status = if (isUpdate) "updated" else "sent",
            androidId = id,
        )
    }

    private fun validateRequest(request: NotifyRequest): String? {
        if (request.title.isBlank()) return "invalidTitle"
        if (request.timeoutMs != null && request.timeoutMs < 0L) return "invalidTimeout"
        when (val s = request.style) {
            is NotifyStyle.Progress -> {
                if (s.max < 0 || (!s.indeterminate && (s.value < 0 || (s.max > 0 && s.value > s.max)))) return "invalidProgress"
            }
            is NotifyStyle.LiveUpdate -> {
                if (s.max < 0 || (!s.indeterminate && (s.value < 0 || (s.max > 0 && s.value > s.max)))) return "invalidProgress"
            }
            else -> Unit
        }
        if (request.actions.any { it.id.isBlank() || it.label.isBlank() }) return "invalidAction"
        return null
    }

    fun cancel(
        backend: NotifyBackend,
        id: Int,
    ) {
        synchronized(lock) { removeLocked(id) }
        backend.cancel(id)
    }

    fun cancelByKey(
        backend: NotifyBackend,
        key: String,
    ): Boolean {
        val id = synchronized(lock) { keyToId[key] } ?: return false
        cancel(backend, id)
        return true
    }

    fun cancelByScope(
        backend: NotifyBackend,
        producer: NotifyProducer,
        logicalId: String,
    ): Boolean = cancelByKey(backend, producer.scopedKey(logicalId))

    fun idForKey(key: String): Int? = synchronized(lock) { keyToId[key] }

    fun dispatchAction(
        backend: NotifyBackend,
        id: Int,
        actionId: String,
        autoCancel: Boolean,
    ): Boolean {
        val cb =
            synchronized(lock) {
                val entry = callbacks[id]
                if (autoCancel) removeLocked(id)
                entry?.onAction
            }
        if (autoCancel) backend.cancel(id)
        cb?.invoke(actionId)
        return cb != null
    }

    fun dispatchReply(
        backend: NotifyBackend,
        id: Int,
        actionId: String,
        replyText: String,
        inputKey: String?,
        autoCancel: Boolean,
    ) {
        val cb =
            synchronized(lock) {
                val entry = callbacks[id]
                if (autoCancel) removeLocked(id)
                entry?.onReply
            }
        if (autoCancel) backend.cancel(id)
        cb?.invoke(actionId, replyText, inputKey)
    }

    fun dispatchTap(id: Int): Boolean {
        val cb =
            synchronized(lock) {
                val entry = callbacks[id]
                if (entry == null || entry.autoCancel) removeLocked(id)
                entry?.onTap
            }
        cb?.invoke()
        return cb != null
    }

    fun dispatchBubbleGone(id: Int) {
        val cb = synchronized(lock) { callbacks[id]?.onBubbleGone }
        cb?.invoke()
    }

    fun dispatchDismiss(id: Int) {
        val cb = synchronized(lock) { removeLocked(id)?.onDismiss }
        cb?.invoke()
    }

    fun clear() {
        synchronized(lock) {
            keyToId.clear()
            idToKey.clear()
            callbacks.clear()
        }
    }

    private fun removeLocked(id: Int): Callbacks? {
        idToKey.remove(id)?.let { keyToId.remove(it) }
        return callbacks.remove(id)
    }
}

object Notify {
    val hub = NotifyHub()

    fun post(
        context: Context,
        request: NotifyRequest,
    ): Int? = hub.post(AndroidNotifyBackend(context.applicationContext), request)

    fun cancel(
        context: Context,
        id: Int,
    ) = hub.cancel(AndroidNotifyBackend(context.applicationContext), id)

    fun cancelByKey(
        context: Context,
        key: String,
    ) = hub.cancelByKey(AndroidNotifyBackend(context.applicationContext), key)

    fun idForKey(key: String): Int? = hub.idForKey(key)
}

internal class AndroidNotifyBackend(
    private val context: Context,
) : NotifyBackend {
    private val nm = context.getSystemService(NotificationManager::class.java)

    override fun areNotificationsEnabled(): Boolean = nm.areNotificationsEnabled()

    override fun ensureChannel(
        id: String,
        name: String,
        importance: Int,
    ): Boolean {
        nm.createNotificationChannel(NotificationChannel(id, name, importance))
        return nm.getNotificationChannel(id)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    override fun post(
        id: Int,
        request: NotifyRequest,
    ) {
        val tapIntent =
            request.tapTarget
                ?: if (request.onTap != null) {
                    PendingIntent.getActivity(
                        context,
                        NotificationIds.nextRequestCode(),
                        NotificationTapActivity.tap(context, id),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                } else {
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                }
        val builder =
            Notification
                .Builder(context, request.channel)
                .setSmallIcon(request.smallIconRes)
                .setContentTitle(request.title)
                .setContentText(request.text)
                .setContentIntent(tapIntent)
                .setAutoCancel(request.autoCancel)
                .setOnlyAlertOnce(request.onlyAlertOnce)
                .setOngoing(request.ongoing)
        if (request.silent) builder.setOnlyAlertOnce(true)
        if (request.subText != null) builder.setSubText(request.subText)
        if (request.category != null) builder.setCategory(request.category)
        applyStyle(builder, request)
        if (request.largeIcon != null) builder.setLargeIcon(request.largeIcon)
        if (request.group != null) builder.setGroup(request.group)
        if (request.timeoutMs != null && request.timeoutMs > 0L) builder.setTimeoutAfter(request.timeoutMs)
        if (request.onDismiss != null) {
            val dismissIntent =
                PendingIntent.getBroadcast(
                    context,
                    NotificationIds.nextRequestCode(),
                    Intent(context, NotificationActionReceiver::class.java).apply {
                        action = NotificationActionReceiver.ACTION_DISMISS
                        putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, id)
                    },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            builder.setDeleteIntent(dismissIntent)
        }
        request.actions.take(MAX_ANDROID_ACTIONS).forEach { act ->
            val hasInput = act.reply || act.choices.isNotEmpty()
            val pi =
                when {
                    act.opensScreen ->
                        PendingIntent.getActivity(
                            context,
                            NotificationIds.nextRequestCode(),
                            NotificationTapActivity.action(context, id, act, request.autoCancel),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                    act.launcherWord != null ->
                        PendingIntent.getActivity(
                            context,
                            NotificationIds.nextRequestCode(),
                            Intent(context, MainActivity::class.java).apply {
                                putExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD, act.launcherWord)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            },
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                    hasInput -> {
                        val mutability = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        PendingIntent.getBroadcast(
                            context,
                            NotificationIds.nextRequestCode(),
                            Intent(context, NotificationActionReceiver::class.java).apply {
                                action = NotificationActionReceiver.ACTION_REPLY
                                putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, id)
                                putExtra(NotificationActionReceiver.EXTRA_ACTION_ID, act.id)
                                putExtra(NotificationActionReceiver.EXTRA_INPUT_KEY, act.inputKey ?: NotificationActionReceiver.DEFAULT_INPUT_KEY)
                                putExtra(NotificationActionReceiver.EXTRA_AUTO_CANCEL, request.autoCancel)
                            },
                            mutability or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                    }
                    else ->
                        PendingIntent.getBroadcast(
                            context,
                            NotificationIds.nextRequestCode(),
                            Intent(context, NotificationActionReceiver::class.java).apply {
                                action = NotificationActionReceiver.ACTION_INVOKE
                                putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, id)
                                putExtra(NotificationActionReceiver.EXTRA_ACTION_ID, act.id)
                                putExtra(NotificationActionReceiver.EXTRA_AUTO_CANCEL, request.autoCancel)
                            },
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                }
            val actionBuilder = Notification.Action.Builder(null as Icon?, act.label, pi)
            if (hasInput) {
                val inputKey = act.inputKey ?: NotificationActionReceiver.DEFAULT_INPUT_KEY
                val riBuilder =
                    RemoteInput
                        .Builder(inputKey)
                        .setLabel(act.replyLabel ?: act.label)
                        .setAllowFreeFormInput(act.reply)
                if (act.choices.isNotEmpty()) {
                    riBuilder.setChoices(act.choices.toTypedArray())
                }
                actionBuilder.addRemoteInput(riBuilder.build())
            }
            builder.addAction(actionBuilder.build())
        }
        if (Build.VERSION.SDK_INT >= 36 && request.promote) {
            builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            if (request.shortText != null) builder.setShortCriticalText(request.shortText)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && request.bubble != null) applyBubble(builder, id, request.bubble)
        nm.notify(id, builder.build())
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyBubble(
        builder: Notification.Builder,
        id: Int,
        bubble: NotifyBubble,
    ) {
        LauncherShortcuts.addConversation(context, bubble.shortcut(context))
        val open =
            PendingIntent.getActivity(
                context,
                0,
                bubble.intent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val gone =
            PendingIntent.getBroadcast(
                context,
                NotificationIds.nextRequestCode(),
                Intent(context, NotificationActionReceiver::class.java)
                    .setAction(NotificationActionReceiver.ACTION_BUBBLE_GONE)
                    .putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        builder
            .setShortcutId(bubble.shortcutId)
            .setBubbleMetadata(
                Notification.BubbleMetadata
                    .Builder(open, Icon.createWithBitmap(bubble.icon()))
                    .setDesiredHeight(BUBBLE_HEIGHT_DP)
                    .setDeleteIntent(gone)
                    .build(),
            )
    }

    private fun applyStyle(
        builder: Notification.Builder,
        request: NotifyRequest,
    ) {
        when (val s = request.style) {
            NotifyStyle.Standard -> {
                if (request.text != null) builder.setStyle(Notification.BigTextStyle().bigText(request.text))
            }
            is NotifyStyle.BigText -> {
                builder.setStyle(
                    Notification
                        .BigTextStyle()
                        .bigText(s.bigText)
                        .apply { if (request.summaryText != null) setSummaryText(request.summaryText) },
                )
            }
            is NotifyStyle.Inbox -> {
                val inbox = Notification.InboxStyle()
                s.lines.take(7).forEach { inbox.addLine(it) }
                (s.summaryText ?: request.summaryText)?.let { inbox.setSummaryText(it) }
                builder.setStyle(inbox)
            }
            is NotifyStyle.Picture -> {
                if (s.bitmap != null && !s.bitmap.isRecycled) {
                    val pic = Notification.BigPictureStyle().bigPicture(s.bitmap)
                    (s.summaryText ?: request.summaryText)?.let { pic.setSummaryText(it) }
                    builder.setStyle(pic)
                } else if (request.text != null) {
                    builder.setStyle(Notification.BigTextStyle().bigText(request.text))
                }
            }
            is NotifyStyle.Conversation -> {
                val self = Person.Builder().setName(s.selfName).build()
                val msgStyle = Notification.MessagingStyle(self)
                s.title?.let { msgStyle.conversationTitle = it }
                s.messages.takeLast(20).forEach { m ->
                    val person = if (m.isSelf) self else Person.Builder().setName(m.sender).build()
                    msgStyle.addMessage(m.text, m.timeMs, person)
                }
                builder.setStyle(msgStyle)
            }
            is NotifyStyle.Progress -> {
                builder.setProgress(s.max, s.value, s.indeterminate)
                if (request.text != null) builder.setStyle(Notification.BigTextStyle().bigText(request.text))
            }
            is NotifyStyle.LiveUpdate -> {
                builder.setProgress(s.max, s.value, s.indeterminate)
                if (request.text != null) builder.setStyle(Notification.BigTextStyle().bigText(request.text))
            }
            NotifyStyle.Media, NotifyStyle.Call -> {
                if (request.text != null) builder.setStyle(Notification.BigTextStyle().bigText(request.text))
            }
        }
    }

    override fun cancel(id: Int) {
        nm.cancel(id)
    }

    companion object {
        private const val MAX_ANDROID_ACTIONS = 3
        private const val BUBBLE_HEIGHT_DP = 640

        /** Android 16.0 reads this extra; the builder method for it came later. */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent == null) return
        val id = intent.getIntExtra(EXTRA_NOTIFY_ID, -1)
        if (id < 0) return
        val backend = AndroidNotifyBackend(context.applicationContext)
        when (intent.action) {
            ACTION_INVOKE -> {
                val actionId = intent.getStringExtra(EXTRA_ACTION_ID) ?: return
                val autoCancel = intent.getBooleanExtra(EXTRA_AUTO_CANCEL, true)
                Notify.hub.dispatchAction(backend, id, actionId, autoCancel)
            }
            ACTION_REPLY -> {
                val actionId = intent.getStringExtra(EXTRA_ACTION_ID) ?: return
                val inputKey = intent.getStringExtra(EXTRA_INPUT_KEY) ?: DEFAULT_INPUT_KEY
                val autoCancel = intent.getBooleanExtra(EXTRA_AUTO_CANCEL, true)
                val results = RemoteInput.getResultsFromIntent(intent)
                val replyText = results?.getCharSequence(inputKey)?.toString() ?: return
                Notify.hub.dispatchReply(backend, id, actionId, replyText, inputKey, autoCancel)
            }
            ACTION_BUBBLE_GONE -> Notify.hub.dispatchBubbleGone(id)
            ACTION_DISMISS -> Notify.hub.dispatchDismiss(id)
        }
    }

    companion object {
        const val ACTION_INVOKE = "dev.omalauncher.NOTIFY_ACTION"
        const val ACTION_REPLY = "dev.omalauncher.NOTIFY_REPLY"
        const val ACTION_DISMISS = "dev.omalauncher.NOTIFY_DISMISS"
        const val ACTION_BUBBLE_GONE = "dev.omalauncher.NOTIFY_BUBBLE_GONE"
        const val EXTRA_NOTIFY_ID = "notify_id"
        const val EXTRA_ACTION_ID = "action_id"
        const val EXTRA_INPUT_KEY = "input_key"
        const val EXTRA_AUTO_CANCEL = "auto_cancel"
        const val DEFAULT_INPUT_KEY = "reply"
    }
}

private object NotificationIds {
    private var last = 0
    private var requestCode = 10_000

    @Synchronized
    fun next(): Int {
        last = maxOf(last + 1, (System.currentTimeMillis() / 1000 % Int.MAX_VALUE).toInt())
        return last
    }

    @Synchronized
    fun nextRequestCode(): Int {
        requestCode = if (requestCode == Int.MAX_VALUE) 10_000 else requestCode + 1
        return requestCode
    }
}

fun Context.postNotification(
    channel: String,
    channelName: String,
    title: String,
    text: String?,
): Boolean =
    Notify.post(
        this,
        NotifyRequest(
            channel = channel,
            channelName = channelName,
            title = title,
            text = text,
        ),
    ) != null

fun Context.postLinuxNotification(
    title: String,
    text: String?,
): Boolean = postNotification("linux", getString(R.string.linux_notify_channel), title, text)
