package dev.omalauncher.widgets

import android.util.Log
import dev.omalauncher.backup.BackupSections
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.system.Capability
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class WidgetPermission(
    val wire: String,
    val capability: Capability? = null,
    val broad: Boolean = false,
) {
    LOCATION("location", Capability.LOCATION),
    CALENDAR("calendar", Capability.CALENDAR),
    CALLS("calls", Capability.CALLS),
    SMS("sms", Capability.SMS),
    NOTIFICATIONS("notifications"),
    AIRPODS("airpods", Capability.AIRPODS),
    SPEECH("speech", Capability.SPEECH),
    CLIPBOARD("clipboard"),
    APPS("apps"),
    NETWORK("network"),
    FILES("files"),
    STORAGE("storage"),
    GUEST("guest", Capability.LINUX, broad = true),
    ;

    companion object {
        fun named(wire: String): WidgetPermission? = entries.firstOrNull { it.wire == wire }
    }
}

enum class WidgetOrigin(
    val wire: String,
) {
    BUNDLED("bundled"),
    STORE("store"),
    SHARED("shared"),
    LOCAL("local"),
    MIGRATED("migrated"),
    ;

    companion object {
        fun named(wire: String): WidgetOrigin = entries.firstOrNull { it.wire == wire } ?: LOCAL
    }
}

data class RequestedAccess(
    val permissions: Set<WidgetPermission> = emptySet(),
    val origins: Set<String> = emptySet(),
    val dynamicOrigins: Boolean = false,
) {
    val isEmpty: Boolean get() = permissions.isEmpty() && origins.isEmpty() && !dynamicOrigins

    companion object {
        val EMPTY = RequestedAccess()

        fun from(program: Program): RequestedAccess {
            val perms = linkedSetOf<WidgetPermission>()
            val origins = linkedSetOf<String>()
            var dynamicOrigins = false

            for (g in program.globals) {
                if (g !is Global.Source) continue
                when {
                    g.kind == "cmd" || g.kind == "stream" -> perms += WidgetPermission.GUEST
                    g.kind == "file" -> perms += WidgetPermission.FILES
                    g.kind == "storage" || g.kind == "storageList" || g.kind == "storageQuota" -> perms += WidgetPermission.STORAGE
                    g.kind == "http" || g.kind == "ws" -> {
                        perms += WidgetPermission.NETWORK
                        val url = (g.arg?.const as? Str)?.v
                        val origin = url?.let(::originOf)
                        if (origin != null) origins += origin else dynamicOrigins = true
                    }
                    g.kind.startsWith("android.") -> permissionForAndroidSource(g.kind.removePrefix("android."))?.let { perms += it }
                }
            }

            if (program.terminal) perms += WidgetPermission.GUEST
            if (program.browser) perms += WidgetPermission.NETWORK
            for (out in program.outputs) {
                for (wire in out.requires) {
                    WidgetPermission.named(wire)?.let { perms += it }
                }
            }

            for (raw in program.commands) {
                val c = raw.removePrefix(Compiler.IF_LINUX)
                when {
                    c.startsWith("http ") || c.startsWith("websocket ") || c.startsWith("browser GET ") ||
                        c.startsWith("image GET ") || c.startsWith("sound GET ") || c.startsWith("font GET ") -> {
                        perms += WidgetPermission.NETWORK
                        val token = c.substringAfter(" GET ").substringAfter(" POST ").substringAfter(" PUT ")
                            .substringAfter(" PATCH ").substringAfter(" DELETE ").substringAfter("websocket ")
                        val origin = if ('…' in token || token.startsWith("(")) null else originOf(token)
                        if (origin != null) origins += origin else dynamicOrigins = true
                    }
                    c.startsWith("read file ") -> perms += WidgetPermission.FILES
                    c.startsWith("read/write private widget storage") -> perms += WidgetPermission.STORAGE
                    c.startsWith("read the phone's approximate location") -> perms += WidgetPermission.LOCATION
                    c.startsWith("read events in the phone's calendars") -> perms += WidgetPermission.CALENDAR
                    c.startsWith("read the phone's calls") || c.startsWith("place phone calls") || c.startsWith("delete calls ") ->
                        perms += WidgetPermission.CALLS
                    c.startsWith("read your text messages") || c.startsWith("send text messages") -> perms += WidgetPermission.SMS
                    c.startsWith("read Android notifications") || c.startsWith("reply to notifications") ||
                        c.startsWith("press the buttons on notifications") -> perms += WidgetPermission.NOTIFICATIONS
                    c.startsWith("read and change the AirPods") -> perms += WidgetPermission.AIRPODS
                    c.startsWith("listen through the microphone") -> perms += WidgetPermission.SPEECH
                    c.startsWith("read the clipboard") -> perms += WidgetPermission.CLIPBOARD
                    c.startsWith("read installed Android apps") || c.startsWith("read the recently opened apps") ||
                        c.startsWith("read the launcher's apps") || c.startsWith("read an app's shortcuts") ||
                        c.startsWith("act on an app") -> perms += WidgetPermission.APPS
                    c.startsWith("press keys in ") || c.startsWith("type into ") || c.startsWith("paste images ") -> Unit
                    else -> perms += WidgetPermission.GUEST
                }
            }

            return RequestedAccess(perms, origins, dynamicOrigins)
        }
    }
}

