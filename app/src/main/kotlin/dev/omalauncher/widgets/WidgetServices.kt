package dev.omalauncher.widgets

import android.app.ActivityManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import androidx.annotation.WorkerThread
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.BuildConfig
import dev.omalauncher.PickActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.apps.AppHandlers
import dev.omalauncher.apps.AppHit
import dev.omalauncher.apps.OfferedShortcut
import dev.omalauncher.apps.ShortcutMenu
import dev.omalauncher.apps.act
import dev.omalauncher.apps.actionWords
import dev.omalauncher.apps.allApps
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.appHasIcon
import dev.omalauncher.apps.appIconOf
import dev.omalauncher.apps.initials
import dev.omalauncher.apps.kind
import dev.omalauncher.apps.launchFlags
import dev.omalauncher.apps.linuxHits
import dev.omalauncher.apps.open
import dev.omalauncher.apps.profileKind
import dev.omalauncher.apps.recentApps
import dev.omalauncher.apps.toneOfIconAt32px
import dev.omalauncher.graphics.PixelIcons
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestShell
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.ShellPool
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.net.LocalNetwork
import dev.omalauncher.net.TrafficCategory
import dev.omalauncher.net.TrafficDecision
import dev.omalauncher.net.WebSocket
import dev.omalauncher.net.openHttp
import dev.omalauncher.net.pin
import dev.omalauncher.search.SearchScope
import dev.omalauncher.search.SearchSnapshot
import dev.omalauncher.search.SearchUrls
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.system.AssistantGrants
import dev.omalauncher.system.NotifyProducer
import dev.omalauncher.system.NotifyProducerKind
import dev.omalauncher.system.Owner
import dev.omalauncher.system.SharedRequests
import dev.omalauncher.system.blockingIo
import dev.omalauncher.system.capabilitiesValue
import dev.omalauncher.system.clipboardText
import dev.omalauncher.system.copyText
import dev.omalauncher.system.currentWorkPriority
import dev.omalauncher.system.openUrl
import dev.omalauncher.system.postNotification
import dev.omalauncher.system.readUpTo
import dev.omalauncher.system.registerNotExported
import dev.omalauncher.system.shareText
import dev.omalauncher.terminal.WhenDone
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Col
import dev.omalauncher.widgets.lang.KeyNames
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_TEXT
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Pins
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.lang.textOrNull
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.runtime.Acceleration
import dev.omalauncher.widgets.runtime.AirPods
import dev.omalauncher.widgets.runtime.Alarm
import dev.omalauncher.widgets.runtime.Compass
import dev.omalauncher.widgets.runtime.Connectivity
import dev.omalauncher.widgets.runtime.Media
import dev.omalauncher.widgets.runtime.Modes
import dev.omalauncher.widgets.runtime.Motion
import dev.omalauncher.widgets.runtime.Notifications
import dev.omalauncher.widgets.runtime.PhoneCalls
import dev.omalauncher.widgets.runtime.PhoneSms
import dev.omalauncher.widgets.runtime.PickedImages
import dev.omalauncher.widgets.runtime.PolledBatchCache
import dev.omalauncher.widgets.runtime.SecretBox
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.SharedHttpKey
import dev.omalauncher.widgets.runtime.SharedServices
import dev.omalauncher.widgets.runtime.SharedSourceRegistry
import dev.omalauncher.widgets.runtime.SharedSourceStats
import dev.omalauncher.widgets.runtime.Sim
import dev.omalauncher.widgets.runtime.SourceSharingPolicy
import dev.omalauncher.widgets.runtime.Streams
import dev.omalauncher.widgets.runtime.Surroundings
import dev.omalauncher.widgets.runtime.SystemPanels
import dev.omalauncher.widgets.runtime.Volume
import dev.omalauncher.widgets.runtime.battery
import dev.omalauncher.widgets.runtime.import
import dev.omalauncher.widgets.runtime.watchFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

private const val DRAWER_EVERY_MS = 200L

private const val STRIP_APPS = 20

private const val MAX_OFFERED = 64

private const val MAX_FILE_BYTES = 8 shl 20
private const val NOTIFY_CHANNEL = "widgets"

internal class DrawerRows<K, V : Any> {
    private var previous = HashMap<String, Pair<K, V>>()
    private var previousItems: List<*>? = null
    private var previousOrder: List<String>? = null

    fun <T> render(
        items: List<T>,
        key: (T) -> String,
        fields: (T) -> K,
        build: (K) -> V,
    ): List<V> {
        val known = if (previousItems === items) previousOrder?.takeIf { it.size == items.size } else null
        return if (known != null) renderStable(items, known, key, fields, build)
        else if (previousItems === items && items.size >= 32) renderRecording(items, key, fields, build)
        else renderNew(items, key, fields, build)
    }

    private fun <T> renderNew(
        items: List<T>, key: (T) -> String, fields: (T) -> K, build: (K) -> V,
    ): List<V> {
        val next = HashMap<String, Pair<K, V>>(items.size)
        val result = items.map { item ->
            val id = key(item)
            val input = fields(item)
            val row = previous[id]?.takeIf { it.first == input } ?: (input to build(input))
            next[id] = row
            row.second
        }
        previous = next
        previousItems = items.takeIf { next.size == items.size && items.size >= 32 }
        previousOrder = null
        return result
    }

    private fun <T> renderRecording(
        items: List<T>, key: (T) -> String, fields: (T) -> K, build: (K) -> V,
    ): List<V> {
        val next = HashMap<String, Pair<K, V>>(items.size)
        val order = ArrayList<String>(items.size)
        val result = items.map { item ->
            val id = key(item)
            val input = fields(item)
            val row = previous[id]?.takeIf { it.first == input } ?: (input to build(input))
            next[id] = row
            order.add(id)
            row.second
        }
        previous = next
        previousItems = items.takeIf { next.size == items.size && items.size >= 32 }
        previousOrder = order.takeIf { previousItems != null }
        return result
    }

