package dev.omalauncher.dbus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.resolveLinuxIcon
import dev.omalauncher.system.AndroidNotifyBackend
import dev.omalauncher.system.Notify
import dev.omalauncher.system.NotifyAction
import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyRequest
import dev.omalauncher.system.NotifyUrgency
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val TAG = "dbus-notify"

data class NotificationTarget(
    val appName: String,
    val desktopEntry: String?,
    val summary: String,
)

class NotificationsHandler(
    private val hub: NotifyHub,
    private val backend: NotifyBackend,
    private val versionName: String,
    private val busGeneration: Int,
    private val channelNames: Triple<String, String, String>,
    private val isCurrentGeneration: (Int) -> Boolean = { true },
    private val isMuted: (appName: String, desktopEntry: String?) -> Boolean = { _, _ -> false },
    private val resolveIcon: (appIcon: String, desktopEntry: String?, imageData: DbusImageData?) -> Bitmap? = { _, _, _ -> null },
    private val onTapApp: (NotificationTarget) -> Unit = {},
    private val emitSignal: (DbusMessage) -> Unit = {},
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = Any()
    private var nextId = 1u
    private val activeBySender = HashMap<String, MutableSet<UInt>>()
    private val latestBySender = HashMap<String, UInt>()
    private val senderTimestamps = HashMap<String, ArrayDeque<Long>>()
    private val globalTimestamps = ArrayDeque<Long>()

    fun handle(msg: DbusMessage): DbusMessage? {
        if (msg.type != DbusType.METHOD_CALL) return null
        val noReply = (msg.flags.toInt() and 0x01) != 0
        val reply =
            when (msg.interfaceName) {
                DBUS_PEER ->
                    if (msg.member == "Ping") emptyReturn(msg) else unknownMethod(msg)
                null, NOTIFICATIONS_IFACE ->
                    when (msg.member) {
                        "GetCapabilities" -> handleGetCapabilities(msg)
                        "GetServerInformation" -> handleGetServerInformation(msg)
                        "Notify" -> handleNotify(msg)
                        "CloseNotification" -> handleCloseNotification(msg)
                        else -> unknownMethod(msg)
                    }
                else -> unknownMethod(msg)
            }
        return if (noReply) null else reply
    }

    private fun handleGetCapabilities(msg: DbusMessage): DbusMessage {
        val body =
            DbusWriter().apply {
                writeStringArray(listOf("actions", "body"))
            }.toByteArray()
        return DbusMessage(
            type = DbusType.METHOD_RETURN,
            replySerial = msg.serial,
            destination = msg.sender,
            signature = "as",
            body = body,
        )
    }

    private fun handleGetServerInformation(msg: DbusMessage): DbusMessage {
        val body =
            DbusWriter().apply {
                writeString("Omalauncher")
                writeString("Omalauncher")
                writeString(versionName)
                writeString("1.2")
            }.toByteArray()
        return DbusMessage(
            type = DbusType.METHOD_RETURN,
            replySerial = msg.serial,
            destination = msg.sender,
            signature = "ssss",
            body = body,
        )
    }

    private fun handleNotify(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val appName = r.readString()
        val replacesId = r.readUInt32()
        val appIcon = r.readString()
        val summary = stripMarkup(r.readString())
        val bodyText = stripMarkup(r.readString()).takeIf { it.isNotEmpty() }
        val rawActions = r.readStringArray()
        val hints = r.readHintsDict()
        val expireTimeout = r.readInt32()

        val sender = msg.sender.orEmpty()
        val desktopEntry = (hints["desktop-entry"] as? String)?.takeIf { it.isNotBlank() }
        val urgencyCode = (hints["urgency"] as? Byte)?.toInt() ?: 1
        val urgency =
            when (urgencyCode) {
                0 -> NotifyUrgency.LOW
                2 -> NotifyUrgency.HIGH
                else -> NotifyUrgency.NORMAL
            }
        val (channelId, channelName) =
            when (urgency) {
                NotifyUrgency.LOW -> "linux-low" to channelNames.first
                NotifyUrgency.NORMAL -> "linux" to channelNames.second
                NotifyUrgency.HIGH -> "linux-high" to channelNames.third
            }

        val now = clockMs()
        val muted = isMuted(appName, desktopEntry)
        val (id, rateLimited, coalesced) =
            synchronized(lock) {
                val owned = activeBySender.getOrPut(sender) { LinkedHashSet() }
                val existingId = if (replacesId != 0u && replacesId in owned) replacesId else null

                pruneWindow(globalTimestamps, now, GLOBAL_WINDOW_MS)
                val senderQueue = senderTimestamps.getOrPut(sender) { ArrayDeque() }
                pruneWindow(senderQueue, now, SENDER_WINDOW_MS)

                if (muted) {
                    val chosen = existingId ?: allocateIdLocked(sender, owned)
                    Triple(chosen, false, false)
                } else if (existingId == null && globalTimestamps.size >= GLOBAL_MAX_PER_WINDOW) {
                    val fallback = latestBySender[sender] ?: allocateIdLocked(sender, owned)
                    Triple(fallback, true, false)
                } else if (existingId == null && senderQueue.size >= SENDER_MAX_PER_WINDOW) {
                    val coalesceId = latestBySender[sender] ?: allocateIdLocked(sender, owned)
                    senderQueue.addLast(now)
                    globalTimestamps.addLast(now)
                    Triple(coalesceId, false, true)
                } else {
                    val chosen = existingId ?: allocateIdLocked(sender, owned)
                    senderQueue.addLast(now)
                    globalTimestamps.addLast(now)
                    latestBySender[sender] = chosen
                    Triple(chosen, false, false)
                }
            }

        if (!rateLimited && !isMuted(appName, desktopEntry)) {
            var hasDefault = false
            val actionButtons = ArrayList<NotifyAction>(3)
            var idx = 0
            while (idx + 1 < rawActions.size) {
                val actionId = rawActions[idx]
                val label = rawActions[idx + 1]
                if (actionId == "default") {
                    hasDefault = true
                } else if (actionButtons.size < 3 && label.isNotBlank()) {
                    actionButtons += NotifyAction(id = actionId, label = label)
                }
                idx += 2
            }

            val imageData = (hints["image-data"] ?: hints["icon_data"]) as? DbusImageData
            val largeIcon = runCatching { resolveIcon(appIcon, desktopEntry, imageData) }.getOrNull()
            val timeoutMs = if (expireTimeout > 0) expireTimeout.toLong() else null
            val target = NotificationTarget(appName, desktopEntry, summary)
            val key = notifyKey(busGeneration, sender, id)
            hub.post(
                backend,
                NotifyRequest(
                    channel = channelId,
                    channelName = channelName,
                    title = summary.ifEmpty { appName.ifEmpty { desktopEntry.orEmpty() } },
                    text = bodyText,
                    importance = urgency.importance,
                    key = key,
                    group = "linux:${desktopEntry ?: appName.ifEmpty { sender }}",
                    timeoutMs = timeoutMs,
                    onlyAlertOnce = coalesced || replacesId != 0u,
                    largeIcon = largeIcon,
                    actions = actionButtons,
                    onTap = {
                        onTapApp(target)
                        if (hasDefault && isCurrentGeneration(busGeneration)) {
                            emitActionInvoked(id, "default")
                        }
                        removeActive(sender, id)
                    },
                    onAction = { actionId ->
                        removeActive(sender, id)
                        if (isCurrentGeneration(busGeneration)) {
                            emitActionInvoked(id, actionId)
                        }
                    },
                    onDismiss = {
                        removeActive(sender, id)
                        if (isCurrentGeneration(busGeneration)) {
                            emitNotificationClosed(id, REASON_DISMISSED)
                        }
                    },
                ),
            )
        }

        val replyBody = DbusWriter().apply { writeUInt32(id) }.toByteArray()
        return DbusMessage(
            type = DbusType.METHOD_RETURN,
            replySerial = msg.serial,
            destination = msg.sender,
            signature = "u",
            body = replyBody,
        )
    }

    private fun handleCloseNotification(msg: DbusMessage): DbusMessage {
        val id = DbusReader(msg.body).readUInt32()
        val sender = msg.sender.orEmpty()
        val owned =
            synchronized(lock) {
                val set = activeBySender[sender]
                if (set != null && set.remove(id)) {
                    if (latestBySender[sender] == id) latestBySender.remove(sender)
                    true
                } else {
                    false
                }
            }
        if (owned) {
            hub.cancelByKey(backend, notifyKey(busGeneration, sender, id))
            emitNotificationClosed(id, REASON_CLOSED)
        }
        return emptyReturn(msg)
    }

    private fun allocateIdLocked(
        sender: String,
        owned: MutableSet<UInt>,
    ): UInt {
        val id = nextId
        nextId = if (nextId == UInt.MAX_VALUE) 1u else nextId + 1u
        owned += id
        latestBySender[sender] = id
        return id
    }

    private fun removeActive(
        sender: String,
        id: UInt,
    ) {
        synchronized(lock) {
            activeBySender[sender]?.remove(id)
            if (latestBySender[sender] == id) latestBySender.remove(sender)
        }
    }

    private fun emitActionInvoked(
        id: UInt,
        actionKey: String,
    ) {
        val body =
            DbusWriter().apply {
                writeUInt32(id)
                writeString(actionKey)
            }.toByteArray()
        emitSignal(
            DbusMessage(
                type = DbusType.SIGNAL,
                path = NOTIFICATIONS_PATH,
                interfaceName = NOTIFICATIONS_IFACE,
                member = "ActionInvoked",
                signature = "us",
                body = body,
            ),
        )
    }

    private fun emitNotificationClosed(
        id: UInt,
        reason: UInt,
    ) {
        val body =
            DbusWriter().apply {
                writeUInt32(id)
                writeUInt32(reason)
            }.toByteArray()
        emitSignal(
            DbusMessage(
                type = DbusType.SIGNAL,
                path = NOTIFICATIONS_PATH,
                interfaceName = NOTIFICATIONS_IFACE,
                member = "NotificationClosed",
                signature = "uu",
                body = body,
            ),
        )
    }

    private fun emptyReturn(msg: DbusMessage) =
        DbusMessage(
            type = DbusType.METHOD_RETURN,
            replySerial = msg.serial,
            destination = msg.sender,
        )

    private fun unknownMethod(msg: DbusMessage) =
        DbusMessage(
            type = DbusType.ERROR,
            replySerial = msg.serial,
            destination = msg.sender,
            errorName = "org.freedesktop.DBus.Error.UnknownMethod",
            signature = "s",
            body = DbusWriter().apply { writeString("Unknown method ${msg.interfaceName}.${msg.member}") }.toByteArray(),
        )

    private fun pruneWindow(
        queue: ArrayDeque<Long>,
        now: Long,
        windowMs: Long,
    ) {
        while (queue.isNotEmpty() && now - queue.first() > windowMs) {
            queue.removeFirst()
        }
    }

    companion object {
        const val NOTIFICATIONS_IFACE = "org.freedesktop.Notifications"
        const val NOTIFICATIONS_PATH = "/org/freedesktop/Notifications"
        const val DBUS_PEER = "org.freedesktop.DBus.Peer"
        const val REASON_DISMISSED = 2u
        const val REASON_CLOSED = 3u
        const val SENDER_MAX_PER_WINDOW = 5
        const val SENDER_WINDOW_MS = 2_000L
        const val GLOBAL_MAX_PER_WINDOW = 20
        const val GLOBAL_WINDOW_MS = 5_000L

        fun notifyKey(
            generation: Int,
            sender: String,
            id: UInt,
        ): String = "dbus:$generation:$sender:$id"

        fun stripMarkup(input: String): String {
            if (input.isEmpty()) return input
            val noTags = MARKUP_TAG.replace(input, "")
            return noTags
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .trim()
        }

        private val MARKUP_TAG = Regex("</?[a-zA-Z][^>]*>")
    }
}

