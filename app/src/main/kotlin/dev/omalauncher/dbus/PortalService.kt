package dev.omalauncher.dbus

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dev.omalauncher.BuildConfig
import dev.omalauncher.PickActivity
import dev.omalauncher.R
import dev.omalauncher.system.AndroidNotifyBackend
import dev.omalauncher.system.Notify
import dev.omalauncher.system.NotifyAction
import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyRequest
import dev.omalauncher.system.NotifyUrgency
import dev.omalauncher.system.openUrl
import dev.omalauncher.system.postLinuxNotification
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val TAG = "dbus-portal"

data class PortalSettingsSnapshot(
    val dark: Boolean,
    val accentR: Double,
    val accentG: Double,
    val accentB: Double,
) {
    val colorScheme: UInt get() = if (dark) COLOR_SCHEME_DARK else COLOR_SCHEME_LIGHT

    companion object {
        const val COLOR_SCHEME_DARK: UInt = 1u
        const val COLOR_SCHEME_LIGHT: UInt = 2u

        fun fromHex(
            hex: String?,
            dark: Boolean,
        ): PortalSettingsSnapshot {
            val clean = hex?.trim()?.removePrefix("#")
            val parsed = if (clean != null && clean.length == 6) clean.toIntOrNull(16) else null
            val rgb = parsed ?: 0x7AA2F7
            val r = ((rgb ushr 16) and 0xFF) / 255.0
            val g = ((rgb ushr 8) and 0xFF) / 255.0
            val b = (rgb and 0xFF) / 255.0
            return PortalSettingsSnapshot(dark = dark, accentR = r, accentG = g, accentB = b)
        }
    }
}