    private fun <T> renderStable(
        items: List<T>, known: List<String>, key: (T) -> String, fields: (T) -> K, build: (K) -> V,
    ): List<V> {
        var next: HashMap<String, Pair<K, V>>? = null
        var order: ArrayList<String>? = null
        var changes: Array<Pair<K, V>?>? = null
        val result = ArrayList<V>(items.size)
        var i = 0
        for (item in items) {
            val id = key(item)
            val input = fields(item)
            val old = previous[id]
            val row = old?.takeIf { it.first == input } ?: (input to build(input))
            if (next == null && (i >= known.size || id != known[i])) {
                next = HashMap(items.size)
                order = ArrayList(items.size)
                for (j in 0 until i) {
                    val prefix = known[j]
                    next[prefix] = changes?.get(j) ?: previous.getValue(prefix)
                    order.add(prefix)
                }
            }
            if (next != null) {
                next[id] = row
                order?.add(id)
            } else if (row !== old) {
                val pending = changes ?: arrayOfNulls<Pair<K, V>>(known.size).also { changes = it }
                pending[i] = row
            }
            result.add(row.second)
            i++
        }
        if (next != null) {
            previous = next
            previousItems = items.takeIf { next.size == i && i >= 32 }
            previousOrder = order.takeIf { previousItems != null }
        } else if (i != known.size) {
            val prefix = HashMap<String, Pair<K, V>>(i)
            for (j in 0 until i) {
                val id = known[j]
                prefix[id] = changes?.get(j) ?: previous.getValue(id)
            }
            previous = prefix
            previousItems = null
            previousOrder = null
        } else {
            changes?.forEachIndexed { j, row ->
                if (row != null) previous[known[j]] = row
            }
        }
        return result
    }
}