class DbusNotificationsAdapter(
    private val context: Context,
    private val busFile: File,
    private val rootfs: () -> File,
    private val isEnabled: () -> Boolean,
    private val isMuted: (appName: String, desktopEntry: String?) -> Boolean,
    private val onTapApp: (NotificationTarget) -> Unit,
) {
    private val runLock = Object()
    private var running = false
    private var started = false
    private var authDisabled = false
    private val generation = AtomicInteger(0)

    @Volatile
    private var activeClient: DbusClient? = null

    fun start() {
        synchronized(runLock) {
            running = true
            runLock.notifyAll()
        }
        if (started) return
        started = true
        thread(name = "dbus-notify", isDaemon = true) { supervise() }
    }

    fun stop() {
        synchronized(runLock) {
            running = false
            generation.incrementAndGet()
            activeClient?.close()
            activeClient = null
            runLock.notifyAll()
        }
    }

    fun resetAuthDisable() {
        synchronized(runLock) { authDisabled = false }
    }

    private fun supervise() {
        var backoff = 1_000L
        while (true) {
            synchronized(runLock) {
                while (!running || authDisabled || !isEnabled()) {
                    runLock.wait()
                }
            }
            if (!busFile.exists()) {
                Thread.sleep(500L)
                continue
            }
            val gen = generation.incrementAndGet()
            var client: DbusClient? = null
            try {
                client = DbusClient(LocalSocketDbusTransport(busFile))
                client.authenticate()
                synchronized(runLock) {
                    if (!running) {
                        client.close()
                        continue
                    }
                    activeClient = client
                }
                val handler =
                    NotificationsHandler(
                        hub = Notify.hub,
                        backend = AndroidNotifyBackend(context.applicationContext),
                        versionName = BuildConfig.VERSION_NAME,
                        busGeneration = gen,
                        channelNames =
                            Triple(
                                context.getString(R.string.linux_notify_channel_low),
                                context.getString(R.string.linux_notify_channel),
                                context.getString(R.string.linux_notify_channel_high),
                            ),
                        isCurrentGeneration = { g -> running && generation.get() == g },
                        isMuted = isMuted,
                        resolveIcon = { appIcon, desktopEntry, imageData ->
                            resolveBitmap(rootfs(), appIcon, desktopEntry, imageData)
                        },
                        onTapApp = onTapApp,
                        emitSignal = { signal ->
                            runCatching {
                                synchronized(runLock) {
                                    if (running && generation.get() == gen) activeClient?.send(signal)
                                }
                            }
                        },
                    )
                val readerThread =
                    thread(name = "dbus-notify-read-$gen", isDaemon = true) {
                        runCatching {
                            client.readLoop { msg ->
                                if (msg.type == DbusType.SIGNAL &&
                                    msg.interfaceName == DbusClient.DBUS_SERVICE &&
                                    msg.member == "NameLost"
                                ) {
                                    val lost = runCatching { DbusReader(msg.body).readString() }.getOrNull()
                                    if (lost == NotificationsHandler.NOTIFICATIONS_IFACE) {
                                        Log.i(TAG, "Lost ${NotificationsHandler.NOTIFICATIONS_IFACE} to another server")
                                        client.close()
                                    }
                                    return@readLoop
                                }
                                if (msg.type == DbusType.METHOD_CALL && msg.path == NotificationsHandler.NOTIFICATIONS_PATH) {
                                    val reply = runCatching { handler.handle(msg) }.getOrNull()
                                    if (reply != null) runCatching { client.send(reply) }
                                }
                            }
                        }
                    }
                client.hello()
                val reply = client.requestName(NotificationsHandler.NOTIFICATIONS_IFACE, DbusClient.FLAG_ALLOW_REPLACEMENT)
                if (reply != DbusClient.REQUEST_NAME_REPLY_PRIMARY_OWNER && reply != DbusClient.REQUEST_NAME_REPLY_ALREADY_OWNER) {
                    Log.i(TAG, "org.freedesktop.Notifications owned by another daemon (reply=$reply)")
                    client.close()
                } else {
                    backoff = 1_000L
                    Log.i(TAG, "Serving ${NotificationsHandler.NOTIFICATIONS_IFACE} (gen=$gen)")
                }
                readerThread.join()
            } catch (e: DbusAuthException) {
                Log.w(TAG, "D-Bus authentication failed; disabling D-Bus notification adapter and keeping CLI path", e)
                synchronized(runLock) { authDisabled = true }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "D-Bus notification loop ended: ${e.message}")
            } finally {
                synchronized(runLock) {
                    if (activeClient === client) activeClient = null
                }
                client?.close()
            }
            if (running && !authDisabled && isEnabled()) {
                Thread.sleep(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    private fun resolveBitmap(
        rootfsDir: File,
        appIcon: String,
        desktopEntry: String?,
        imageData: DbusImageData?,
    ): Bitmap? {
        if (imageData != null && imageData.width in 1..512 && imageData.height in 1..512 && imageData.bitsPerSample == 8) {
            decodeImageData(imageData)?.let { return it }
        }
        val iconName = appIcon.takeIf { it.isNotBlank() } ?: desktopEntry ?: return null
        val file = resolveLinuxIcon(rootfsDir, iconName) ?: return null
        if (file.extension != "png") return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    private fun decodeImageData(img: DbusImageData): Bitmap? {
        if (img.channels !in 3..4) return null
        val expectedMin = img.rowStride * (img.height - 1) + img.width * img.channels
        if (img.rowStride < img.width * img.channels || img.data.size < expectedMin) return null
        val pixels = IntArray(img.width * img.height)
        for (y in 0 until img.height) {
            val rowOff = y * img.rowStride
            for (x in 0 until img.width) {
                val p = rowOff + x * img.channels
                val r = img.data[p].toInt() and 0xFF
                val g = img.data[p + 1].toInt() and 0xFF
                val b = img.data[p + 2].toInt() and 0xFF
                val a = if (img.channels == 4 && img.hasAlpha) img.data[p + 3].toInt() and 0xFF else 0xFF
                pixels[y * img.width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, img.width, img.height, Bitmap.Config.ARGB_8888)
    }
}
