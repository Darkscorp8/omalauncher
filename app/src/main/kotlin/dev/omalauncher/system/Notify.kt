package dev.omalauncher.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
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

data class NotifyAction(
    val id: String,
    val label: String,
    val launcherWord: String? = null,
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
)

interface NotifyBackend {
    fun areNotificationsEnabled(): Boolean

    fun ensureChannel(
        id: String,
        name: String,
        importance: Int,
    ): Boolean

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
    )

    private val lock = Any()
    private val keyToId = HashMap<String, Int>()
    private val idToKey = HashMap<Int, String>()
    private val callbacks = HashMap<Int, Callbacks>()

    fun post(
        backend: NotifyBackend,
        request: NotifyRequest,
    ): Int? {
        if (!backend.areNotificationsEnabled()) return null
        if (!backend.ensureChannel(request.channel, request.channelName, request.importance)) return null
        val id =
            synchronized(lock) {
                val chosen =
                    request.replaceId
                        ?: request.key?.let { keyToId[it] }
                        ?: NotificationIds.next()
                if (request.key != null) {
                    idToKey[chosen]?.let { oldKey ->
                        if (oldKey != request.key) keyToId.remove(oldKey)
                    }
                    keyToId[request.key] = chosen
                    idToKey[chosen] = request.key
                }
                if (request.onTap != null || request.onAction != null || request.onDismiss != null) {
                    callbacks[chosen] = Callbacks(request.autoCancel, request.onTap, request.onAction, request.onDismiss)
                } else {
                    callbacks.remove(chosen)
                }
                chosen
            }
        backend.post(id, request)
        return id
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
    ) {
        val id = synchronized(lock) { keyToId[key] } ?: return
        cancel(backend, id)
    }

    fun idForKey(key: String): Int? = synchronized(lock) { keyToId[key] }

    fun dispatchAction(
        backend: NotifyBackend,
        id: Int,
        actionId: String,
        autoCancel: Boolean,
    ) {
        val cb =
            synchronized(lock) {
                val entry = callbacks[id]
                if (autoCancel) removeLocked(id)
                entry?.onAction
            }
        if (autoCancel) backend.cancel(id)
        cb?.invoke(actionId)
    }

    fun dispatchTap(id: Int) {
        val cb =
            synchronized(lock) {
                val entry = callbacks[id]
                if (entry == null || entry.autoCancel) removeLocked(id)
                entry?.onTap
            }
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
                    PendingIntent.getBroadcast(
                        context,
                        NotificationIds.nextRequestCode(),
                        Intent(context, NotificationActionReceiver::class.java).apply {
                            action = NotificationActionReceiver.ACTION_TAP
                            putExtra(NotificationActionReceiver.EXTRA_NOTIFY_ID, id)
                        },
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
                .setStyle(request.text?.let { Notification.BigTextStyle().bigText(it) })
                .setContentIntent(tapIntent)
                .setAutoCancel(request.autoCancel)
                .setOnlyAlertOnce(request.onlyAlertOnce)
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
        request.actions.forEach { act ->
            val pi =
                if (act.launcherWord != null) {
                    PendingIntent.getActivity(
                        context,
                        NotificationIds.nextRequestCode(),
                        Intent(context, MainActivity::class.java).apply {
                            putExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD, act.launcherWord)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        },
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                } else {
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
            builder.addAction(Notification.Action.Builder(null as Icon?, act.label, pi).build())
        }
        nm.notify(id, builder.build())
    }

    override fun cancel(id: Int) {
        nm.cancel(id)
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
            ACTION_TAP -> Notify.hub.dispatchTap(id)
            ACTION_DISMISS -> Notify.hub.dispatchDismiss(id)
        }
    }

    companion object {
        const val ACTION_INVOKE = "dev.omalauncher.NOTIFY_ACTION"
        const val ACTION_TAP = "dev.omalauncher.NOTIFY_TAP"
        const val ACTION_DISMISS = "dev.omalauncher.NOTIFY_DISMISS"
        const val EXTRA_NOTIFY_ID = "notify_id"
        const val EXTRA_ACTION_ID = "action_id"
        const val EXTRA_AUTO_CANCEL = "auto_cancel"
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