class WidgetServices(
    private val context: Context,
    private val proot: Proot,
    private val runtime: Runtime,
    private val scope: CoroutineScope,
) : Services, SharedServices, ScopedRemoteFileAccess {
    val shells = ShellPool(proot, GuestOwner.WidgetAction(null), size = 3, reserved = 1, guestPriority = runtime.guestPriority)

    private val actionShell = GuestShell(proot, GuestOwner.WidgetAction(null))
    private val streams = Streams(proot, scope, runtime.resources)

    val media = Media(context)
    private val mediaFeeds = media.feeds(scope)
    private val notifications = Notifications(context, media, ::profileKind)
    val volume = Volume(context)
    private val alarm = Alarm(context)
    private val modes = Modes(context, runtime.powerState)
    private val sim = Sim(context)
    val connectivity = Connectivity(context)
    private val motion = Motion(context)
    private val acceleration = Acceleration(context)
    val surroundings = Surroundings(context)
    private val compass = Compass(context)
    val airpods = AirPods(context, scope)
    val grants = AssistantGrants.of(context).apply { sync() }
    private val confirm = { runtime.openSettings(SettingsPage.Permissions) }
    val calls = PhoneCalls(context, media, grants, confirm)
    val sms = PhoneSms(context, grants, confirm)
    private val panels = SystemPanels(context)
    private val http = WidgetHttp(context) { runtime.trafficPolicy }
    private val sockets = WidgetSockets(context) { runtime.trafficPolicy }
    private val sounds = WidgetSounds(context, scope)

    var launcherAction: ((String) -> Unit)? = null

    internal var appHandlers: AppHandlers? = null

    /** View haptics follow the user's touch feedback setting and need no permission. */
    var view: View? = null

    private val commands =
        SharedRequests<String, ShellResult>(scope, windowMillis = 1000, now = SystemClock::elapsedRealtime, context = Dispatchers.IO)

    val sharingStats = SharedSourceStats()
    private val polledBatch = PolledBatchCache(sharingStats)
    private val sharedHttp = SharedSourceRegistry(scope, sharingStats)
    private val networkGeneration = AtomicLong(1L)

    init {
        val connectivity = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        if (connectivity != null) {
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    private fun bump() {
                        sharedHttp.invalidateNetwork(networkGeneration.incrementAndGet())
                        runtime.trafficPolicy.onConnectivityChanged(this@WidgetServices.connectivity.snapshot())
                    }

                    override fun onAvailable(network: Network) = bump()

                    override fun onLost(network: Network) = bump()

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) = bump()
                }
            try {
                connectivity.registerDefaultNetworkCallback(callback)
            } catch (_: RuntimeException) {
            }
        }
    }

    override suspend fun cmd(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult {
        val priority = currentWorkPriority()
        return commands.run(command) { shells.run(command, priority, timeoutSeconds) }
    }

    override suspend fun stream(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    ) = streams.collect(widgetId, command, onLine)

    override suspend fun android(name: String): Value =
        when (name) {
            "battery" -> withContext(Dispatchers.IO) { battery(context) }
            "power" -> withContext(Dispatchers.IO) { power() }
            "network" -> withContext(Dispatchers.IO) { network() }
            "system" -> system()
            else -> android(name, null)
        }

    override fun androidBatch(
        name: String,
        arg: Value?,
        batchId: Long,
    ): Value = polledBatch.getOrSample(batchId, name, arg) { android(name, arg) }

    override fun android(
        name: String,
        arg: Value?,
    ): Value =
        when (name) {
            "notifications" -> notifications.value(arg)
            "battery" -> battery(context)
            "power" -> power()
            "device" -> device()
            "network" -> network()
            "connectivity" -> connectivity.value()
            "media" -> media.value()
            "volume" -> volume.value()
            "alarm" -> alarm.value()
            "modes" -> modes.value()
            "sim" -> sim.value()
            "airpods" -> airpods.value()
            "apps" -> apps()
            "agents" -> agents()
            "tasks" -> tasksValue(runtime.taskCenter.snapshot())
            "recent" -> recent()
            "drawer" -> drawer()
            "strip" -> strip()
            "modifiers" -> modifiers()
            "capabilities" -> capabilitiesValue(runtime.capabilities.readAll())
            else -> throw WidgetError("unknown android source $name")
        }

    private val shared = HashMap<String, Flow<Value>?>()

    override fun androidUpdates(name: String): Flow<Value>? = androidUpdates(name, null)

    override fun androidUpdates(
        name: String,
        arg: Value?,
    ): Flow<Value>? =
        when {
            name == "media" -> mediaFeeds.full()
            name == "notifications" && arg != null -> notifications.updates(arg)
            else -> shared.getOrPut(name) { updatesOf(name)?.shareIn(scope, SharingStarted.WhileSubscribed(0, 0), replay = 1) }
        }

    override fun mediaPlaybackUpdates(): Flow<Value> = mediaFeeds.playback()

    private fun updatesOf(name: String): Flow<Value>? =
        when (name) {
            "notifications" -> notifications.updates()
            "volume" -> volume.updates()
            "alarm" -> alarm.updates()
            "modes" -> modes.updates()
            "sim" -> sim.updates()
            "connectivity" -> connectivity.updates()
            "motion" -> motion.updates()
            "acceleration" -> acceleration.updates()
            "environment" -> surroundings.updates()
            "compass" -> compass.updates()
            "steps" -> runtime.steps.updates()
            "location" -> runtime.location.updates()
            "calendar" -> runtime.calendar.updates()
            "calls" -> calls.updates()
            "sms" -> sms.updates()
            "airpods" -> airpods.updates()
            "apps" -> snapshotFlow { apps() }.flowOn(Dispatchers.Default)
            "agents" -> snapshotFlow { agents() }
            "tasks" -> runtime.taskCenter.tasks.map(::tasksValue)
            "recent" -> snapshotFlow { recent() }
            "strip" -> snapshotFlow { strip() }.flowOn(Dispatchers.Default)
            "modifiers" -> snapshotFlow { modifiers() }
            "capabilities" -> runtime.capabilities.observeAll().map(::capabilitiesValue)
            "drawer" -> runtime.bootstrap.state.map(::linuxWord).distinctUntilChanged().flatMapLatest {
                val rows = DrawerRows<AppFields, Value>()
                snapshotFlow { drawer(rows) }.transform {
                    emit(it)
                    delay(DRAWER_EVERY_MS)
                }
            }.flowOn(Dispatchers.Default)
            "battery" ->
                callbackFlow {
                    // The broadcast is sticky: registering delivers the current state at once.
                    val receiver = context.registerNotExported(IntentFilter(Intent.ACTION_BATTERY_CHANGED)) { trySend(battery(it)) }
                    awaitClose { context.unregisterReceiver(receiver) }
                }.distinctUntilChanged()
            else -> null
        }

    override fun androidImage(src: String) = if (src.startsWith("notif:")) notifications.image(src) else media.art(src)

    internal fun attachPublishedNotifications(
        published: dev.omalauncher.widgets.runtime.PublishedNotificationStore,
        connections: WidgetConnections,
    ) {
        notifications.published = published
        notifications.connections = connections
    }

    override fun notificationsRead(args: List<Value>): Value = notifications.read(args)

    override fun notificationsReadFor(
        widgetId: String?,
        args: List<Value>,
    ): Value = notifications.read(args, readerWidgetId = widgetId, canReadNotifications = true)

    override fun notificationsUpdatesFor(
        widgetId: String?,
        arg: Value?,
    ): Flow<Value>? =
        notifications.updates(arg, readerWidgetId = widgetId)

    override fun notificationControl(args: List<Value>): Value = notifications.controlWithOutcome(args)

    override fun notifyPublish(
        widgetId: String,
        args: List<Value>,
    ): Value =
        notifications.published?.publish(
            NotifyProducer(NotifyProducerKind.WIDGET, widgetId),
            args,
            imageLoader = { src -> androidImage(src) },
        ) ?: Null

    override fun notifyCancel(
        widgetId: String,
        logicalId: String,
    ): Value =
        notifications.published?.cancel(
            NotifyProducer(NotifyProducerKind.WIDGET, widgetId),
            logicalId,
        ) ?: Null

    override fun speechUpdates(owner: Any) = runtime.dictation.updates(owner)

    override fun searchUpdates(
        query: () -> String,
        allowContacts: () -> Boolean,
        allowFiles: () -> Boolean,
    ): Flow<Value> =
        snapshotFlow {
            listOf(
                query().trim(),
                LauncherStyle.activeSearchSources,
                LauncherStyle.searchWebEngine,
                LauncherStyle.searchExplicitOnly,
                if ("files" in LauncherStyle.searchSources) runtime.fileSearchIndex.revision else 0,
            )
        }.distinctUntilChanged()
            .flatMapLatest { state ->
                val q = state[0] as String
                @Suppress("UNCHECKED_CAST")
                val sources = state[1] as List<String>
                val webEngine = state[2] as String
                val explicitOnly = state[3] as Boolean
                runtime.searchEngine.results(q, sources.toSet()).map { searchValue(it, webEngine, explicitOnly, allowContacts(), allowFiles()) }
            }.flowOn(Dispatchers.Default)

    private fun searchValue(
        snap: SearchSnapshot,
        webEngine: String,
        explicitOnly: Boolean,
        allowContacts: Boolean,
        allowFiles: Boolean,
    ): Value {
        val visibleSections =
            snap.sections.mapNotNull { sec ->
                val filtered =
                    sec.hits.filter { hit ->
                        when (hit.scope) {
                            SearchScope.PUBLIC -> true
                            SearchScope.CONTACTS -> allowContacts
                            SearchScope.FILES -> allowFiles
                        }
                    }
                if (filtered.isEmpty()) null else sec.copy(hits = filtered)
            }
        return Obj(
            mapOf(
                "query" to Str(snap.query),
                "sections" to Lst(
                    visibleSections.map { sec ->
                        Obj(
                            mapOf(
                                "id" to Str(sec.id),
                                "title" to Str(sec.label),
                                "hits" to Lst(
                                    sec.hits.map { hit ->
                                        Obj(
                                            mapOf(
                                                "id" to Str(hit.id),
                                                "source" to Str(hit.sourceId),
                                                "title" to Str(hit.title),
                                                "subtitle" to Str(hit.subtitle),
                                                "score" to Num(hit.score.toDouble()),
                                                "exact" to bool(hit.exact),
                                            ),
                                        )
                                    },
                                ),
                            ),
                        )
                    },
                ),
                "explicitOnly" to bool(explicitOnly),
                "web" to
                    if (snap.query.isNotEmpty() && SearchUrls.buildWebSearchUrl(webEngine, snap.query) != null) {
                        Obj(mapOf("query" to Str(snap.query), "enabled" to bool(true)))
                    } else {
                        Null
                    },
            ),
        )
    }

    override fun speech(
        owner: Any,
        word: String,
    ) = runtime.dictation.act(owner, word)

    override fun heard(owner: Any) = runtime.dictation.heard(owner)

    private fun profileKind(user: UserHandle): String? =
        if (user == Process.myUserHandle()) null else profileKind(context.getSystemService(UserManager::class.java).getSerialNumberForUser(user))

    private fun profileKind(profile: Long?): String? = profile?.let { if (runtime.androidApps.cloned(it)) "clone" else "work" }

    private val appsByPackage by derivedStateOf { runtime.androidApps.apps.groupBy { it.component.packageName } }

    override fun appIcon(pkg: String): ImageBitmap? {
        val apps = runtime.androidApps
        val copies = appsByPackage[pkg.substringBefore('@')] ?: return null
        val app =
            when (pkg.substringAfter('@', "")) {
                "work" -> copies.firstOrNull { it.work }
                "clone" -> copies.firstOrNull { it.clone }
                "" -> copies.firstOrNull { it.profile == null } ?: copies.first()
                else -> null
            } ?: return null
        val key = androidAppKey(app.component, app.profile)
        return apps.icon(key, LauncherStyle.monochromeDrawer)
    }

    override fun launcherIcon(key: String) = offered[key]?.let { (_, s) -> s.icon } ?: appIconOf(runtime, key, mono = false, requestIfMissing = true)

    override fun pixelIcon(name: String) = PixelIcons.named(context, name)

    override fun launcherMask(key: String) = offered[key]?.let { (_, s) -> s.mask } ?: appIconOf(runtime, key, mono = true, requestIfMissing = true)

    private val offered = ConcurrentHashMap<String, Pair<ShortcutMenu, OfferedShortcut>>()
    private var offeredCount = 0

    override fun shortcuts(
        key: String,
        done: (Value) -> Unit,
    ) {
        val app = (hitOf(key) as? AppHit.Android)?.app
        val menu = app?.let { appHandlers?.shortcuts?.invoke(it) } ?: return done(Lst(emptyList()))
        scope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { menu.load() }.getOrDefault(emptyList()) }
            if (offered.size > MAX_OFFERED) offered.clear()
            done(
                Lst(
                    list.map { s ->
                        val k = "x:" + offeredCount++
                        offered[k] = menu to s
                        Obj(mapOf("key" to Str(k), "name" to Str(s.label), "icon" to Str("icon:$k")))
                    },
                ),
            )
        }
    }

    override fun terminal(
        command: String?,
        fontSize: Double?,
        owner: Owner,
    ) = runtime.terminals.create(command, fontSize, owner)

    override fun browser(
        url: String?,
        js: Boolean,
        zoom: Double,
    ) = EmbeddedBrowser(runtime.terminals, url, js, zoom)

    override fun browserScoped(
        url: String?,
        js: Boolean,
        zoom: Double,
        allowUrl: (String) -> Boolean,
    ) = EmbeddedBrowser(runtime.terminals, url, js, zoom, allowUrl)

    override fun emitEvent(
        widgetId: String,
        port: String,
        value: Value,
        hop: Int,
        permissions: Set<String>,
    ) {
        runtime.widgets.eventBroker.publish(widgetId, port, value, hop, permissions)
    }

    // Resolved again for every read, so a folder swapped for a link out of Linux isn't followed.
    override fun fileUpdates(path: String) = watchFile { guestFile(path) }

    override fun guestFile(path: String): File? {
        val p = if (path.startsWith("~/")) Proot.GUEST_HOME + "/" + path.removePrefix("~/") else path
        return proot.guestFile(p)
    }

    /** The guest can't identify the phone: it has no DMI tables, and /system isn't mounted. */
    private fun device(): Value =
        Obj(
            mapOf(
                "model" to Str(Build.MODEL),
                "maker" to Str(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }),
                "android" to Str(Build.VERSION.RELEASE),
                "sdk" to Num(Build.VERSION.SDK_INT.toDouble()),
                "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
            ),
        )

    /** Some phones don't let apps read the cores' max clock. */
    private val maxFreq by lazy {
        (0 until java.lang.Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
            runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }.maxOrNull()
    }

    /** Android counts the bytes for every app, with no permission needed; a phone that doesn't keep a counter answers -1. */
    @WorkerThread
    private fun network(): Value {
        fun bytes(v: Long) = if (v == TrafficStats.UNSUPPORTED.toLong()) Null else Num(v.toDouble())
        return Obj(
            mapOf(
                "rx" to bytes(TrafficStats.getTotalRxBytes()),
                "tx" to bytes(TrafficStats.getTotalTxBytes()),
                "mobileRx" to bytes(TrafficStats.getMobileRxBytes()),
                "mobileTx" to bytes(TrafficStats.getMobileTxBytes()),
                "uptime" to Num(SystemClock.elapsedRealtime() / 1000.0),
            ),
        )
    }

    private suspend fun system(): Value {
        val hardware = withContext(Dispatchers.IO) { hardware() }
        return Obj(
            hardware +
                mapOf(
                    "theme" to (runtime.themes.current?.title?.let(::Str) ?: Null),
                    "apps" to Num(runtime.androidApps.shownApps.size.toDouble()),
                ),
        )
    }

    @WorkerThread
    private fun hardware(): Map<String, Value> {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val data = StatFs(Environment.getDataDirectory().path)
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        fun num(v: Long) = Num(v.toDouble())
        return mapOf(
            "kernel" to Str(System.getProperty("os.version").orEmpty()),
            "uptime" to num(SystemClock.elapsedRealtime() / 1000),
            "memory" to Obj(mapOf("total" to num(memory.totalMem), "used" to num(memory.totalMem - memory.availMem), "available" to num(memory.availMem))),
            "storage" to Obj(mapOf("total" to num(data.totalBytes), "used" to num(data.totalBytes - data.availableBytes), "free" to num(data.availableBytes))),
            "cpu" to
                Obj(
                    mapOf(
                        "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                        "maker" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                        "hardware" to Str(Build.HARDWARE),
                        "cores" to num(java.lang.Runtime.getRuntime().availableProcessors().toLong()),
                        "abi" to Str(Build.SUPPORTED_ABIS.firstOrNull().orEmpty()),
                        "maxMhz" to (maxFreq?.let { num(it / 1000) } ?: Null),
                    ),
                ),
            "display" to
                Obj(
                    mapOf(
                        "width" to (mode?.let { num(it.physicalWidth.toLong()) } ?: Null),
                        "height" to (mode?.let { num(it.physicalHeight.toLong()) } ?: Null),
                        "hz" to (mode?.let { Num(Math.round(it.refreshRate).toDouble()) } ?: Null),
                        "dpi" to num(context.resources.displayMetrics.densityDpi.toLong()),
                    ),
                ),
            "build" to Str(Build.DISPLAY),
            "codename" to Str(Build.DEVICE),
            "patch" to Str(Build.VERSION.SECURITY_PATCH),
            "locale" to Str(java.util.Locale.getDefault().toLanguageTag()),
            "timezone" to Str(java.util.TimeZone.getDefault().id),
            "launcher" to Str(BuildConfig.VERSION_NAME),
        )
    }

    private fun apps(): Value =
        Lst(
            runtime.androidApps.shownApps.take(Builtins.MAX_LIST).map { app ->
                val kind = profileKind(app.profile)
                val usage = "a:" + app.key
                Obj(
                    mapOf(
                        "key" to Str(app.key),
                        "name" to Str(app.label),
                        "package" to Str(app.component.packageName),
                        "component" to Str(app.component.flattenToShortString()),
                        "profile" to (kind?.let(::Str) ?: Null),
                        "system" to bool(app.system),
                        "icon" to Str("app:${app.component.packageName}${kind?.let { "@$it" } ?: ""}"),
                        "score" to Num(Math.round(runtime.usage.score(usage) * 10.0) / 10.0),
                        "last" to (runtime.usage.last(usage)?.let { Num((it / 1000).toDouble()) } ?: Null),
                    ),
                )
            },
        )

    private fun agents(): Value {
        fun agent(a: Agent): Value {
            // The drawer entry AgentStore.managed() writes for it.
            val key = "l:agent-${a.bin}"
            return Obj(
                mapOf(
                    "bin" to Str(a.bin),
                    "name" to Str(a.name),
                    "description" to Str(context.getString(a.description)),
                    "command" to Str(a.command),
                    "key" to Str(key),
                    "icon" to Str(iconUrl(key)),
                ),
            )
        }
        val store = runtime.agents
        return Obj(mapOf("default" to (store.default?.let(::agent) ?: Null), "installed" to Lst(store.installed.map(::agent))))
    }

    private fun tasksValue(list: List<dev.omalauncher.system.TaskRecord>): Value =
        Lst(
            list.map { task ->
                val fields =
                    mutableMapOf<String, Value>(
                        "id" to Str(task.id),
                        "kind" to Str(task.kind.wire),
                        "title" to Str(task.title),
                        "state" to Str(task.state.wire),
                        "startedAt" to Num(task.startedAtMs.toDouble()),
                        "canCancel" to bool(task.canCancel),
                        "canResume" to bool(task.canResume),
                        "runLate" to bool(task.runLate),
                    )
                task.detail?.let { fields["detail"] = Str(it) }
                task.finishedAtMs?.let { fields["finishedAt"] = Num(it.toDouble()) }
                task.result?.let { fields["result"] = Str(it) }
                when (val p = task.progress) {
                    is dev.omalauncher.system.TaskProgress.Fraction -> {
                        fields["progress"] = Num(p.current.toDouble())
                        fields["total"] = Num(p.total.toDouble())
                    }
                    dev.omalauncher.system.TaskProgress.Indeterminate -> fields["indeterminate"] = bool(true)
                    dev.omalauncher.system.TaskProgress.None -> Unit
                }
                Obj(fields)
            },
        )

    private fun recent(): Value =
        Lst(
            recentApps(runtime, Builtins.MAX_LIST).map { hit ->
                Obj(
                    mapOf(
                        "key" to Str(hit.key),
                        "kind" to Str(hit.kind),
                        "name" to Str(hit.label),
                        "icon" to Str(iconUrl(hit.key)),
                        "score" to Num(Math.round(runtime.usage.score(hit.key) * 10.0) / 10.0),
                        "last" to (runtime.usage.last(hit.key)?.let { Num((it / 1000).toDouble()) } ?: Null),
                    ),
                )
            },
        )

    /** The package manager took long enough per app for [voice] to freeze home: it's asked once for the whole list. */
    private fun iconUrl(
        key: String,
        mono: Boolean = LauncherStyle.monochromeIcons,
    ) = (if (mono) "mask:" else "icon:") + key

    private data class AppFields(
        val hit: AppHit,
        val voice: Boolean,
        val mono: Boolean,
        val dot: Boolean,
        val tone: dev.omalauncher.apps.IconTone?,
        val aliases: List<String>,
        val paused: Boolean,
        val hasIcon: Boolean,
        val score: Long,
        val last: Long?,
        val locale: java.util.Locale,
    )

    private fun appFields(hit: AppHit, voice: Boolean, mono: Boolean, locale: java.util.Locale): AppFields {
        val key = hit.key
        return AppFields(
            hit, voice, mono, hit.hasDot,
            appIconOf(runtime, key, false)?.let(::toneOfIconAt32px),
            runtime.searchAliases.aliasesFor(key),
            hit.paused(runtime), appHasIcon(runtime, key, mono),
            Math.round(runtime.usage.score(key) * 10.0), runtime.usage.last(key), locale,
        )
    }

    private fun appValue(fields: AppFields): Value {
        val (hit, voice, mono, dot, tone) = fields
        return Obj(
            mapOf(
                "key" to Str(hit.key),
                "kind" to Str(hit.kind),
                "name" to Str(hit.label),
                "label" to Str(if (dot) context.getString(R.string.home_app_has_notifications, hit.spoken) else hit.spoken),
                "dot" to bool(dot),
                "icon" to Str(iconUrl(hit.key, mono)),
                "mask" to Str("mask:" + hit.key),
                "profile" to (hit.profileKind?.let(::Str) ?: Null),
                "alias" to (hit.alias?.let(::Str) ?: Null),
                "aliases" to Lst(fields.aliases.map(::Str)),
                "paused" to bool(fields.paused),
                "hasIcon" to bool(fields.hasIcon),
                "initials" to Str(initials(hit.label)),
                "archived" to bool(hit is AppHit.Android && hit.app.archived),
                "actions" to Lst(hit.actionWords(voice = voice).map(::Str)),
                "score" to Num(fields.score / 10.0),
                "last" to (fields.last?.let { Num((it / 1000).toDouble()) } ?: Null),
                "color" to (tone?.let { Col(null, it.argb) } ?: Null),
                "hue" to (tone?.hue?.let(::Num) ?: Null),
                "light" to (tone?.let { Num(Math.round(it.light * 100) / 100.0) } ?: Null),
            ),
        )
    }

    private fun strip(): Value {
        val apps = if (runtime.appsListed) recentApps(runtime, STRIP_APPS) else emptyList()
        val voice = runtime.canTalk
        val locale = context.resources.configuration.locales[0]
        return Obj(
            mapOf(
                "apps" to Lst(apps.map { appValue(appFields(it, voice, LauncherStyle.monochromeIcons, locale)) }),
                "vertical" to bool(runtime.widgets.stripVertical),
                "monochrome" to bool(LauncherStyle.monochromeIcons),
                "bare" to bool(LauncherStyle.bareAppIcons),
                "border" to Col(null, LauncherStyle.tileBorder.toArgb()),
            ),
        )
    }

    private val drawerHits by derivedStateOf {
        val apps = runtime.androidApps
        val hits =
            runtime.widgets.apps().sortedBy { it.name.lowercase() }.map { AppHit.Owl(it) } + linuxHits(runtime) +
                apps.shownShortcuts.filter { !it.work }.map { AppHit.Shortcut(it) } + apps.shownApps.filter { !it.work }.map { AppHit.Android(it) } +
                apps.shownShortcuts.filter { it.work }.map { AppHit.Shortcut(it) } + apps.shownApps.filter { it.work }.map { AppHit.Android(it) }
        hits.take(Builtins.MAX_LIST)
    }

    private fun drawer(rows: DrawerRows<AppFields, Value> = DrawerRows()): Value {
        val apps = runtime.androidApps
        val voice = runtime.canTalk
        val locale = context.resources.configuration.locales[0]
        val mono = LauncherStyle.monochromeDrawer
        val list = rows.render(drawerHits, { it.key }, { appFields(it, voice, mono, locale) }, ::appValue)
        val work = if (apps.workProfiles.isEmpty()) Null else Obj(mapOf("paused" to bool(apps.workProfiles.any { apps.paused(it) })))
        return Obj(
            mapOf(
                "apps" to Lst(list),
                "linux" to Str(linuxWord(runtime.bootstrap.state.value)),
                "monochrome" to bool(LauncherStyle.monochromeDrawer),
                "labels" to bool(LauncherStyle.drawerLabels),
                "work" to work,
                "updates" to Num((runtime.updates.pending?.count ?: 0).toDouble()),
            ),
        )
    }

    /** Android sends no broadcast when the battery's current changes, and phones disagree on its units and sign. */
    @WorkerThread
    private fun power(): Value {
        val manager = context.getSystemService(BatteryManager::class.java)
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val onBattery = (intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) == 0
        // Integer.MIN_VALUE where the phone doesn't say.
        fun property(id: Int) = manager?.getIntProperty(id)?.takeIf { it != Int.MIN_VALUE }
        // Most phones report µA and µAh, some (OnePlus) mA and mAh: with the screen on a phone draws over 20 mA, and a
        // battery holds more than 20 mAh until it's all but empty, so a smaller number is already in milli.
        fun milli(v: Int) = if (abs(v) < 20_000) v.toDouble() else v / 1000.0
        // Into the battery is positive. Some phones say it the other way round, which the direction it must flow shows.
        fun current(id: Int) =
            property(id)?.let(::milli)?.let { if ((charging && it < 0) || (onBattery && it > 0)) -it else it }?.roundToInt()
        val now = current(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }?.let { it / 1000.0 }
        // Hidden extras most phones fill in while plugged in, in µA and µV, and 0 otherwise.
        fun charger(name: String) = intent?.getIntExtra(name, 0)?.takeIf { it > 0 && !onBattery }
        val chargeTime = manager?.computeChargeTimeRemaining()?.takeIf { it >= 0 }
        fun num(v: Number?) = v?.let { Num(it.toDouble()) } ?: Null
        return Obj(
            mapOf(
                "current" to num(now),
                "currentAvg" to num(current(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)),
                "watts" to num(if (now != null && voltage != null) Math.round(now * voltage / 10.0) / 100.0 else null),
                "charge" to num(property(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf { it > 0 }?.let(::milli)?.roundToInt()),
                "chargeTime" to num(chargeTime?.let { it / 1000 }),
                "maxCurrent" to num(charger("max_charging_current")?.let { (it / 1000.0).roundToInt() }),
                "maxVoltage" to num(charger("max_charging_voltage")?.let { Math.round(it / 100_000.0) / 10.0 }),
            ),
        )
    }

    private fun modifiers(): Value = Obj(runtime.keyboard.latches.mapValues { (_, m) -> Str(m.latch.name.lowercase()) })

    override fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    ) {
        if (args.firstOrNull() == Null) return
        val arg = args.firstOrNull()?.toString().orEmpty()
        if (name == "run") return run(arg) { done() }
        when (name) {
            "pressKey" -> return KeyNames.combo(arg)?.let { runtime.keyboard.flush(); runtime.keyboard.press(it) } ?: Unit
            "typeText" -> return runtime.keyboard.run { flush(); type(arg) }
            "latch" -> return runtime.keyboard.latch(arg, args.getOrNull(1).textOrNull())
            "pickImages" -> return runtime.keyboard.pickImages()
            "location" -> return runtime.location.request()
            "steps" -> return runtime.steps.request()
            "calendar" ->
                return when {
                    arg == "request" -> runtime.calendar.request()
                    args.getOrNull(1) == Null -> Unit
                    else -> runtime.calendar.open(args.getOrNull(1))
                }
            "calls" -> {
                if (args.getOrNull(1) == Null) return
                return when (arg) {
                    "request" -> calls.request()
                    "call" -> calls.call(args.getOrNull(1))
                    "open" -> calls.open(args.getOrNull(1))
                    "contact" -> calls.contact(args.getOrNull(1))
                    "delete" -> calls.delete(args.getOrNull(1))
                    "undo" -> calls.undo()
                    else -> Unit
                }
            }
            "sms" -> {
                if (args.getOrNull(1) == Null) return
                return when (arg) {
                    "request" -> sms.request()
                    "send" -> sms.send(args.getOrNull(1), args.getOrNull(2))
                    "open" -> sms.open(args.getOrNull(1))
                    else -> Unit
                }
            }
        }
        when (name) {
            "terminal" -> runtime.terminal(arg, args.getOrNull(1)?.toString() ?: arg.substringBefore(' '), whenDone = WhenDone.KEEP)
            "app" -> runtime.launchApp(arg, GuestOwner.AppWindow(arg.substringBefore(' ')))
            "url" -> if (!context.openUrl(arg)) Toast.makeText(context, context.getString(R.string.widgets_no_app_opens, arg), Toast.LENGTH_SHORT).show()
            "launcher" -> launcherAction?.invoke(arg)
            "media" -> media.control(arg, args.getOrNull(1))
            "volume" -> volume.control(args[0], args.getOrNull(1).textOrNull())
            "notification" -> notifications.controlWithOutcome(args)
            "settings" -> panels.open(arg, media.playingPackage())
            "androidApp" -> openAndroidApp(arg)
            "copy" -> copy(arg)
            "act" -> Unit
            "notify" -> notify(arg, args.getOrNull(1).textOrNull())
            "torch" -> modes.torch(args[0])
            "airpods" -> airpods.control(arg, args.getOrNull(1))
            // Notification access lets the launcher switch it; without it, the setting that grants it. Granted but not
            // bound yet: Android's own DND setting this time, while the listener binds again for the next tap.
            "dnd" ->
                when {
                    !media.granted -> media.openAccessSettings()
                    !modes.dnd(args[0]) { panels.open("dnd") } -> {
                        media.reconnect()
                        panels.open("dnd")
                    }
                }
            "share" -> share(arg)
            // Android's own touch feedback effects, so the user's setting still decides.
            "haptic" ->
                view?.performHapticFeedback(
                    when (args.firstOrNull().textOrNull()) {
                        "light" -> HapticFeedbackConstants.CLOCK_TICK
                        "strong" -> HapticFeedbackConstants.LONG_PRESS
                        else -> HapticFeedbackConstants.VIRTUAL_KEY
                    },
                )
            "open" -> if (!runtime.searchEngine.open(arg)) openApp(arg)
            "webSearch" -> openWebSearchAction(arg, args.getOrNull(1).textOrNull())
            "ask" -> ask(arg, args.getOrNull(1).textOrNull())
            "appAction" -> args.getOrNull(1).textOrNull()?.let { appAction(arg, it) }
            "appShortcut" -> if (arg.isNotBlank()) runtime.runBoundAppAction(arg)
            "workApps" -> workApps(arg)
        }
        scope.launch {
            delay(500)
            done()
        }
    }

    override fun run(
        command: String,
        done: (ShellResult?) -> Unit,
    ) {
        // Never retried: a shell dying mid-command must not run a side effect twice.
        scope.launch { done(runCatching { actionShell.run(command, 30, retry = false, interruptible = false) }.getOrNull()) }
    }

    override suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
    ): ShellResult = httpScoped(url, headers, timeoutSeconds, body, method, pin) { true }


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
        if (!shareable || !SourceSharingPolicy.isEligibleHttpSource(url, headers, "GET", null, pin, secretHosts)) {
            sharingStats.recordRequestStarted()
            val r = httpScoped(url, headers, timeoutSeconds, null, "GET", pin, allowUrl)
            sharingStats.recordRequestBytes(r.out.toByteArray(Charsets.UTF_8).size)
            sharingStats.recordDelivery()
            return r
        }
        val normalizedPin = pin?.let { Pins.normalize(it) ?: return ShellResult("", "pin: isn't a SHA-256 (64 hex digits): $it", -1) }
        val profileId = runCatching { Process.myUserHandle().hashCode().toLong() }.getOrDefault(0L)
        val key =
            SharedHttpKey.of(
                url = url,
                headers = headers,
                pin = normalizedPin,
                timeoutSeconds = timeoutSeconds,
                providerScope = "http",
                profileId = profileId,
                permissionScope = permissionScope,
                networkGeneration = networkGeneration.get(),
            )
        return try {
            sharedHttp.run(
                key,
                allowUrl,
                checkEligibility = {
                    when (val d = runtime.trafficPolicy.evaluate(TrafficCategory.WIDGETS, sourceKey = permissionScope)) {
                        is TrafficDecision.Allowed -> null
                        is TrafficDecision.Deferred -> ShellResult("", "deferred (${runtime.trafficPolicy.deferReasonText(d.reason)})", -1)
                    }
                },
                onSharedDelivery = { bytes ->
                    runtime.trafficPolicy.recordSharedAvoided(TrafficCategory.WIDGETS, bytes.toLong())
                },
            ) { recordHop ->
                http.request(url, headers, timeoutSeconds, null, "GET", pin, allowUrl, checkRedirectShareable = true, recordHop = recordHop, skipPolicyCheck = true)
            }
        } catch (_: NonShareableRedirectException) {
            sharingStats.recordRequestStarted()
            val r = httpScoped(url, headers, timeoutSeconds, null, "GET", pin, allowUrl)
            sharingStats.recordRequestBytes(r.out.toByteArray(Charsets.UTF_8).size)
            sharingStats.recordDelivery()
            r
        }
    }

    override suspend fun httpScoped(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
        allowUrl: (String) -> Boolean,
    ): ShellResult = http.request(url, headers, timeoutSeconds, body, method, pin, allowUrl)


    override suspend fun webSocket(
        url: String,
        headers: Map<String, String>,
        pin: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ) = sockets.run(url, headers, pin, opened, onText, onBinary)


    private val remoteFiles by lazy {
        RemoteFiles(
            dir = File(context.cacheDir, "owl-files"),
            wallMillis = System::currentTimeMillis,
            monotonicMillis = SystemClock::elapsedRealtime,
            fetch = ::fetchFile,
        )
    }

    override suspend fun remoteFile(
        url: String,
        scopeKey: String,
    ): File? = remoteFileScoped(url, scopeKey) { true }

    override suspend fun remoteFileScoped(url: String, scopeKey: String, allowed: () -> Boolean): File? =
        if (url.startsWith("https://")) remoteFiles.get(url, scopeKey, allowed) else null

    override fun invalidateRemoteFiles(scopeKey: String) {
        remoteFiles.invalidate(scopeKey)
    }

    private suspend fun fetchFile(url: String): ByteArray? =
        try {
            if (runtime.trafficPolicy.evaluate(TrafficCategory.WIDGETS) is TrafficDecision.Deferred) return null
            val connection = openHttp(url, readTimeout = 20_000)
            blockingIo(abort = connection::disconnect) { download(connection) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    private fun download(connection: HttpURLConnection): ByteArray? {
        try {
            connection.setRequestProperty("User-Agent", "omalauncher-widgets")
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { it.readUpTo(MAX_FILE_BYTES + 1) }
            if (bytes.isNotEmpty()) {
                runtime.trafficPolicy.recordBytes(TrafficCategory.WIDGETS, bytes.size.toLong())
            }
            return bytes.takeIf { it.size <= MAX_FILE_BYTES }
        } finally {
            connection.disconnect()
        }
    }

    override fun sound(
        owner: Any,
        file: File?,
        bytes: ByteArray?,
        failed: (String) -> Unit,
    ) = sounds.play(owner, file, bytes, failed)

    override fun seal(plain: ByteArray) = SecretBox.seal(plain)

    override fun unseal(sealed: ByteArray) = SecretBox.unseal(sealed)

    private fun openAndroidApp(arg: String) {
        val apps = runtime.androidApps
        val app = apps.apps.firstOrNull { it.key == arg } ?: apps.apps.firstOrNull { it.component.packageName == arg && it.profile == null }
        if (app != null) {
            runtime.usage.record("a:" + app.key)
            apps.open(app)
            return
        }
        context.packageManager.getLaunchIntentForPackage(arg)?.let { intent ->
            val transition = apps.openAnimation.transitionFor(LauncherStyle.style, null, dev.omalauncher.system.animatorsOff(context.contentResolver))
            context.startActivity(intent.addFlags(launchFlags(transition.enabled)), apps.openAnimation.options(transition))
        }
    }

    private fun openWebSearchAction(
        query: String,
        browserPkg: String?,
    ) {
        val q = query.trim()
        if (q.isEmpty()) return
        val template = LauncherStyle.searchWebEngine
        if (SearchUrls.openWebSearch(context, template, q, browserPkg)) return
        val intent = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        browserPkg?.trim()?.takeIf { it.isNotEmpty() }?.let { intent.setPackage(it) }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, context.getString(R.string.widgets_no_app_opens, q), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openApp(key: String) {
        offered[key]?.let { (menu, s) -> return menu.open(s) }
        val hit = hitOf(key) ?: return
        appHandlers?.launch?.invoke(hit) ?: hit.open(runtime)
    }

    private fun appAction(
        word: String,
        key: String,
    ) {
        val handlers = appHandlers ?: return
        offered[key]?.let { (menu, s) ->
            if (word == "pin") menu.pin(s)
            return
        }
        hitOf(key)?.act(word, handlers)
    }

    private fun linuxWord(state: LinuxState) =
        when (state) {
            LinuxState.Installed -> "installed"
            is LinuxState.Installing -> "installing"
            else -> "missing"
        }

    private fun hitOf(key: String): AppHit? {
        if (key == STORE_APP) return AppHit.Store(runtime.looks.storeLabel)
        val apps = allApps(runtime)
        return apps.firstOrNull { it.key == key } ?: apps.firstOrNull { it.key == "a:$key" }
    }

    private fun workApps(word: String) {
        val apps = runtime.androidApps
        if (apps.workProfiles.isEmpty()) return
        apps.pauseWork(
            when (word) {
                "pause" -> true
                "resume" -> false
                else -> apps.workProfiles.none { apps.paused(it) }
            },
        )
    }

    private fun ask(
        prompt: String,
        bin: String?,
    ) {
        val p = prompt.trim()
        if (p.isEmpty()) return
        val agents = runtime.agents
        val agent = bin?.let { b -> agents.installed.firstOrNull { it.bin == b } } ?: agents.default
        if (agent == null) return launcherAction?.invoke("agents") ?: runtime.openSettings(SettingsPage.Agents)
        runtime.runAgentInTerminal(agent, AgentPrompt(p), agent.name, dev.omalauncher.jobs.RunSource.PROMPT, projectId = null)
    }

    override fun clipboardText(): String = context.clipboardText(MAX_TEXT)

    override fun pickImages(
        many: Boolean,
        into: PickedImages,
        done: (List<String>) -> Unit,
    ) {
        val picked = PickActivity.picked()
        val intent =
            Intent(context, PickActivity::class.java)
                .putExtra(PickActivity.EXTRA_PHOTOS, if (many) PickActivity.PHOTOS else PickActivity.PHOTO)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isFailure) return done(emptyList())
        scope.launch {
            val uris = picked.await()
            done(withContext(Dispatchers.IO) { uris.mapNotNull { into.import(context.contentResolver, it) } })
        }
    }

    private fun copy(text: String) {
        context.copyText("widget", text)
        // Android 13+ confirms copies itself.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.widgets_copied, Toast.LENGTH_SHORT).show()
    }

    private fun share(text: String) {
        context.shareText(text)
    }

    private fun notify(
        title: String,
        text: String?,
    ) {
        if (!context.postNotification(NOTIFY_CHANNEL, context.getString(R.string.widgets_notify_channel), title, text)) {
            Log.w("widgets", "notify: notifications are off for the launcher")
        }
    }
}