class PortalHandler(
    private val currentSettings: () -> PortalSettingsSnapshot,
    private val files: PortalFiles? = null,
    private val pickOpenFiles: (multiple: Boolean, mimeTypes: List<String>, cancelled: AtomicBoolean) -> List<PortalIncomingFile>? = { _, _, _ -> null },
    private val pickSaveDestination: (suggestedName: String, mimeType: String, cancelled: AtomicBoolean) -> PortalSaveDestination? = { _, _, _ -> null },
    private val onOpenUri: (String) -> Boolean = { false },
    private val hub: NotifyHub? = null,
    private val backend: NotifyBackend? = null,
    private val busGeneration: Int = 1,
    private val channelNames: Triple<String, String, String> = Triple("Low", "Linux", "High"),
    private val isCurrentGeneration: (Int) -> Boolean = { true },
    private val isMuted: (appName: String, desktopEntry: String?) -> Boolean = { _, _ -> false },
    private val onTapApp: (NotificationTarget) -> Unit = {},
    private val onInhibitChanged: (Boolean) -> Unit = {},
    private val onPortalError: (String) -> Unit = {},
    private val emitSignal: (DbusMessage) -> Unit = {},
) {
    private val lock = Any()
    private var lastEmittedSettings: PortalSettingsSnapshot? = null
    private val pendingRequests = ConcurrentHashMap<String, AtomicBoolean>()
    private val activeInhibits = ConcurrentHashMap.newKeySet<String>()

    fun handle(msg: DbusMessage): DbusMessage? {
        if (msg.type != DbusType.METHOD_CALL) return null
        val noReply = (msg.flags.toInt() and 0x01) != 0
        val reply =
            when (msg.interfaceName) {
                DBUS_PEER ->
                    if (msg.member == "Ping") emptyReturn(msg) else unknownMethod(msg)
                DBUS_PROPERTIES ->
                    when (msg.member) {
                        "Get" -> handlePropertyGet(msg)
                        "GetAll" -> handlePropertyGetAll(msg)
                        else -> unknownMethod(msg)
                    }
                SETTINGS_IFACE ->
                    when (msg.member) {
                        "Read" -> handleSettingsRead(msg)
                        "ReadAll" -> handleSettingsReadAll(msg)
                        else -> unknownMethod(msg)
                    }
                FILE_CHOOSER_IFACE ->
                    when (msg.member) {
                        "OpenFile" -> handleOpenFile(msg)
                        "SaveFile" -> handleSaveFile(msg)
                        "SaveFiles" -> errorReply(msg, NOT_SUPPORTED, "SaveFiles is not supported")
                        else -> unknownMethod(msg)
                    }
                OPEN_URI_IFACE ->
                    when (msg.member) {
                        "OpenURI" -> handleOpenUri(msg)
                        "OpenFile" -> errorReply(msg, NOT_SUPPORTED, "OpenFile FD transfer is not supported")
                        else -> unknownMethod(msg)
                    }
                NOTIFICATION_IFACE ->
                    when (msg.member) {
                        "AddNotification" -> handleAddNotification(msg)
                        "RemoveNotification" -> handleRemoveNotification(msg)
                        else -> unknownMethod(msg)
                    }
                INHIBIT_IFACE ->
                    when (msg.member) {
                        "Inhibit" -> handleInhibit(msg)
                        else -> unknownMethod(msg)
                    }
                REQUEST_IFACE ->
                    when (msg.member) {
                        "Close" -> handleRequestClose(msg)
                        else -> unknownMethod(msg)
                    }
                else -> unknownMethod(msg)
            }
        return if (noReply) null else reply
    }

    fun releaseAll() {
        pendingRequests.values.forEach { it.set(true) }
        pendingRequests.clear()
        if (activeInhibits.isNotEmpty()) {
            activeInhibits.clear()
            onInhibitChanged(false)
        }
        files?.closeAll()
    }

    fun notifySettingsChanged() {
        val next = currentSettings()
        val prev =
            synchronized(lock) {
                val old = lastEmittedSettings
                lastEmittedSettings = next
                old
            }
        if (prev == null || prev.colorScheme != next.colorScheme) {
            emitSettingChanged(APPEARANCE_NS, "color-scheme", "u") {
                writeUInt32(next.colorScheme)
            }
        }
        if (prev == null || prev.accentR != next.accentR || prev.accentG != next.accentG || prev.accentB != next.accentB) {
            emitSettingChanged(APPEARANCE_NS, "accent-color", "(ddd)") {
                writeStruct {
                    writeDouble(next.accentR)
                    writeDouble(next.accentG)
                    writeDouble(next.accentB)
                }
            }
        }
    }

    private fun handlePropertyGet(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val iface = r.readString()
        val prop = r.readString()
        val version = interfaceVersion(iface)
        if (version == null || prop != "version") {
            return errorReply(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Unknown property $iface.$prop")
        }
        val body = DbusWriter().apply { writeVariant("u") { writeUInt32(version) } }.toByteArray()
        return methodReturn(msg, "v", body)
    }

    private fun handlePropertyGetAll(msg: DbusMessage): DbusMessage {
        val iface = DbusReader(msg.body).readString()
        val version = interfaceVersion(iface) ?: return errorReply(msg, "org.freedesktop.DBus.Error.InvalidArgs", "Unknown interface $iface")
        val body =
            DbusWriter().apply {
                writeDict {
                    writeStringVariantEntry("version", "u") { writeUInt32(version) }
                }
            }.toByteArray()
        return methodReturn(msg, "a{sv}", body)
    }

    private fun interfaceVersion(iface: String): UInt? =
        when (iface) {
            SETTINGS_IFACE -> 1u
            FILE_CHOOSER_IFACE -> 4u
            OPEN_URI_IFACE -> 4u
            NOTIFICATION_IFACE -> 1u
            INHIBIT_IFACE -> 3u
            else -> null
        }

    private fun handleSettingsRead(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val ns = r.readString()
        val key = r.readString()
        if (ns != APPEARANCE_NS) {
            return errorReply(msg, PORTAL_NOT_FOUND, "Unknown namespace $ns")
        }
        val snap = currentSettings()
        val body =
            when (key) {
                "color-scheme" ->
                    DbusWriter().apply {
                        writeVariant("u") { writeUInt32(snap.colorScheme) }
                    }.toByteArray()
                "accent-color" ->
                    DbusWriter().apply {
                        writeVariant("(ddd)") {
                            writeStruct {
                                writeDouble(snap.accentR)
                                writeDouble(snap.accentG)
                                writeDouble(snap.accentB)
                            }
                        }
                    }.toByteArray()
                else -> return errorReply(msg, PORTAL_NOT_FOUND, "Unknown key $ns.$key")
            }
        return methodReturn(msg, "v", body)
    }

    private fun handleSettingsReadAll(msg: DbusMessage): DbusMessage {
        val namespaces = DbusReader(msg.body).readStringArray()
        val includeAppearance =
            namespaces.isEmpty() || namespaces.any { pattern ->
                pattern.isEmpty() || matchesNamespace(pattern, APPEARANCE_NS)
            }
        val snap = currentSettings()
        val body =
            DbusWriter().apply {
                writeDict {
                    if (includeAppearance) {
                        writeDictEntry(
                            { writeString(APPEARANCE_NS) },
                            {
                                writeDict {
                                    writeStringVariantEntry("color-scheme", "u") {
                                        writeUInt32(snap.colorScheme)
                                    }
                                    writeStringVariantEntry("accent-color", "(ddd)") {
                                        writeStruct {
                                            writeDouble(snap.accentR)
                                            writeDouble(snap.accentG)
                                            writeDouble(snap.accentB)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }.toByteArray()
        return methodReturn(msg, "a{sa{sv}}", body)
    }

    private fun handleOpenFile(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val handle = r.readObjectPath()
        r.readString()
        r.readString()
        r.readString()
        val options = r.readHintsDict()
        val directory = options["directory"] as? Boolean ?: false
        if (directory) {
            return portalResponse(msg, RESPONSE_OTHER)
        }
        val portalFiles = files ?: return portalResponse(msg, RESPONSE_OTHER)
        val multiple = options["multiple"] as? Boolean ?: false
        val mimeTypes = extractMimeFilters(options)
        val cancelled = AtomicBoolean(false)
        pendingRequests[handle] = cancelled
        try {
            val picked = pickOpenFiles(multiple, mimeTypes, cancelled)
            if (cancelled.get()) return portalResponse(msg, RESPONSE_OTHER)
            if (picked.isNullOrEmpty()) return portalResponse(msg, RESPONSE_CANCELLED)
            return when (val staged = portalFiles.stageOpen(requestIdFor(handle), picked)) {
                is PortalStageResult.Success ->
                    portalResponse(msg, RESPONSE_SUCCESS) {
                        writeStringVariantEntry("uris", "as") {
                            writeStringArray(staged.guestPaths.map { "file://$it" })
                        }
                    }
                is PortalStageResult.TooLarge -> {
                    onPortalError(staged.message)
                    portalResponse(msg, RESPONSE_OTHER)
                }
                is PortalStageResult.Failed -> {
                    onPortalError(staged.message)
                    portalResponse(msg, RESPONSE_OTHER)
                }
            }
        } finally {
            pendingRequests.remove(handle)
        }
    }

    private fun handleSaveFile(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val handle = r.readObjectPath()
        r.readString()
        r.readString()
        r.readString()
        val options = r.readHintsDict()
        val portalFiles = files ?: return portalResponse(msg, RESPONSE_OTHER)
        val suggestedName = (options["current_name"] as? String)?.takeIf { it.isNotBlank() } ?: "file"
        val mime = extractMimeFilters(options).firstOrNull() ?: "*/*"
        val cancelled = AtomicBoolean(false)
        pendingRequests[handle] = cancelled
        try {
            val destination = pickSaveDestination(suggestedName, mime, cancelled)
            if (cancelled.get()) return portalResponse(msg, RESPONSE_OTHER)
            if (destination == null) return portalResponse(msg, RESPONSE_CANCELLED)
            val reqId = requestIdFor(handle)
            val guestPath = portalFiles.prepareSave(reqId, suggestedName, destination)
            if (guestPath == null) {
                onPortalError("Could not prepare save destination")
                return portalResponse(msg, RESPONSE_OTHER)
            }
            return portalResponse(msg, RESPONSE_SUCCESS) {
                writeStringVariantEntry("uris", "as") {
                    writeStringArray(listOf("file://$guestPath"))
                }
            }
        } finally {
            pendingRequests.remove(handle)
        }
    }

    private fun handleOpenUri(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        r.readObjectPath()
        r.readString()
        val uri = r.readString().trim()
        if (!uri.startsWith("http://") && !uri.startsWith("https://")) {
            return portalResponse(msg, RESPONSE_OTHER)
        }
        return if (onOpenUri(uri)) {
            portalResponse(msg, RESPONSE_SUCCESS)
        } else {
            portalResponse(msg, RESPONSE_OTHER)
        }
    }

    private fun handleAddNotification(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val appId = r.readString()
        val id = r.readString()
        val data = r.readHintsDict()
        val notifyHub = hub
        val notifyBackend = backend
        if (notifyHub != null && notifyBackend != null && !isMuted(appId, appId)) {
            val title = (data["title"] as? String)?.trim().orEmpty().ifEmpty { appId }
            val bodyText = (data["body"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val urgency =
                when ((data["priority"] as? String)?.lowercase()) {
                    "low" -> NotifyUrgency.LOW
                    "high", "urgent" -> NotifyUrgency.HIGH
                    else -> NotifyUrgency.NORMAL
                }
            val (channelId, channelName) =
                when (urgency) {
                    NotifyUrgency.LOW -> "linux-low" to channelNames.first
                    NotifyUrgency.NORMAL -> "linux" to channelNames.second
                    NotifyUrgency.HIGH -> "linux-high" to channelNames.third
                }
            val defaultAction = (data["default-action"] as? String)?.takeIf { it.isNotBlank() }
            val buttons = parsePortalButtons(data["buttons"])
            val key = portalNotifyKey(busGeneration, appId, id)
            notifyHub.post(
                notifyBackend,
                NotifyRequest(
                    channel = channelId,
                    channelName = channelName,
                    title = title,
                    text = bodyText,
                    importance = urgency.importance,
                    key = key,
                    group = "linux:$appId",
                    actions = buttons,
                    onTap = {
                        onTapApp(NotificationTarget(appId, appId, title))
                        if (defaultAction != null && isCurrentGeneration(busGeneration)) {
                            emitPortalActionInvoked(appId, id, defaultAction)
                        }
                    },
                    onAction = { actionId ->
                        if (isCurrentGeneration(busGeneration)) {
                            emitPortalActionInvoked(appId, id, actionId)
                        }
                    },
                ),
            )
        }
        return emptyReturn(msg)
    }

    private fun handleRemoveNotification(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val appId = r.readString()
        val id = r.readString()
        val notifyHub = hub
        val notifyBackend = backend
        if (notifyHub != null && notifyBackend != null) {
            notifyHub.cancelByKey(notifyBackend, portalNotifyKey(busGeneration, appId, id))
        }
        return emptyReturn(msg)
    }

    private fun handleInhibit(msg: DbusMessage): DbusMessage {
        val r = DbusReader(msg.body)
        val handle = r.readObjectPath()
        r.readString()
        r.readString()
        val flags = r.readUInt32()
        if ((flags and INHIBIT_IDLE) != 0u || flags != 0u) {
            if (activeInhibits.add(handle) && activeInhibits.size == 1) {
                onInhibitChanged(true)
            }
        }
        return portalResponse(msg, RESPONSE_SUCCESS)
    }

    private fun handleRequestClose(msg: DbusMessage): DbusMessage {
        val path = msg.path ?: return emptyReturn(msg)
        pendingRequests[path]?.set(true)
        files?.cancelSave(requestIdFor(path))
        if (activeInhibits.remove(path) && activeInhibits.isEmpty()) {
            onInhibitChanged(false)
        }
        return emptyReturn(msg)
    }

    private fun emitPortalActionInvoked(
        appId: String,
        id: String,
        action: String,
    ) {
        val body =
            DbusWriter().apply {
                writeString(appId)
                writeString(id)
                writeString(action)
                writeArray(1) {}
            }.toByteArray()
        emitSignal(
            DbusMessage(
                type = DbusType.SIGNAL,
                path = PORTAL_PATH,
                interfaceName = NOTIFICATION_IFACE,
                member = "ActionInvoked",
                signature = "sssav",
                body = body,
            ),
        )
    }

    private fun emitSettingChanged(
        ns: String,
        key: String,
        sig: String,
        writeVal: DbusWriter.() -> Unit,
    ) {
        val body =
            DbusWriter().apply {
                writeString(ns)
                writeString(key)
                writeVariant(sig, writeVal)
            }.toByteArray()
        emitSignal(
            DbusMessage(
                type = DbusType.SIGNAL,
                path = PORTAL_PATH,
                interfaceName = SETTINGS_IFACE,
                member = "SettingChanged",
                signature = "ssv",
                body = body,
            ),
        )
    }

    private fun parsePortalButtons(raw: Any?): List<NotifyAction> {
        val list = raw as? List<*> ?: return emptyList()
        val actions = ArrayList<NotifyAction>(3)
        for (entry in list) {
            if (actions.size >= 3) break
            val fields = entry as? List<*> ?: continue
            var label: String? = null
            var action: String? = null
            for (pair in fields) {
                val p = pair as? Pair<*, *> ?: continue
                when (p.first) {
                    "label" -> label = p.second as? String
                    "action" -> action = p.second as? String
                }
            }
            if (!label.isNullOrBlank() && !action.isNullOrBlank()) {
                actions += NotifyAction(id = action, label = label)
            }
        }
        return actions
    }

    private fun extractMimeFilters(options: Map<String, Any?>): List<String> {
        val filters = options["filters"] as? List<*> ?: return emptyList()
        val mimes = LinkedHashSet<String>()
        for (f in filters) {
            val struct = f as? List<*> ?: continue
            val rules = struct.getOrNull(1) as? List<*> ?: continue
            for (rule in rules) {
                val r = rule as? List<*> ?: continue
                val kind = r.getOrNull(0) as? UInt
                val pattern = r.getOrNull(1) as? String
                if (kind == 1u && !pattern.isNullOrBlank() && '/' in pattern) {
                    mimes += pattern
                }
            }
        }
        return mimes.toList()
    }

    private fun requestIdFor(handle: String): String = PortalFiles.sanitizeSegment(handle.substringAfterLast('/'))

    private fun matchesNamespace(
        pattern: String,
        target: String,
    ): Boolean {
        if (pattern == target || pattern == "*") return true
        if (!pattern.endsWith(".*")) return false
        val prefix = pattern.removeSuffix("*")
        return target.startsWith(prefix)
    }

    private fun portalResponse(
        msg: DbusMessage,
        code: UInt,
        results: DbusWriter.() -> Unit = {},
    ): DbusMessage {
        val body =
            DbusWriter().apply {
                writeUInt32(code)
                writeDict(results)
            }.toByteArray()
        return methodReturn(msg, "ua{sv}", body)
    }

    private fun emptyReturn(msg: DbusMessage) =
        DbusMessage(
            type = DbusType.METHOD_RETURN,
            replySerial = msg.serial,
            destination = msg.sender,
        )

    private fun methodReturn(
        msg: DbusMessage,
        signature: String,
        body: ByteArray,
    ) = DbusMessage(
        type = DbusType.METHOD_RETURN,
        replySerial = msg.serial,
        destination = msg.sender,
        signature = signature,
        body = body,
    )

    private fun errorReply(
        msg: DbusMessage,
        errorName: String,
        text: String,
    ) = DbusMessage(
        type = DbusType.ERROR,
        replySerial = msg.serial,
        destination = msg.sender,
        errorName = errorName,
        signature = "s",
        body = DbusWriter().apply { writeString(text) }.toByteArray(),
    )

    private fun unknownMethod(msg: DbusMessage) =
        errorReply(msg, "org.freedesktop.DBus.Error.UnknownMethod", "Unknown method ${msg.interfaceName}.${msg.member}")

    companion object {
        const val BUS_NAME = "org.freedesktop.impl.portal.desktop.omalauncher"
        const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
        const val SETTINGS_IFACE = "org.freedesktop.impl.portal.Settings"
        const val FILE_CHOOSER_IFACE = "org.freedesktop.impl.portal.FileChooser"
        const val OPEN_URI_IFACE = "org.freedesktop.impl.portal.OpenURI"
        const val NOTIFICATION_IFACE = "org.freedesktop.impl.portal.Notification"
        const val INHIBIT_IFACE = "org.freedesktop.impl.portal.Inhibit"
        const val REQUEST_IFACE = "org.freedesktop.impl.portal.Request"
        const val DBUS_PEER = "org.freedesktop.DBus.Peer"
        const val DBUS_PROPERTIES = "org.freedesktop.DBus.Properties"
        const val APPEARANCE_NS = "org.freedesktop.appearance"
        const val PORTAL_NOT_FOUND = "org.freedesktop.portal.Error.NotFound"
        const val NOT_SUPPORTED = "org.freedesktop.DBus.Error.NotSupported"
        const val RESPONSE_SUCCESS: UInt = 0u
        const val RESPONSE_CANCELLED: UInt = 1u
        const val RESPONSE_OTHER: UInt = 2u
        const val INHIBIT_IDLE: UInt = 8u

        fun portalNotifyKey(
            generation: Int,
            appId: String,
            id: String,
        ): String = "portal:$generation:$appId:$id"
    }
}

fun portalManagedFiles(
    rootfs: File,
    enabled: Boolean,
): List<Managed> {
    if (!enabled) return emptyList()
    val base = File(rootfs, "usr/share/xdg-desktop-portal")
    return listOf(
        Managed.text(File(base, "portals.conf"), Policy.Owned) {
            "[preferred]\ndefault=omalauncher\n"
        },
        Managed.text(File(base, "portals/omalauncher.portal"), Policy.Owned) {
            "[portal]\n" +
                "DBusName=${PortalHandler.BUS_NAME}\n" +
                "Interfaces=" +
                "${PortalHandler.FILE_CHOOSER_IFACE};" +
                "${PortalHandler.OPEN_URI_IFACE};" +
                "${PortalHandler.SETTINGS_IFACE};" +
                "${PortalHandler.NOTIFICATION_IFACE};" +
                "${PortalHandler.INHIBIT_IFACE};\n" +
                "UseIn=omalauncher\n"
        },
    )
}

class DbusPortalAdapter(
    private val context: Context,
    private val busFile: File,
    private val runtimeDir: File,
    private val guestRuntimeDir: String,
    private val isEnabled: () -> Boolean,
    private val currentSettings: () -> PortalSettingsSnapshot,
    private val isMuted: (appName: String, desktopEntry: String?) -> Boolean,
    private val onTapApp: (NotificationTarget) -> Unit,
) {
    private val runLock = Object()
    private var running = false
    private var started = false
    private var authDisabled = false
    private val generation = AtomicInteger(0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _inhibited = MutableStateFlow(false)
    val inhibited: StateFlow<Boolean> = _inhibited.asStateFlow()

    @Volatile
    private var activeClient: DbusClient? = null

    @Volatile
    private var activeHandler: PortalHandler? = null

    private val portalFiles =
        PortalFiles(
            hostRoot = File(runtimeDir, "portal-files"),
            guestRoot = "$guestRuntimeDir/portal-files",
            onSaveIssue = { file, isConflict ->
                val msg =
                    if (isConflict) {
                        context.getString(R.string.portal_save_conflict, file.name)
                    } else {
                        context.getString(R.string.portal_save_kept, file.name)
                    }
                context.postLinuxNotification(context.getString(R.string.activity_linux), msg)
            },
        )

    fun start() {
        synchronized(runLock) {
            running = true
            runLock.notifyAll()
        }
        if (started) return
        started = true
        thread(name = "dbus-portal", isDaemon = true) { supervise() }
    }

    fun stop() {
        synchronized(runLock) {
            running = false
            generation.incrementAndGet()
            activeHandler?.releaseAll()
            activeClient?.close()
            activeClient = null
            activeHandler = null
            _inhibited.value = false
            runLock.notifyAll()
        }
    }

    fun notifyThemeChanged() {
        runCatching { activeHandler?.notifySettingsChanged() }
    }

    fun resetAuthDisable() {
        synchronized(runLock) { authDisabled = false }
    }

    private fun pickOpenFilesFromAndroid(
        multiple: Boolean,
        mimeTypes: List<String>,
        cancelled: AtomicBoolean,
    ): List<PortalIncomingFile>? {
        val picked = PickActivity.picked()
        val intent =
            Intent(context, PickActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(PickActivity.EXTRA_MULTIPLE, multiple)
                .putExtra(PickActivity.EXTRA_MIME_TYPES, mimeTypes.ifEmpty { listOf("*/*") }.toTypedArray())
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return null
        }
        val uris = awaitWithCancel(picked, cancelled) ?: return null
        if (uris.isEmpty()) return emptyList()
        return uris.mapNotNull { uri -> queryIncoming(uri) }
    }

    private fun pickSaveDestinationFromAndroid(
        suggestedName: String,
        mimeType: String,
        cancelled: AtomicBoolean,
    ): PortalSaveDestination? {
        val saved = PickActivity.saved()
        val intent =
            Intent(context, PickActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(PickActivity.EXTRA_SAVE, true)
                .putExtra(PickActivity.EXTRA_CURRENT_NAME, suggestedName)
                .putExtra(PickActivity.EXTRA_SAVE_MIME, mimeType)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return null
        }
        val uri = awaitWithCancel(saved, cancelled) ?: return null
        return UriSaveDestination(context, uri)
    }

    private fun <T> awaitWithCancel(
        deferred: CompletableDeferred<T>,
        cancelled: AtomicBoolean,
    ): T? =
        runBlocking {
            withTimeoutOrNull(PICK_TIMEOUT_MS) {
                while (!deferred.isCompleted) {
                    if (cancelled.get()) {
                        deferred.cancel()
                        return@withTimeoutOrNull null
                    }
                    kotlinx.coroutines.delay(50)
                }
                deferred.await()
            }
        }

    private fun queryIncoming(uri: Uri): PortalIncomingFile? {
        val resolver = context.contentResolver
        var name = uri.lastPathSegment ?: "file"
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                }
            }
        }
        return PortalIncomingFile(name = name, sizeBytes = size) {
            resolver.openInputStream(uri) ?: throw java.io.FileNotFoundException("Cannot open $uri")
        }
    }

    private class UriSaveDestination(
        private val context: Context,
        private val uri: Uri,
    ) : PortalSaveDestination {
        override fun readMeta(): PortalSaveMeta? =
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, "last_modified"), null, null, null)?.use { c ->
                    if (!c.moveToFirst()) return@use null
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val modIdx = c.getColumnIndex("last_modified")
                    PortalSaveMeta(
                        displayName = if (nameIdx >= 0) c.getString(nameIdx) else null,
                        lastModified = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) else null,
                    )
                }
            }.getOrNull()

        override fun writeFrom(file: File): Boolean =
            runCatching {
                context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    file.inputStream().use { inp -> inp.copyTo(out) }
                    true
                } ?: false
            }.getOrDefault(false)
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
                    PortalHandler(
                        currentSettings = currentSettings,
                        files = portalFiles,
                        pickOpenFiles = ::pickOpenFilesFromAndroid,
                        pickSaveDestination = ::pickSaveDestinationFromAndroid,
                        onOpenUri = { url -> context.openUrl(url) },
                        hub = Notify.hub,
                        backend = AndroidNotifyBackend(context.applicationContext),
                        busGeneration = gen,
                        channelNames =
                            Triple(
                                context.getString(R.string.linux_notify_channel_low),
                                context.getString(R.string.linux_notify_channel),
                                context.getString(R.string.linux_notify_channel_high),
                            ),
                        isCurrentGeneration = { g -> running && generation.get() == g },
                        isMuted = isMuted,
                        onTapApp = onTapApp,
                        onInhibitChanged = { active -> _inhibited.value = active },
                        onPortalError = { msg -> context.postLinuxNotification(context.getString(R.string.activity_linux), msg) },
                        emitSignal = { signal ->
                            runCatching {
                                synchronized(runLock) {
                                    if (running && generation.get() == gen) activeClient?.send(signal)
                                }
                            }
                        },
                    )
                activeHandler = handler
                val readerThread =
                    thread(name = "dbus-portal-read-$gen", isDaemon = true) {
                        runCatching {
                            client.readLoop { msg ->
                                if (msg.type == DbusType.SIGNAL &&
                                    msg.interfaceName == DbusClient.DBUS_SERVICE &&
                                    msg.member == "NameLost"
                                ) {
                                    val lost = runCatching { DbusReader(msg.body).readString() }.getOrNull()
                                    if (lost == PortalHandler.BUS_NAME) {
                                        Log.i(TAG, "Lost ${PortalHandler.BUS_NAME} to another backend")
                                        client.close()
                                    }
                                    return@readLoop
                                }
                                if (msg.type == DbusType.METHOD_CALL &&
                                    (msg.path == PortalHandler.PORTAL_PATH || msg.path?.startsWith("${PortalHandler.PORTAL_PATH}/request/") == true)
                                ) {
                                    thread(name = "dbus-portal-call", isDaemon = true) {
                                        val reply = runCatching { handler.handle(msg) }.getOrNull()
                                        if (reply != null) {
                                            runCatching {
                                                synchronized(runLock) {
                                                    if (running && generation.get() == gen) activeClient?.send(reply)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                client.hello()
                val reply = client.requestName(PortalHandler.BUS_NAME, DbusClient.FLAG_ALLOW_REPLACEMENT)
                if (reply != DbusClient.REQUEST_NAME_REPLY_PRIMARY_OWNER && reply != DbusClient.REQUEST_NAME_REPLY_ALREADY_OWNER) {
                    Log.i(TAG, "${PortalHandler.BUS_NAME} owned by another daemon (reply=$reply)")
                    client.close()
                } else {
                    backoff = 1_000L
                    Log.i(TAG, "Serving ${PortalHandler.BUS_NAME} (gen=$gen)")
                }
                readerThread.join()
            } catch (e: DbusAuthException) {
                Log.w(TAG, "D-Bus authentication failed; disabling portal backend", e)
                synchronized(runLock) { authDisabled = true }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "D-Bus portal loop ended: ${e.message}")
            } finally {
                activeHandler?.releaseAll()
                _inhibited.value = false
                synchronized(runLock) {
                    if (activeClient === client) {
                        activeClient = null
                        activeHandler = null
                    }
                }
                client?.close()
            }
            if (running && !authDisabled && isEnabled()) {
                Thread.sleep(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000L)
            }
        }
    }

    companion object {
        private const val PICK_TIMEOUT_MS = 120_000L
    }
}