fun originOf(url: String): String? =
    runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in setOf("http", "https", "ws", "wss")) return null
        val host = uri.host?.lowercase() ?: return null
        val defaultPort = if (scheme == "https" || scheme == "wss") 443 else 80
        val port = uri.port.takeIf { it != -1 && it != defaultPort }
        if (port != null) "$scheme://$host:$port" else "$scheme://$host"
    }.getOrNull()

fun permissionForAndroidSource(name: String): WidgetPermission? =
    when (name) {
        "location" -> WidgetPermission.LOCATION
        "calendar" -> WidgetPermission.CALENDAR
        "calls" -> WidgetPermission.CALLS
        "sms" -> WidgetPermission.SMS
        "notifications" -> WidgetPermission.NOTIFICATIONS
        "airpods" -> WidgetPermission.AIRPODS
        "speech" -> WidgetPermission.SPEECH
        "apps", "recent", "drawer", "strip", "search" -> WidgetPermission.APPS
        else -> null
    }

fun permissionForAction(name: String): WidgetPermission? =
    when (name) {
        "location" -> WidgetPermission.LOCATION
        "calendar" -> WidgetPermission.CALENDAR
        "calls" -> WidgetPermission.CALLS
        "sms" -> WidgetPermission.SMS
        "notification" -> WidgetPermission.NOTIFICATIONS
        "airpods" -> WidgetPermission.AIRPODS
        "speech" -> WidgetPermission.SPEECH
        "copy" -> WidgetPermission.CLIPBOARD
        "open", "androidApp", "appAction", "appShortcut", "workApps" -> WidgetPermission.APPS
        "run", "terminal", "ask", "app" -> WidgetPermission.GUEST
        "url", "webSearch" -> WidgetPermission.NETWORK
        else -> null
    }

