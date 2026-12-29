package dev.omalauncher.widgets

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Owner
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_TEXT
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.SharedServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ScopedServices(
    val widgetId: String,
    private val delegate: Services,
    private val permissions: WidgetPermissions,
    private val storage: WidgetStorage? = null,
    private val foreground: () -> Boolean = { true },
) : Services, SharedServices {
    private fun deniedShell(permission: WidgetPermission) =
        ShellResult("", "permission denied: ${permission.wire}", -1)

    override suspend fun cmd(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult {
        if (!permissions.allows(widgetId, WidgetPermission.GUEST)) return deniedShell(WidgetPermission.GUEST)
        val result = delegate.cmd(command, timeoutSeconds)
        return if (permissions.allows(widgetId, WidgetPermission.GUEST)) result else deniedShell(WidgetPermission.GUEST)
    }

    override suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
    ): ShellResult {
        val check: (String) -> Boolean = { target -> permissions.allowsUrl(widgetId, target) }
        if (!check(url)) return deniedShell(WidgetPermission.NETWORK)
        val result = delegate.httpScoped(url, headers, timeoutSeconds, body, method, pin, check)
        return if (check(url)) result else deniedShell(WidgetPermission.NETWORK)
    }

    override suspend fun httpSource(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        pin: String?,
        shareable: Boolean,
        secretHosts: Set<String>,
        permissionScope: String,
        allowUrl: (String) -> Boolean,
    ): ShellResult {
        val check: (String) -> Boolean = { target -> allowUrl(target) && permissions.allowsUrl(widgetId, target) }
        if (!check(url)) return deniedShell(WidgetPermission.NETWORK)
        val scopeKey = permissions.networkScopeKey(widgetId) ?: return deniedShell(WidgetPermission.NETWORK)
        val result =
            if (delegate is SharedServices) {
                delegate.httpSource(url, headers, timeoutSeconds, pin, shareable, secretHosts, scopeKey, check)
            } else {
                delegate.httpScoped(url, headers, timeoutSeconds, null, "GET", pin, check)
            }
        return if (check(url)) result else deniedShell(WidgetPermission.NETWORK)
    }

    override suspend fun webSocket(
        url: String,
        headers: Map<String, String>,
        pin: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ) {
        if (!permissions.allowsUrl(widgetId, url)) throw IOException("permission denied: network")
        delegate.webSocket(
            url,
            headers,
            pin,
            opened = { send ->
                if (permissions.allowsUrl(widgetId, url)) {
                    opened { msg -> permissions.allowsUrl(widgetId, url) && send(msg) }
                }
            },
            onText = { msg ->
                if (!permissions.allowsUrl(widgetId, url)) throw IOException("permission revoked: network")
                onText(msg)
            },
            onBinary = {
                if (!permissions.allowsUrl(widgetId, url)) throw IOException("permission revoked: network")
                onBinary()
            },
        )
    }

    override suspend fun remoteFile(
        url: String,
        scopeKey: String,
    ): File? {
        val allowed = { permissions.allowsUrl(widgetId, url) }
        if (!allowed()) return null
        val file =
            if (delegate is ScopedRemoteFileAccess) {
                delegate.remoteFileScoped(url, widgetId, allowed)
            } else {
                delegate.remoteFile(url, widgetId)
            }
        return if (allowed()) file else null
    }

    override fun invalidateRemoteFiles(scopeKey: String) = delegate.invalidateRemoteFiles(widgetId)

    override fun seal(plain: ByteArray) = delegate.seal(plain)

    override fun unseal(sealed: ByteArray) = delegate.unseal(sealed)

    override fun sound(
        owner: Any,
        file: File?,
        bytes: ByteArray?,
        failed: (String) -> Unit,
    ) = delegate.sound(owner, file, bytes, failed)

    override fun run(
        command: String,
        done: (ShellResult?) -> Unit,
    ) {
        if (!permissions.allows(widgetId, WidgetPermission.GUEST)) return done(deniedShell(WidgetPermission.GUEST))
        delegate.run(command) { result ->
            done(if (permissions.allows(widgetId, WidgetPermission.GUEST)) result else deniedShell(WidgetPermission.GUEST))
        }
    }

    override suspend fun stream(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    ) {
        if (!permissions.allows(widgetId, WidgetPermission.GUEST)) return
        delegate.stream(widgetId, command) { line ->
            if (!permissions.allows(widgetId, WidgetPermission.GUEST)) throw CancellationException("permission revoked")
            onLine(line)
        }
    }

    override suspend fun android(name: String): Value = android(name, null)

    override fun android(
        name: String,
        arg: Value?,
    ): Value {
        val perm = permissionForAndroidSource(name) ?: return delegate.android(name, arg)
        return if (permissions.allows(widgetId, perm)) delegate.android(name, arg) else deniedAndroidValue(name, arg)
    }

    override fun androidBatch(
        name: String,
        arg: Value?,
        batchId: Long,
    ): Value {
        val perm =
            permissionForAndroidSource(name)
                ?: return if (delegate is SharedServices) delegate.androidBatch(name, arg, batchId) else delegate.android(name, arg)
        if (!permissions.allows(widgetId, perm)) return deniedAndroidValue(name, arg)
        val result =
            if (delegate is SharedServices) {
                delegate.androidBatch(name, arg, batchId)
            } else {
                delegate.android(name, arg)
            }
        return if (permissions.allows(widgetId, perm)) result else deniedAndroidValue(name, arg)
    }

    override fun androidUpdates(name: String): Flow<Value>? = androidUpdates(name, null)

    override fun androidUpdates(
        name: String,
        arg: Value?,
    ): Flow<Value>? = permittedUpdates(name, arg) {
        if (name == "notifications" && arg != null && permissionForAndroidSource(name) != null) delegate.notificationsUpdatesFor(widgetId, arg)
        else delegate.androidUpdates(name, arg)
    }

    override fun mediaPlaybackUpdates(): Flow<Value>? = permittedUpdates("media", null, delegate::mediaPlaybackUpdates)

    private fun permittedUpdates(name: String, arg: Value?, source: () -> Flow<Value>?): Flow<Value>? {
        val perm = permissionForAndroidSource(name) ?: return source()
        return permissions.observe(widgetId, perm).flatMapLatest { allowed ->
            if (!allowed) {
                flowOf(deniedAndroidValue(name, arg))
            } else {
                source()?.map { v ->
                    if (permissions.allows(widgetId, perm)) v else deniedAndroidValue(name, arg)
                } ?: emptyFlow()
            }
        }
    }

    override fun notificationsRead(args: List<Value>): Value =
        if (permissions.allows(widgetId, WidgetPermission.NOTIFICATIONS)) {
            delegate.notificationsReadFor(widgetId, args)
        } else {
            Obj(
                mapOf(
                    "available" to FALSE,
                    "status" to Str("denied"),
                    "count" to Num(0.0),
                    "total" to Num(0.0),
                    "complete" to dev.omalauncher.widgets.lang.TRUE,
                    "cursor" to Null,
                    "revision" to Num(0.0),
                    "items" to Lst(emptyList()),
                ),
            )
        }

    override fun notificationControl(args: List<Value>): Value =
        if (permissions.allows(widgetId, WidgetPermission.NOTIFICATIONS)) {
            delegate.notificationControl(args)
        } else {
            Obj(mapOf("ok" to FALSE, "status" to Str("unavailable"), "reason" to Str("denied")))
        }

    override fun notifyPublish(
        widgetId: String,
        args: List<Value>,
    ): Value = delegate.notifyPublish(this.widgetId, args)

    override fun notifyCancel(
        widgetId: String,
        logicalId: String,
    ): Value = delegate.notifyCancel(this.widgetId, logicalId)

    override fun speechUpdates(owner: Any): Flow<Value>? =
        permissions.observe(widgetId, WidgetPermission.SPEECH).flatMapLatest { allowed ->
            if (!allowed) {
                flowOf(deniedAndroidValue("speech"))
            } else {
                delegate.speechUpdates(owner)?.map { v ->
                    if (permissions.allows(widgetId, WidgetPermission.SPEECH)) v else deniedAndroidValue("speech")
                } ?: emptyFlow()
            }
        }

    override fun searchUpdates(
        query: () -> String,
        allowContacts: () -> Boolean,
        allowFiles: () -> Boolean,
    ): Flow<Value>? =
        permissions.observe(widgetId, WidgetPermission.APPS).flatMapLatest { allowed ->
            if (!allowed) {
                flowOf(deniedAndroidValue("search"))
            } else {
                val bundled = permissions.decision(widgetId)?.origin == WidgetOrigin.BUNDLED
                delegate.searchUpdates(
                    query,
                    allowContacts = { bundled || permissions.allows(widgetId, WidgetPermission.CALLS) },
                    allowFiles = { bundled || permissions.allows(widgetId, WidgetPermission.FILES) },
                ) ?: emptyFlow()
            }
        }

    override fun speech(
        owner: Any,
        word: String,
    ) {
        if (permissions.allows(widgetId, WidgetPermission.SPEECH)) delegate.speech(owner, word)
    }

    override fun heard(owner: Any): String? =
        if (permissions.allows(widgetId, WidgetPermission.SPEECH)) delegate.heard(owner) else null

    override fun androidImage(src: String): Bitmap? {
        if (src.startsWith("notif:") && !permissions.allows(widgetId, WidgetPermission.NOTIFICATIONS)) return null
        return delegate.androidImage(src)
    }

    override fun appIcon(pkg: String): ImageBitmap? =
        if (permissions.allows(widgetId, WidgetPermission.APPS)) delegate.appIcon(pkg) else null

    override fun launcherIcon(key: String): ImageBitmap? =
        if (permissions.allows(widgetId, WidgetPermission.APPS)) delegate.launcherIcon(key) else null

    override fun launcherMask(key: String): ImageBitmap? =
        if (permissions.allows(widgetId, WidgetPermission.APPS)) delegate.launcherMask(key) else null

    override fun shortcuts(
        key: String,
        done: (Value) -> Unit,
    ) {
        if (!permissions.allows(widgetId, WidgetPermission.APPS)) return done(Lst(emptyList()))
        delegate.shortcuts(key) { list ->
            done(if (permissions.allows(widgetId, WidgetPermission.APPS)) list else Lst(emptyList()))
        }
    }

    override fun clipboardText(): String =
        if (permissions.allows(widgetId, WidgetPermission.CLIPBOARD)) delegate.clipboardText() else ""

    override fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    ) {
        val perm = permissionForAction(name)
        if (perm != null && !permissions.allows(widgetId, perm)) return
        val first = args.firstOrNull()?.toString().orEmpty()
        if (name == "url" && (first.startsWith("http://") || first.startsWith("https://")) && !permissions.allowsUrl(widgetId, first)) {
            return
        }
        if (name in PLATFORM_REQUEST_ACTIONS && first == "request" && !foreground()) return
        delegate.act(name, args) {
            if (perm == null || permissions.allows(widgetId, perm)) done()
        }
    }

    override fun guestFile(path: String): File? = delegate.guestFile(path)

    override fun fileUpdates(path: String): Flow<String> =
        permissions.observe(widgetId, WidgetPermission.FILES).flatMapLatest { allowed ->
            if (!allowed) {
                flowOf("")
            } else {
                delegate.fileUpdates(path).map { content ->
                    if (permissions.allows(widgetId, WidgetPermission.FILES)) content else ""
                }
            }
        }

    override fun terminal(
        command: String?,
        fontSize: Double?,
        owner: Owner,
    ): EmbeddedTerminal? =
        if (permissions.allows(widgetId, WidgetPermission.GUEST)) delegate.terminal(command, fontSize, owner) else null

    override fun browser(
        url: String?,
        js: Boolean,
        zoom: Double,
    ): EmbeddedBrowser? {
        val check: (String) -> Boolean = { target -> permissions.allowsUrl(widgetId, target) }
        if (url != null && !check(url)) return null
        if (!permissions.allows(widgetId, WidgetPermission.NETWORK)) return null
        return delegate.browserScoped(url, js, zoom, check)
    }

    override fun emitEvent(
        widgetId: String,
        port: String,
        value: Value,
        hop: Int,
        permissions: Set<String>,
    ) {
        delegate.emitEvent(this.widgetId, port, value, hop, permissions)
    }

    override suspend fun storageRead(
        key: String,
        scope: String,
    ): WidgetStorage.Result {
        val store = storage ?: return WidgetStorage.Result(false, WidgetStorage.STATUS_MISSING)
        if (!permissions.allows(widgetId, WidgetPermission.STORAGE)) {
            return WidgetStorage.Result(false, WidgetStorage.STATUS_DENIED)
        }
        return store.read(widgetId, key, parseScope(scope))
    }

    override suspend fun storageList(
        prefix: String,
        scope: String,
    ): WidgetStorage.Result {
        val store = storage ?: return WidgetStorage.Result(false, WidgetStorage.STATUS_MISSING)
        if (!permissions.allows(widgetId, WidgetPermission.STORAGE)) {
            return WidgetStorage.Result(false, WidgetStorage.STATUS_DENIED)
        }
        return store.listKeys(widgetId, prefix, parseScope(scope))
    }

    override fun storageQuota(): Value {
        val store = storage ?: return Null
        if (!permissions.allows(widgetId, WidgetPermission.STORAGE)) return Null
        return summaryToValue(store.inspect(widgetId))
    }

    override suspend fun storageAction(args: List<Value>): Value {
        val store = storage ?: return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_MISSING))
        if (!permissions.allows(widgetId, WidgetPermission.STORAGE)) {
            return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_DENIED))
        }
        val op = args.firstOrNull()?.toString() ?: return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_INVALID_KEY))
        return when (op) {
            "put", "putCache" -> {
                val key = args.getOrNull(1)?.takeIf { it != Null }?.toString()
                    ?: return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_INVALID_KEY))
                val raw = args.getOrNull(2) ?: Null
                val isJson = raw is Obj || raw is Lst || raw is Num || raw is Bool
                val payload = (if (isJson) Json.write(raw, MAX_TEXT) else null) ?: if (raw == Null) "" else raw.toString()
                val expectedVersion = (args.getOrNull(3) as? Num)?.v?.toLong()
                val scope = if (op == "putCache") WidgetStorage.Scope.CACHE else WidgetStorage.Scope.DURABLE
                resultToValue(store.write(widgetId, key, payload, isJson, scope, expectedVersion))
            }
            "get", "getCache" -> {
                val key = args.getOrNull(1)?.takeIf { it != Null }?.toString()
                    ?: return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_INVALID_KEY))
                val scope = if (op == "getCache") WidgetStorage.Scope.CACHE else WidgetStorage.Scope.DURABLE
                resultToValue(store.read(widgetId, key, scope))
            }
            "delete", "deleteCache" -> {
                val key = args.getOrNull(1)?.takeIf { it != Null }?.toString()
                    ?: return resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_INVALID_KEY))
                val scope = if (op == "deleteCache") WidgetStorage.Scope.CACHE else WidgetStorage.Scope.DURABLE
                resultToValue(store.delete(widgetId, key, scope))
            }
            "list", "listCache" -> {
                val prefix = args.getOrNull(1)?.takeIf { it != Null }?.toString() ?: ""
                val scope = if (op == "listCache") WidgetStorage.Scope.CACHE else WidgetStorage.Scope.DURABLE
                resultToValue(store.listKeys(widgetId, prefix, scope))
            }
            "clear" -> resultToValue(store.clearScope(widgetId, WidgetStorage.Scope.DURABLE))
            "clearCache" -> resultToValue(store.clearScope(widgetId, WidgetStorage.Scope.CACHE))
            "quota" -> summaryToValue(store.inspect(widgetId))
            else -> resultToValue(WidgetStorage.Result(false, WidgetStorage.STATUS_INVALID_KEY))
        }
    }

    override fun storageUpdates(): Flow<Unit>? = storage?.updates(widgetId)

    private fun parseScope(scope: String): WidgetStorage.Scope =
        if (scope == "cache") WidgetStorage.Scope.CACHE else WidgetStorage.Scope.DURABLE

    private fun resultToValue(r: WidgetStorage.Result): Value {
        val value =
            if (!r.ok || r.text == null) {
                Null
            } else if (r.isJson) {
                Json.parseOrText(r.text)
            } else {
                Str(r.text)
            }
        return Obj(
            mapOf(
                "ok" to if (r.ok) TRUE else FALSE,
                "status" to Str(r.status),
                "value" to value,
                "bytes" to Num(r.bytes.toDouble()),
                "version" to Num(r.version.toDouble()),
                "keys" to Lst(r.keys.map { Str(it) }),
            ),
        )
    }

    private fun summaryToValue(s: WidgetStorage.Summary): Value =
        Obj(
            mapOf(
                "ok" to TRUE,
                "status" to Str(WidgetStorage.STATUS_OK),
                "durableBytes" to Num(s.durableBytes.toDouble()),
                "durableLimit" to Num(s.durableLimitBytes.toDouble()),
                "durableCount" to Num(s.durableCount.toDouble()),
                "durableCountLimit" to Num(s.durableCountLimit.toDouble()),
                "cacheBytes" to Num(s.cacheBytes.toDouble()),
                "cacheLimit" to Num(s.cacheLimitBytes.toDouble()),
                "cacheCount" to Num(s.cacheCount.toDouble()),
                "cacheCountLimit" to Num(s.cacheCountLimit.toDouble()),
            ),
        )

    companion object {
        private val PLATFORM_REQUEST_ACTIONS = setOf("location", "calendar", "calls", "sms")
    }
}