class WidgetPermissions(
    private val store: File,
) {
    data class Decision(
        val widgetId: String,
        val origin: WidgetOrigin = WidgetOrigin.LOCAL,
        val reviewed: Boolean = false,
        val granted: Set<WidgetPermission> = emptySet(),
        val denied: Set<WidgetPermission> = emptySet(),
        val origins: Set<String> = emptySet(),
        val dynamicOrigins: Boolean = false,
        val requested: RequestedAccess = RequestedAccess.EMPTY,
    ) {
        fun pending(): RequestedAccess {
            val missingPerms = requested.permissions - granted - denied
            val missingOrigins = if (WidgetPermission.NETWORK in denied || dynamicOrigins) emptySet() else requested.origins - origins
            val missingDynamic = WidgetPermission.NETWORK !in denied && requested.dynamicOrigins && !dynamicOrigins
            return RequestedAccess(missingPerms, missingOrigins, missingDynamic)
        }

        val needsReview: Boolean
            get() = (!reviewed && !requested.isEmpty) || !pending().isEmpty
    }

    data class Change(
        val widgetId: String,
        val revoked: Set<WidgetPermission>,
        val granted: Set<WidgetPermission>,
    )

    private val lock = Any()
    private val decisions = LinkedHashMap<String, Decision>()
    private var loaded = false
    private var loadedGeneration = -1L
    private var migrated = false
    private var restored = false
    private val snapshot = MutableStateFlow<Map<String, Decision>>(emptyMap())
    private val _changes = MutableSharedFlow<Change>(extraBufferCapacity = 64)
    val changes: Flow<Change> = _changes.asSharedFlow()

    init {
        registerLive(store, this)
    }

    fun decision(widgetId: String): Decision? = synchronized(lock) { load(); decisions[widgetId] }

    fun all(): Map<String, Decision> = synchronized(lock) { load(); decisions.toMap() }

    fun observeDecision(widgetId: String): Flow<Decision?> = snapshot.map { it[widgetId] }.distinctUntilChanged()

    fun observe(
        widgetId: String,
        permission: WidgetPermission,
    ): Flow<Boolean> = snapshot.map { d -> d[widgetId]?.let { permission in it.granted } == true }.distinctUntilChanged()

    fun allows(
        widgetId: String,
        permission: WidgetPermission,
    ): Boolean = synchronized(lock) {
        load()
        decisions[widgetId]?.let { permission in it.granted } == true
    }

    fun networkScopeKey(widgetId: String): String? =
        synchronized(lock) {
            load()
            val d = decisions[widgetId] ?: return null
            if (WidgetPermission.NETWORK !in d.granted) return null
            if (d.dynamicOrigins) "*" else d.origins.sorted().joinToString(",")
        }

    fun allowsUrl(
        widgetId: String,
        url: String,
    ): Boolean = synchronized(lock) {
        load()
        val d = decisions[widgetId] ?: return false
        if (WidgetPermission.NETWORK !in d.granted) return false
        if (d.dynamicOrigins) return true
        val origin = originOf(url) ?: return false
        origin in d.origins
    }

    fun sync(
        widgets: Map<String, Pair<String, RequestedAccess>>,
        bundled: Set<String>,
        existingBeforeMigration: Set<String> = emptySet(),
        verifiedBundled: Set<String> = emptySet(),
    ) {
        val changed = synchronized(lock) {
            load()
            var dirty = false
            if (!migrated) {
                migrated = true
                dirty = true
                for (id in existingBeforeMigration) {
                    val (file, req) = widgets[id] ?: continue
                    val isBundled = file in bundled
                    decisions[id] = Decision(
                        widgetId = id,
                        origin = if (isBundled) WidgetOrigin.BUNDLED else WidgetOrigin.MIGRATED,
                        reviewed = isBundled,
                        granted = req.permissions,
                        origins = req.origins,
                        dynamicOrigins = req.dynamicOrigins,
                        requested = req,
                    )
                }
            }
            for ((id, pair) in widgets) {
                val (file, req) = pair
                val current = decisions[id]
                val shipped = current != null && current.origin == WidgetOrigin.LOCAL && !current.reviewed && file in verifiedBundled
                if (current == null || shipped) {
                    val isBundled = shipped || if (restored) file in verifiedBundled else file in bundled
                    decisions[id] = Decision(
                        widgetId = id,
                        origin = if (isBundled) WidgetOrigin.BUNDLED else WidgetOrigin.LOCAL,
                        reviewed = isBundled,
                        granted = if (isBundled) req.permissions else emptySet(),
                        origins = if (isBundled) req.origins else emptySet(),
                        dynamicOrigins = isBundled && req.dynamicOrigins,
                        requested = req,
                    )
                    dirty = true
                } else if (current.requested != req) {
                    decisions[id] = current.copy(requested = req)
                    dirty = true
                }
            }
            if (dirty) saveLocked()
            dirty
        }
        if (changed) emitSnapshot()
    }

    fun approveInstall(
        widgetId: String,
        origin: WidgetOrigin,
        requested: RequestedAccess,
    ) {
        val change = synchronized(lock) {
            load()
            val prev = decisions[widgetId]
            val next = Decision(
                widgetId = widgetId,
                origin = origin,
                reviewed = true,
                granted = requested.permissions,
                denied = emptySet(),
                origins = requested.origins,
                dynamicOrigins = requested.dynamicOrigins,
                requested = requested,
            )
            decisions[widgetId] = next
            saveLocked()
            Change(widgetId, (prev?.granted ?: emptySet()) - next.granted, next.granted - (prev?.granted ?: emptySet()))
        }
        emitSnapshot()
        _changes.tryEmit(change)
    }

    fun setPermission(
        widgetId: String,
        permission: WidgetPermission,
        allow: Boolean,
    ) {
        val change = synchronized(lock) {
            load()
            val prev = decisions[widgetId] ?: Decision(widgetId)
            val granted = if (allow) prev.granted + permission else prev.granted - permission
            val denied = if (allow) prev.denied - permission else prev.denied + permission
            val origins =
                when {
                    permission != WidgetPermission.NETWORK -> prev.origins
                    allow -> prev.origins + prev.requested.origins
                    else -> emptySet()
                }
            val dynamicOrigins =
                when {
                    permission != WidgetPermission.NETWORK -> prev.dynamicOrigins
                    allow -> prev.dynamicOrigins || prev.requested.dynamicOrigins
                    else -> false
                }
            decisions[widgetId] = prev.copy(
                reviewed = true,
                granted = granted,
                denied = denied,
                origins = origins,
                dynamicOrigins = dynamicOrigins,
            )
            saveLocked()
            Change(
                widgetId = widgetId,
                revoked = if (!allow && permission in prev.granted) setOf(permission) else emptySet(),
                granted = if (allow && permission !in prev.granted) setOf(permission) else emptySet(),
            )
        }
        emitSnapshot()
        if (change.revoked.isNotEmpty() || change.granted.isNotEmpty()) _changes.tryEmit(change)
    }

    fun approveAll(widgetId: String) {
        val change = synchronized(lock) {
            load()
            val prev = decisions[widgetId] ?: Decision(widgetId)
            val next = prev.copy(
                reviewed = true,
                granted = prev.granted + prev.requested.permissions,
                denied = prev.denied - prev.requested.permissions,
                origins = prev.origins + prev.requested.origins,
                dynamicOrigins = prev.dynamicOrigins || prev.requested.dynamicOrigins,
            )
            decisions[widgetId] = next
            saveLocked()
            Change(widgetId, emptySet(), next.granted - prev.granted)
        }
        emitSnapshot()
        if (change.granted.isNotEmpty()) _changes.tryEmit(change)
    }

    fun revokeAll(widgetId: String) {
        val change = synchronized(lock) {
            load()
            val prev = decisions[widgetId] ?: Decision(widgetId)
            val next = prev.copy(
                reviewed = true,
                granted = emptySet(),
                denied = prev.requested.permissions,
                origins = emptySet(),
                dynamicOrigins = false,
            )
            decisions[widgetId] = next
            saveLocked()
            Change(widgetId, prev.granted, emptySet())
        }
        emitSnapshot()
        if (change.revoked.isNotEmpty()) _changes.tryEmit(change)
    }

    fun markReviewed(widgetId: String) {
        val changed = synchronized(lock) {
            load()
            val prev = decisions[widgetId] ?: return@synchronized false
            if (prev.reviewed) return@synchronized false
            decisions[widgetId] = prev.copy(reviewed = true)
            saveLocked()
            true
        }
        if (changed) emitSnapshot()
    }

    fun remove(widgetId: String) {
        val removed = synchronized(lock) {
            load()
            val prev = decisions.remove(widgetId) ?: return@synchronized null
            saveLocked()
            prev
        } ?: return
        emitSnapshot()
        if (removed.granted.isNotEmpty()) _changes.tryEmit(Change(widgetId, removed.granted, emptySet()))
    }

    fun retain(activeIds: Set<String>) {
        val changed = synchronized(lock) {
            load()
            val gone = decisions.keys.filter { it !in activeIds }
            if (gone.isEmpty()) return@synchronized false
            for (id in gone) decisions.remove(id)
            saveLocked()
            true
        }
        if (changed) emitSnapshot()
    }

    private fun emitSnapshot() {
        snapshot.value = synchronized(lock) { decisions.toMap() }
    }

    fun reloadFromRestore() {
        val revocations = synchronized(lock) {
            val prev = decisions.values.filter { it.granted.isNotEmpty() }.map { it.widgetId to it.granted }
            loaded = false
            load()
            prev
        }
        emitSnapshot()
        for ((id, granted) in revocations) {
            _changes.tryEmit(Change(id, granted, emptySet()))
        }
    }

    private fun load() {
        val gen = generationFor(store).get()
        if (loaded && loadedGeneration == gen) return
        loaded = true
        loadedGeneration = gen
        decisions.clear()
        migrated = false
        restored = false
        if (!store.isFile) return
        val data = Versioned.readFile(store, VERSION)
        if (data == null) {
            Log.e(TAG, "widget permissions can't be read; kept as $UNREADABLE")
            store.renameTo(File(store.parentFile, UNREADABLE))
            return
        }
        migrated = data.optBoolean(MIGRATED, false)
        restored = data.optBoolean(RESTORED, false)
        val obj = data.optJSONObject(WIDGETS) ?: return
        for (id in obj.keys()) {
            val w = obj.optJSONObject(id) ?: continue
            val origin = WidgetOrigin.named(w.optString(ORIGIN))
            val reviewed = w.optBoolean(REVIEWED, false)
            val granted = w.optJSONArray(GRANTED).toPerms()
            val denied = w.optJSONArray(DENIED).toPerms()
            val origins = w.optJSONArray(ORIGINS).toStrings()
            val dynamicOrigins = w.optBoolean(DYNAMIC_ORIGINS, false)
            val requested = RequestedAccess(
                permissions = w.optJSONArray(REQUESTED).toPerms(),
                origins = w.optJSONArray(REQUESTED_ORIGINS).toStrings(),
                dynamicOrigins = w.optBoolean(REQUESTED_DYNAMIC_ORIGINS, false),
            )
            decisions[id] = Decision(id, origin, reviewed, granted, denied, origins, dynamicOrigins, requested)
        }
        snapshot.value = decisions.toMap()
    }

    private fun saveLocked() {
        val widgets = JSONObject()
        for ((id, d) in decisions) {
            widgets.put(
                id,
                JSONObject()
                    .put(ORIGIN, d.origin.wire)
                    .put(REVIEWED, d.reviewed)
                    .put(GRANTED, JSONArray(d.granted.map { it.wire }))
                    .put(DENIED, JSONArray(d.denied.map { it.wire }))
                    .put(ORIGINS, JSONArray(d.origins.toList()))
                    .put(DYNAMIC_ORIGINS, d.dynamicOrigins)
                    .put(REQUESTED, JSONArray(d.requested.permissions.map { it.wire }))
                    .put(REQUESTED_ORIGINS, JSONArray(d.requested.origins.toList()))
                    .put(REQUESTED_DYNAMIC_ORIGINS, d.requested.dynamicOrigins),
            )
        }
        val root = JSONObject().put(MIGRATED, migrated).put(RESTORED, restored).put(WIDGETS, widgets)
        AtomicFiles.write(store, Versioned.write(VERSION, root).toByteArray())
    }

    companion object {
        const val FILE_NAME = "widget-permissions.json"
        private const val UNREADABLE = "widget-permissions.unreadable.json"
        private const val VERSION = 1
        private const val TAG = "widget-perms"
        private const val MIGRATED = "migrated"
        private const val RESTORED = "restored"
        private const val WIDGETS = "widgets"
        private const val ORIGIN = "origin"
        private const val REVIEWED = "reviewed"
        private const val GRANTED = "granted"
        private const val DENIED = "denied"
        private const val ORIGINS = "origins"
        private const val DYNAMIC_ORIGINS = "dynamicOrigins"
        private const val REQUESTED = "requested"
        private const val REQUESTED_ORIGINS = "requestedOrigins"
        private const val REQUESTED_DYNAMIC_ORIGINS = "requestedDynamicOrigins"

        private val generations = ConcurrentHashMap<String, AtomicLong>()
        private val liveInstances = ConcurrentHashMap<String, MutableList<WeakReference<WidgetPermissions>>>()

        private fun keyFor(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

        private fun generationFor(file: File): AtomicLong = generations.computeIfAbsent(keyFor(file)) { AtomicLong(0L) }

        private fun registerLive(
            file: File,
            instance: WidgetPermissions,
        ) {
            val list = liveInstances.computeIfAbsent(keyFor(file)) { mutableListOf() }
            synchronized(list) {
                list.removeAll { it.get() == null }
                list += WeakReference(instance)
            }
        }

        fun resetOnRestore(filesDir: File) {
            val file = File(filesDir, FILE_NAME)
            val root = JSONObject().put(MIGRATED, true).put(RESTORED, true).put(WIDGETS, JSONObject())
            AtomicFiles.write(file, Versioned.write(VERSION, root).toByteArray())
            generationFor(file).incrementAndGet()
            val list = liveInstances[keyFor(file)] ?: return
            val active = synchronized(list) {
                list.removeAll { it.get() == null }
                list.mapNotNull { it.get() }
            }
            for (instance in active) {
                instance.reloadFromRestore()
            }
        }
    }
}

private fun JSONArray?.toPerms(): Set<WidgetPermission> {
    if (this == null) return emptySet()
    val out = linkedSetOf<WidgetPermission>()
    for (i in 0 until length()) optString(i).takeIf { it.isNotEmpty() }?.let { WidgetPermission.named(it)?.let(out::add) }
    return out
}

private fun JSONArray?.toStrings(): Set<String> {
    if (this == null) return emptySet()
    val out = linkedSetOf<String>()
    for (i in 0 until length()) optString(i).takeIf { it.isNotEmpty() }?.let(out::add)
    return out
}