fun deniedAndroidValue(
    name: String,
    arg: Value? = null,
): Value =
    when (name) {
        "location" -> Obj(mapOf("granted" to FALSE, "available" to FALSE, "lat" to Null, "lon" to Null, "accuracy" to Null, "time" to Null))
        "calendar" -> Obj(mapOf("granted" to FALSE, "events" to Lst(emptyList())))
        "calls" -> Obj(mapOf("available" to FALSE, "granted" to FALSE, "contactsGranted" to FALSE, "canCall" to FALSE, "items" to Lst(emptyList())))
        "sms" -> Obj(mapOf("available" to FALSE, "granted" to FALSE, "canSend" to FALSE, "contactsGranted" to FALSE, "threads" to Lst(emptyList()), "messages" to Lst(emptyList())))
        "notifications" ->
            if (arg != null) {
                Obj(
                    mapOf(
                        "available" to FALSE,
                        "status" to Str("denied"),
                        "count" to Num(0.0),
                        "total" to Num(0.0),
                        "complete" to dev.omalauncher.widgets.lang.TRUE,
                        "cursor" to Null,
                        "revision" to Num(0.0),
                        "items" to Lst(emptyList()),
                    ),
                )
            } else {
                Obj(mapOf("available" to FALSE, "count" to Num(0.0), "items" to Lst(emptyList())))
            }
        "airpods" -> Obj(mapOf("available" to FALSE, "connected" to FALSE, "left" to Null, "right" to Null, "case" to Null, "name" to Null, "anc" to Null))
        "speech" -> Obj(mapOf("available" to FALSE, "listening" to FALSE, "text" to Str(""), "final" to Str("")))
        "apps", "recent" -> Lst(emptyList())
        "drawer" -> Obj(mapOf("apps" to Lst(emptyList()), "linux" to Str("missing"), "monochrome" to FALSE, "labels" to FALSE, "work" to Null, "updates" to Num(0.0)))
        "strip" -> Obj(mapOf("apps" to Lst(emptyList()), "vertical" to FALSE, "monochrome" to FALSE, "bare" to FALSE, "border" to Null))
        else -> Null
    }
