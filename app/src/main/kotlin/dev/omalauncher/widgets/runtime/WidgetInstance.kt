package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.WidgetStopped
import android.os.Looper
import android.os.Handler
import android.graphics.Bitmap
import android.util.Log
import androidx.annotation.CheckResult
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.system.AdmissionRefused
import dev.omalauncher.system.Lease
import dev.omalauncher.system.Owner
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.system.ResourceLedger
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.WorkPriorityContext
import dev.omalauncher.widgets.lang.MAX_FPS
import dev.omalauncher.widgets.lang.PersistedValues
import dev.omalauncher.widgets.lang.SourceSite
import dev.omalauncher.widgets.lang.TriggerKind
import dev.omalauncher.widgets.lang.WNode
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.graphics.PixelArt
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.TileLook
import dev.omalauncher.theme.UiLook
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.widgets.HTTP_TOO_BIG
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.WidgetStorage
import dev.omalauncher.widgets.deniedAndroidValue
import dev.omalauncher.widgets.permissionForAndroidSource
import dev.omalauncher.widgets.lang.Budget
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.FORM
import dev.omalauncher.widgets.lang.KNOB
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.KeyNames
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.MAX_TEXT
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Col
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.ASKS
import dev.omalauncher.widgets.lang.SPEECH_ANYWHERE
import dev.omalauncher.widgets.lang.Sprite
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.lang.urlEncode
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.Trigger
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.lang.num
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.io.File
import dev.omalauncher.widgets.lang.textOrNull
import dev.omalauncher.widgets.lang.textFields

private val PRELOAD_ONCE = setOf("cmd", "http")

interface Services {
    suspend fun cmd(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult

    /** [ShellResult.code] is the HTTP status, or -1 if the request failed. */
    suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray? = null,
        method: String = "POST",
        pin: String? = null,
    ): ShellResult

    suspend fun httpScoped(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray? = null,
        method: String = "POST",
        pin: String? = null,
        allowUrl: (String) -> Boolean = { true },
    ): ShellResult = http(url, headers, timeoutSeconds, body, method, pin)

    /**
     * [onText] and [onBinary] run on the connection's own thread. Returns when the connection ends, throws an
     * IOException when it breaks.
     */
    suspend fun webSocket(
        url: String,
        headers: Map<String, String>,
        pin: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ): Unit = throw java.io.IOException("WebSockets aren't available here")

    suspend fun remoteFile(
        url: String,
        scopeKey: String = "shared",
    ): File? = null

    fun invalidateRemoteFiles(scopeKey: String) {}

    fun seal(plain: ByteArray): ByteArray? = null

    fun unseal(sealed: ByteArray): ByteArray? = null

    fun sound(
        owner: Any,
        file: File?,
        bytes: ByteArray?,
        failed: (String) -> Unit = {},
    ) {}

    fun run(
        command: String,
        done: (ShellResult?) -> Unit,
    )

    suspend fun stream(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    )

    suspend fun android(name: String): Value

    fun android(
        name: String,
        arg: Value?,
    ): Value = Null

    fun androidUpdates(name: String): Flow<Value>? = null

    fun androidUpdates(
        name: String,
        arg: Value?,
    ): Flow<Value>? = androidUpdates(name)

    fun notificationsRead(args: List<Value>): Value = Null

    fun notificationsReadFor(
        widgetId: String?,
        args: List<Value>,
    ): Value = notificationsRead(args)

    fun notificationsUpdatesFor(
        widgetId: String?,
        arg: Value?,
    ): Flow<Value>? = androidUpdates("notifications", arg)

    fun notificationControl(args: List<Value>): Value = Null

    fun notifyPublish(
        widgetId: String,
        args: List<Value>,
    ): Value = Null

    fun notifyCancel(
        widgetId: String,
        logicalId: String,
    ): Value = Null

    fun speechUpdates(owner: Any): Flow<Value>? = null

    fun searchUpdates(
        query: () -> String,
        allowContacts: () -> Boolean = { false },
        allowFiles: () -> Boolean = { false },
    ): Flow<Value>? = null

    fun speech(
        owner: Any,
        word: String,
    ) {}

    fun heard(owner: Any): String? = null

    fun androidImage(src: String): Bitmap? = null

    fun appIcon(pkg: String): ImageBitmap? = null

    fun launcherIcon(key: String): ImageBitmap? = null

    fun launcherMask(key: String): ImageBitmap? = null

    fun pixelIcon(name: String): PixelArt? = null

    fun shortcuts(
        key: String,
        done: (Value) -> Unit,
    ) = done(Lst(emptyList()))

    fun clipboardText(): String = ""

    fun pickImages(
        many: Boolean,
        into: PickedImages,
        done: (List<String>) -> Unit,
    ) = done(emptyList())

    fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    )

    fun guestFile(path: String): java.io.File?

    fun fileUpdates(path: String): Flow<String>

    fun terminal(
        command: String?,
        fontSize: Double?,
        owner: Owner,
    ): EmbeddedTerminal?

    fun browser(
        url: String?,
        js: Boolean,
        zoom: Double,
    ): EmbeddedBrowser?

    fun browserScoped(
        url: String?,
        js: Boolean,
        zoom: Double,
        allowUrl: (String) -> Boolean = { true },
    ): EmbeddedBrowser? = browser(url, js, zoom)

    fun emitEvent(
        widgetId: String,
        port: String,
        value: Value,
        hop: Int,
        permissions: Set<String>,
    ) {}

    suspend fun storageRead(
        key: String,
        scope: String,
    ): WidgetStorage.Result = WidgetStorage.Result(false, WidgetStorage.STATUS_MISSING)

    suspend fun storageList(
        prefix: String,
        scope: String,
    ): WidgetStorage.Result = WidgetStorage.Result(false, WidgetStorage.STATUS_MISSING)

    fun storageQuota(): Value = Null

    suspend fun storageAction(args: List<Value>): Value = Null

    fun storageUpdates(): Flow<Unit>? = null
}

class WidgetInstance internal constructor(
    override val program: Program,
    private val services: Services,
    private val onError: (String) -> Unit,
    private val savedFile: File? = null,
    private val secretFile: File? = null,
    private val onScreen: (Boolean) -> Unit = {},
    /** Snapshot state. */
    private val linux: () -> Boolean = { true },
    private val look: () -> TileLook = { TileLook.NONE },
    /** Snapshot state. */
    private val foreground: () -> Boolean = { false },
    private val onRetract: (String) -> Unit = {},
    private val ceilings: () -> Ceilings = { Ceilings.NONE },
    private val priority: () -> WorkPriority = { WorkPriority.NEARBY },
    private val decoded: DecodedImages<WidgetImage.Raster> = DecodedImages(),
    private val imageDecoder: ImageDecodeCoordinator? = null,
    private val resources: ResourceLedger = ResourceLedger(),
    internal val owner: Owner = resources.owner("widget"),
    val lease: String? = null,
    private val onTemporaryDone: () -> Unit = {},
    private val persistenceFence: PersistenceFence = PersistenceFence(),
    private val persistenceGen: Long = persistenceFence.current(),
    private val eventAccepting: () -> Boolean = { true },
    private val onStop: () -> Unit = {},
    pickedDir: File? = null,
    kept: Kept? = null,
    private val writer: CoroutineDispatcher = Dispatchers.IO,
    private val preloadOnly: () -> Boolean = { false },
) : Host,
    EventEndpoint {
    override val widgetId: String get() = owner.id
    override val isPaused: Boolean get() = stopped || frozen || !eventAccepting()
    private val stoppedNow = mutableStateOf(false)

    val stopped: Boolean get() = disposed || stoppedNow.value

    private val turnLimit = MainTurnLimit.of(onStop = ::stopForNow, onRefused = { stoppedNow.value })

    override val budget = Budget(turn = turnLimit)
    val usage = WidgetUsage()
    val root = Env.root(this)
    private val frameTime = mutableDoubleStateOf(0.0)
    @Volatile var timeRead = true
    private val timeWake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var clockStart = NOT_STARTED
    @Volatile private var parked = false
    @Volatile private var lentTime = 0.0
    private var handling = 0
    private var inFrame = false
    private val cells = arrayOfNulls<State<Value>>(program.globals.size)
    private val picked = pickedDir?.let(::PickedImages)
    private val images = WidgetImages(program, services, ::report, ::retract, decoded, priority, imageDecoder, owner.id) { src -> picked?.file(src) }
    private val fonts = WidgetFonts(program, services, ::report, ::retract)

    private var scope: CoroutineScope? = null

    var permissionGeneration by mutableIntStateOf(0)
        private set

    var focusGeneration by mutableLongStateOf(owner.generation)
        private set

    private val nodeIndex by lazy { indexProgramNodes(program) }

    fun nodeKey(node: WNode): String? = nodeIndex.keys[node]

    fun terminalKey(node: WNode): Any = nodeKey(node) ?: node

    fun browserKey(node: WNode): Any = nodeKey(node) ?: node

    private val inputFields = HashMap<String, MutableState<TextFieldValue>>()
    private val scrollStates = HashMap<String, ScrollState>()
    private val lazyListStates = HashMap<String, LazyListState>()
    private val lazyGridStates = HashMap<String, LazyGridState>()

    fun inputState(
        key: String,
        initial: String,
    ): MutableState<TextFieldValue> = inputFields.getOrPut(key) { mutableStateOf(TextFieldValue(initial)) }

    fun scrollState(
        key: String,
        initial: Int = 0,
    ): ScrollState = scrollStates.getOrPut(key) { ScrollState(initial) }

    fun lazyListState(key: String): LazyListState = lazyListStates.getOrPut(key) { LazyListState() }

    fun lazyGridState(key: String): LazyGridState = lazyGridStates.getOrPut(key) { LazyGridState() }

    fun releaseForRows(
        forKeyPrefix: String,
        removedRowKeys: Set<String>,
    ) {
        if (removedRowKeys.isEmpty()) return
        fun matches(k: String): Boolean {
            if (!k.startsWith(forKeyPrefix)) return false
            val start = k.indexOf('[', forKeyPrefix.length)
            if (start < 0) return false
            val end = k.indexOf(']', start + 1)
            if (end < 0) return false
            val rowKey = k.substring(start + 1, end)
            if (rowKey in removedRowKeys) return true
            for (rk in removedRowKeys) {
                if (rowKey.startsWith("$rk/")) return true
            }
            return false
        }
        inputFields.keys.removeAll(::matches)
        scrollStates.keys.removeAll(::matches)
        lazyListStates.keys.removeAll(::matches)
        lazyGridStates.keys.removeAll(::matches)
    }

    private val sprites = java.util.IdentityHashMap<Value, Sprite>()

    @MainThread
    fun sprite(rows: Value): Sprite {
        sprites[rows]?.let { return it }
        if (sprites.size >= MAX_SPRITES) sprites.clear()
        return Sprite.parse(rows).also { sprites[rows] = it }
    }

    val updates = mutableIntStateOf(0)
    private val jobs = ArrayList<Job>()
    private val reported = HashSet<String>()

    private val tileSize = mutableStateOf(listOf<Double?>(null, null, null, null), structuralEqualityPolicy())

    private val persisted = PersistedValues.slots(program)

    private var lastSaved: List<Value>? = null

    private val secrets = secretSlots(program)

    private var lastSealed: List<Value>? = null

    init {
        program.globals.forEachIndexed { i, g ->
            cells[i] =
                when (g) {
                    is Global.Let -> derivedStateOf(structuralEqualityPolicy()) { eval(g.value, root, g.name) }
                    is Global.Sampled -> mutableStateOf(if (g.prev) Null else Lst(emptyList()), structuralEqualityPolicy())
                    is Global.Asset -> mutableStateOf(g.value)
                    else -> mutableStateOf(Null, structuralEqualityPolicy())
                }
        }
        program.globals.forEachIndexed { i, g -> if (g is Global.State) write(i, eval(g.init, root, g.name)) }
        restore(kept?.saved ?: readSaved(program, savedFile))
        unseal(kept?.sealed ?: readSealed(program, services, secretFile))
    }

    private fun unseal(sealed: KeptFile) {
        when (sealed) {
            KeptFile.Missing -> {}
            KeptFile.Unreadable -> {
                // As if just written: one that can't be read (another install's key, or a keystore not ready yet) stays for the
                // next start, rather than being deleted as all unset, until a secret is set again.
                lastSealed = secrets.map { read(it) }
                report("couldn't read the secrets it kept, so it asks for them again")
            }
            is KeptFile.Read -> {
                for ((i, v) in sealed.values) write(i, v)
                lastSealed = secrets.map { read(it) }
            }
        }
    }

    @Volatile private var persistenceFenced = false

    @Volatile private var disposed = false

    private fun seal(values: List<Value>) {
        if (persistenceFenced) return
        persistenceFence.writeIfCurrent(persistenceGen) { writeSealed(values) }
    }

    @Synchronized
    private fun writeSealed(values: List<Value>) {
        val file = secretFile ?: return
        if (values == lastSealed) return
        runCatching {
            if (values.all { it == Null || it == Str("") }) {
                file.delete()
            } else {
                val json =
                    Json.write(
                        Obj(
                            secrets.indices.associate {
                                val name = program.globals[secrets[it]].name
                                name to Obj(mapOf("value" to values[it], "hosts" to hosts(program, name)))
                            },
                        ),
                    ) ?: return
                AtomicFiles.write(file, services.seal(json.toByteArray()) ?: error("no key to encrypt them with"))
            }
            lastSealed = values
        }.onFailure { report("couldn't keep the secrets: ${it.message}") }
    }

    @MainThread
    fun reloadPersisted() = restore(readSaved(program, savedFile))

    private fun restore(saved: KeptFile) {
        when (saved) {
            // Nothing saved yet: the starting values aren't written until one changes. Written at once, with the time,
            // they'd be the newest save of a widget a linked computer had just sent with its values, and win over them.
            KeptFile.Missing -> if (persisted.isNotEmpty()) lastSaved = persisted.map { read(it) }
            KeptFile.Unreadable -> {}
            is KeptFile.Read -> {
                for ((i, v) in saved.values) write(i, v)
                lastSaved = persisted.map { read(it) }
            }
        }
    }

    private fun save(values: List<Value>) {
        if (persistenceFenced) return
        persistenceFence.writeIfCurrent(persistenceGen) { writeSaved(values) }
    }

    @Synchronized
    private fun writeSaved(values: List<Value>) {
        val file = savedFile ?: return
        if (values == lastSaved) return
        // A list of lists thousands deep overflows the stack when compared or written as JSON.
        runCatching {
            val text = PersistedValues.encode(program, values, System.currentTimeMillis() / 1000)
            AtomicFiles.write(file, text.toByteArray())
            lastSaved = values
        }.onFailure { report("couldn't save persisted values: ${it.message}") }
    }

    override fun read(slot: Int): Value = cells[slot]!!.value

    fun androidValue(name: String): Value? = program.globals.indexOfFirst { it is Global.Source && it.kind == "android.$name" }.takeIf { it >= 0 }?.let(::read)

    override fun write(
        slot: Int,
        value: Value,
    ) {
        if (stopped) return
        @Suppress("UNCHECKED_CAST")
        (cells[slot] as MutableState<Value>).value = value
    }

    override fun theme(name: String): Int? =
        when (name) {
            "accent" -> Palette.themeAccent
            "foreground" -> Palette.foreground
            "background" -> Palette.background
            "muted" -> Palette.themeMuted
            "surface" -> Palette.surface
            "border" -> Palette.border
            "white" -> androidx.compose.ui.graphics.Color.White
            "black" -> androidx.compose.ui.graphics.Color.Black
            else -> Palette.named(name)
        }?.toArgb()

    var timeReads = 0L
        private set

    override fun time(): Double {
        timeReads++
        if (!timeRead) {
            timeRead = true
            timeWake.trySend(Unit)
        }
        val t = frameTime.doubleValue
        val start = clockStart
        if (start == NOT_STARTED || !(parked || (handling > 0 && !inFrame))) return t
        lentTime = maxOf(lentTime, (System.nanoTime() - start) / 1e9)
        return maxOf(t, lentTime)
    }

    override fun handle(statements: () -> Unit) {
        handling++
        try {
            statements()
        } finally {
            handling--
        }
    }

    private var atomicDepth = 0
    private val pendingEmits = ArrayList<Triple<String, Value, Pair<Int, Set<String>>>>()
    private var currentEventHop = 0
    private var currentEventPermissions: Set<String> = emptySet()

    override fun emit(
        port: String,
        value: Value,
    ) {
        if (stopped || frozen) return
        if (atomicDepth > 0) {
            pendingEmits += Triple(port, value, currentEventHop to currentEventPermissions)
        } else {
            services.emitEvent(owner.id, port, value, currentEventHop, currentEventPermissions)
        }
    }

    override fun deliverEvent(
        port: String,
        value: Value,
        hop: Int,
        permissions: Set<String>,
    ): Boolean {
        if (stopped || frozen) return false
        val slot = program.inputs.firstOrNull { it.name == port }?.slot ?: return false
        write(slot, value)
        val prevHop = currentEventHop
        val prevPerms = currentEventPermissions
        currentEventHop = hop
        currentEventPermissions = permissions
        try {
            for ((i, t) in program.triggers.withIndex()) {
                if (t.each == slot) fire(i, t, listOf(value))
            }
        } finally {
            currentEventHop = prevHop
            currentEventPermissions = prevPerms
        }
        return true
    }

    fun deliverNotifyEvent(event: Value): Boolean {
        if (stopped || frozen) return false
        var delivered = false
        for ((i, t) in program.triggers.withIndex()) {
            if (t.notify) {
                fire(i, t, listOf(event))
                delivered = true
            }
        }
        return delivered
    }

    override fun atomic(statements: () -> Unit) {
        atomicDepth++
        val snapshot = Snapshot.takeMutableSnapshot()
        var committed = false
        try {
            snapshot.enter(statements)
            snapshot.apply().check()
            committed = true
        } catch (t: Throwable) {
            if (atomicDepth == 1) pendingEmits.clear()
            throw t
        } finally {
            snapshot.dispose()
            atomicDepth--
        }
        if (committed && atomicDepth == 0 && pendingEmits.isNotEmpty()) {
            val toFlush = pendingEmits.toList()
            pendingEmits.clear()
            for ((port, value, meta) in toFlush) {
                services.emitEvent(owner.id, port, value, meta.first, meta.second)
            }
        }
    }

    fun startClock(systemNanos: Long) {
        clockStart = systemNanos
        lentTime = 0.0
    }

    fun holdClock() {
        clockStart = NOT_STARTED
    }

    suspend fun awaitTimeRead() {
        while (timeWake.tryReceive().isSuccess) Unit
        if (timeRead) return
        parked = true
        try {
            timeWake.receive()
        } catch (e: kotlinx.coroutines.CancellationException) {
            parked = false
            throw e
        }
    }

    fun setTile(
        cols: Int?,
        rows: Int?,
        widthDp: Double?,
        heightDp: Double?,
    ) {
        val old = tileSize.value
        tileSize.value = listOf(cols?.toDouble() ?: old[0], rows?.toDouble() ?: old[1], widthDp ?: old[2], heightDp ?: old[3])
    }

    private val screenSize = mutableStateOf(listOf<Double?>(null, null), structuralEqualityPolicy())

    fun setScreen(
        widthDp: Double,
        heightDp: Double,
    ) {
        screenSize.value = listOf(widthDp, heightDp)
    }

    private val screenInset = mutableDoubleStateOf(0.0)

    fun setScreenInset(dp: Double) {
        screenInset.doubleValue = dp
    }

    private val screenTop = mutableDoubleStateOf(0.0)

    fun setScreenTop(dp: Double) {
        screenTop.doubleValue = dp
    }

    private val screenLeft = mutableDoubleStateOf(0.0)
    private val screenRight = mutableDoubleStateOf(0.0)

    fun setScreenSides(
        left: Double,
        right: Double,
    ) {
        screenLeft.doubleValue = left
        screenRight.doubleValue = right
    }

    private val screenRadius = mutableDoubleStateOf(0.0)

    val screenRadiusDp: Double get() = screenRadius.doubleValue

    fun setScreenRadius(dp: Double) {
        screenRadius.doubleValue = dp
    }

    var query by mutableStateOf<() -> String>({ "" })

    override fun tile(name: String): Value {
        if (name == "query") return Str(query())
        lookValue(name, UiLook.current)?.let { return it }
        val look = look()
        val glass = look.glass ?: true
        val v =
            when (name) {
                "linux" -> return bool(linux())
                FORM -> return Str("tile")
                KNOB -> return bool(false)
                "corners" -> return Num(LauncherStyle.cornerScale(look).toDouble())
                "borderWidth" -> return Num(if (program.kind == OwlKind.Keybar) LauncherStyle.style[Style.KEYBAR_BORDER_WIDTH] else if (glass) LauncherStyle.tileLineWidth(look) else 0.0)
                "gapsIn", "gapsOut" -> return Num(LauncherStyle.style[frameSetting(name)])
                "pixelIcons" -> return bool(LauncherStyle.pixelIcons)
                "tileOpacity" -> return Num(if (glass) LauncherStyle.tileOpacity(look) else 0.0)
                "tileFrost" -> return Num(if (glass && LauncherStyle.tileFrost(look)) Style.TILE_FROST_DP else 0.0)
                "tileBackground" -> return Col(null, LauncherStyle.tileColor(look).toArgb())
                "tileBorder" -> return Col(null, LauncherStyle.tileLine(look).toArgb())
                "screenWidth" -> screenSize.value[0]
                "screenHeight" -> screenSize.value[1]
                "screenInset" -> screenInset.doubleValue
                "screenTop" -> screenTop.doubleValue
                "screenLeft" -> screenLeft.doubleValue
                "screenRight" -> screenRight.doubleValue
                "screenRadius" -> screenRadius.doubleValue
                "cols" -> tileSize.value[0]
                "rows" -> tileSize.value[1]
                "tileWidth" -> tileSize.value[2]
                "tileHeight" -> tileSize.value[3]
                else -> null
            }
        return v?.let { Num(Math.round(it).toDouble()) } ?: Null
    }

    private fun frameSetting(name: String): Setting.Number =
        when (name) {
            "gapsIn" -> Style.GAPS_IN
            else -> if (program.kind == OwlKind.Keybar) Style.KEYBAR_GAPS_OUT else Style.GAPS_OUT
        }

    var time: Double
        get() = frameTime.doubleValue
        set(v) {
            frameTime.doubleValue = maxOf(v, lentTime)
            parked = false
            ticked = true
            tickNanos = 0
        }

    override fun runInto(
        command: String,
        slot: Int,
    ) {
        usage.guestRan()
        services.run(command) { r ->
            if (r == null) return@run report("run: the command couldn't start")
            if (r.code != 0 && r.err.isNotBlank()) report("run: ${commandFailure(r)}")
            write(slot, Str(r.out))
            refresh()
        }
    }

    override fun shortcutsInto(
        key: String,
        slot: Int,
    ) = services.shortcuts(key) { list -> write(slot, list) }

    override fun notificationsInto(
        args: List<Value>,
        slot: Int,
    ) = write(slot, services.notificationsRead(args))

    override fun notificationInto(
        args: List<Value>,
        slot: Int,
    ) {
        val result = services.notificationControl(args)
        if (result != Null) write(slot, result)
    }

    override fun notifyInto(
        args: List<Value>,
        slot: Int?,
    ) {
        val result = services.notifyPublish(owner.id, args)
        if (slot != null && result != Null) write(slot, result)
    }

    override fun notifyCancelInto(
        id: String,
        slot: Int?,
    ) {
        val result = services.notifyCancel(owner.id, id)
        if (slot != null && result != Null) write(slot, result)
    }

    override fun pasteInto(slot: Int) {
        if (inTrigger) return report("paste() works in a handler of a touch like onTap, not in a trigger")
        write(slot, Str(services.clipboardText()))
    }

    override fun pickImagesInto(
        slot: Int,
        many: Boolean,
    ) {
        if (inTrigger) return report("pickImage() works in onTap, not in a trigger")
        val into = picked ?: return
        services.pickImages(many, into) { srcs ->
            if (srcs.isEmpty()) return@pickImages
            write(slot, if (many) Lst(srcs.map(::Str)) else Str(srcs.first()))
        }
    }

    private val posts = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    override fun post(
        url: String,
        body: Value,
        headers: Map<String, String>,
        slot: Int?,
        method: String,
        pin: String?,
    ) {
        val json = if (body is Obj || body is Lst) Json.write(body, MAX_TEXT) else null
        val bytes = (json ?: if (body == Null) "" else body.toString()).toByteArray()
        val sent = if (json != null && headers.keys.none { it.equals("Content-Type", true) }) headers + ("Content-Type" to "application/json") else headers
        val scope = scope ?: return
        val n = slot?.let { posts.merge(it, 1, Int::plus) }
        scope.launch {
            val r = services.http(url, sent, POST_TIMEOUT_S, bytes, method, pin)
            val ok = r.code in 200..299
            if (!ok && slot == null) report("post: ${httpFailure(r)}")
            val out = if (slot == null || r.out.isEmpty()) Null else withContext(Dispatchers.Default) { Json.parseOrText(r.out) }
            if (slot != null && posts[slot] == n) {
                write(slot, Obj(mapOf("code" to Num(r.code.toDouble()), "ok" to if (ok) TRUE else FALSE, "out" to out, "err" to Str(r.err))))
            }
            if (ok) refresh()
        }
    }

    override fun storageInto(
        args: List<Value>,
        slot: Int?,
    ) {
        val scope = scope ?: return
        scope.launch {
            val result = services.storageAction(args)
            if (slot != null && !stopped) {
                write(slot, result)
            }
        }
    }

    override fun act(
        name: String,
        args: List<Value>,
    ) {
        if (name == "refresh") {
            refresh()
            return
        }
        if (name == "screen" || name == "close") {
            onScreen(name == "screen")
            return
        }
        if (name == "sound") {
            args.firstOrNull().textOrNull()?.let { sound(it) }
            return
        }
        if (name == "web") {
            if (browsers.isEmpty()) return report("web(...) needs a Browser tile in this widget")
            when (args.firstOrNull()?.toString()) {
                "back" -> browsers.values.forEach { it.back() }
                "forward" -> browsers.values.forEach { it.forward() }
                "reload" -> browsers.values.forEach { it.reload() }
                "stop" -> browsers.values.forEach { it.stop() }
            }
            return
        }
        // An agent or an app opening on its own, from a timer or a fetched value, over whatever the user is doing: like
        // sound(...), a trigger does it only while the app or screen is open.
        val key = args.firstOrNull().textOrNull()
        if ((name == "ask" || name == "open" || (name == "calendar" && key == "open") || (name == "calls" && (key == "open" || key == "contact")) || (name == "sms" && key == "open")) && inTrigger && !foreground()) return report("$name(...) in a trigger works only while the app or screen is open")
        if (name == "sms" && key == "send" && inTrigger) return report("sms(\"send\", …) works in onTap, not in a trigger")
        if (name == "calls" && key == "call" && inTrigger) return report("calls(\"call\", …) works in onTap, not in a trigger")
        if (name == "calls" && (key == "delete" || key == "undo") && inTrigger) return report("calls(\"$key\"${if (key == "delete") ", …" else ""}) works in a handler of a touch, not in a trigger")
        if ((name == "pressKey" || name == "typeText" || name == "latch") && inTrigger && !byDictation) {
            return report("$name(...) works in handlers like onPress, or in on said.final for what android.speech heard, not in another trigger")
        }
        if (name == "pickImages" && inTrigger) return report("pickImages() works in onTap, not in a trigger")
        if (name == "appShortcut" && inTrigger) return report("appShortcut(...) works in onTap, not in a trigger")
        if (name in ASKS && key == "request" && inTrigger) return report("$name(\"request\") works in onTap, not in a trigger")
        if (name == "speech" && inTrigger && key !in SPEECH_ANYWHERE) return report("speech(\"$key\") works in onTap, not in a trigger")
        if (name == "speech") return key?.let { services.speech(owner.id, it) } ?: Unit
        if (name == "pressKey" && key != null && KeyNames.combo(key) == null) return report("pressKey(\"$key\") names no key; ${KeyNames.help}")
        if (name == "latch" && key != null && key !in KeyNames.latches) return report("latch(\"$key\"): latch takes ${KeyNames.latches.joinToString()}")
        val how = args.getOrNull(1).textOrNull()
        if (name == "latch" && how != null && how !in KeyNames.hows) return report("latch's second value is ${KeyNames.hows.joinToString()}, not \"$how\"")
        if (name == "launcher" && key == "done") return onTemporaryDone()
        services.act(name, args) { refresh() }
    }

    private var drawAverage = 0.0

    /** ART hasn't compiled the drawing code yet for the first draws. */
    private var draws = 0

    var slow = false
        private set

    private var reportedSlow = false

    /**
     * Lets and conditions reading `time` can cost a frame as much as drawing: the koi pond's bodies took as long again
     * as its Canvas on a Galaxy Tab A8.
     */
    private var tickNanos = 0L
    private var ticked = false
    private var timedEvals = 0

    @PublishedApi
    internal var inDraw = false

    inline fun <T> drawing(f: () -> T): T {
        inDraw = true
        try {
            return f()
        } finally {
            inDraw = false
        }
    }

    fun recordDraw(
        nanos: Long,
        site: SourceSite? = null,
    ) {
        if (OwlProfiler.enabled) {
            OwlProfiler.recordDuration(program.name, program.sourceDigest, SampleKind.DRAW, site, null, nanos)
        }
        val frame = nanos + tickNanos
        tickNanos = 0
        ticked = false
        if (draws < WARMUP_DRAWS) {
            draws++
            return
        }
        drawAverage = drawAverage * 0.9 + frame * 0.1
        if (!slow && drawAverage > SLOW_DRAW_NANOS && !keepsFullRate()) {
            slow = true
            if (!reportedSlow) report("drawing takes %.1f ms per frame; animating at half rate".format(drawAverage / 1e6))
            reportedSlow = true
        } else if (slow && (drawAverage < SLOW_DRAW_NANOS / 2 || keepsFullRate())) {
            slow = false
        }
    }

    private fun keepsFullRate() = program.kind == OwlKind.App && program.fps != null && declaredFrameRate() >= MAX_FPS

    var evaluations = 0L
        private set

    fun eval(
        ev: Ev,
        env: Env,
        where: String,
    ): Value {
        ev.const?.let { return it }
        if (EvalCounts.enabled) evaluations++
        if (!OwlProfiler.enabled) {
            if (!ticked || inDraw || timedEvals > 0) return guarded(where) { budget.eval(ev, env) } ?: Null
            val started = System.nanoTime()
            timedEvals++
            try {
                return guarded(where) { budget.eval(ev, env) } ?: Null
            } finally {
                timedEvals--
                tickNanos += System.nanoTime() - started
            }
        }
        return OwlProfiler.measure(program.name, program.sourceDigest, SampleKind.EVAL, ev.site, env.callSite) {
            if (!ticked || inDraw || timedEvals > 0) {
                guarded(where) { budget.eval(ev, env) } ?: Null
            } else {
                val started = System.nanoTime()
                timedEvals++
                try {
                    guarded(where) { budget.eval(ev, env) } ?: Null
                } finally {
                    timedEvals--
                    tickNanos += System.nanoTime() - started
                }
            }
        }
    }

    inline fun <T> guarded(
        where: String,
        f: () -> T,
    ): T? =
        try {
            f()
        } catch (e: WidgetStopped) {
            null
        } catch (e: WidgetError) {
            report("$where: ${e.message}")
            null
        } catch (e: RuntimeException) {
            report("$where: $e")
            null
        } catch (e: StackOverflowError) {
            report("$where: too deeply nested")
            null
        } catch (e: OutOfMemoryError) {
            report("$where: out of memory")
            null
        }

    private fun stopForNow() {
        report(MainTurnLimit.MESSAGE)
        Handler(Looper.getMainLooper()).post { stoppedNow.value = turnLimit?.stopped == true }
    }

    @MainThread
    fun resume() {
        turnLimit?.resume()
        retract(MainTurnLimit.MESSAGE)
        stoppedNow.value = false
    }

    override fun report(message: String) {
        val message = withoutSecrets(message)
        if (reported.add(message) && reported.size < 50) {
            Log.w("widgets", "${program.name}: $message")
            onError(message)
        }
    }

    private fun withoutSecrets(message: String) =
        secrets.fold(message) { m, i ->
            val v = read(i).textOrNull().orEmpty()
            if (v.isEmpty()) m else m.replace(v, "•••").replace(urlEncode(v), "•••")
        }

    override fun retract(message: String) {
        val message = withoutSecrets(message)
        if (reported.remove(message)) onRetract(message)
    }

    fun image(
        src: String,
        want: IntSize,
    ): WidgetImage? = images.image(src, want)

    fun imageShown(
        src: String,
        on: Boolean,
    ) = if (on) images.show(src) else images.hide(src)

    fun font(src: String): androidx.compose.ui.text.font.FontFamily? = fonts.font(src)

    internal class SourceBinding(
        @Volatile var instance: WidgetInstance,
        @Volatile var slot: Int,
        @Volatile var source: Global.Source,
        @Volatile var lease: Lease?,
        val job: Job,
    )

    private val sourceSessions = HashMap<Int, SourceBinding>()

    internal fun commitHotReload(
        old: WidgetInstance,
        plan: HotReloadPlan.Hot,
        onFocusTransfer: (WidgetInstance, WidgetInstance) -> Unit = { _, _ -> },
    ) {
        old.persistenceFenced = true
        for ((newSlot, oldSlot) in plan.stateMatches) {
            write(newSlot, old.read(oldSlot))
        }
        for ((newSlot, oldSlot) in plan.sampledMatches) {
            write(newSlot, old.read(oldSlot))
            old.lastSample[oldSlot]?.let { lastSample[newSlot] = it }
        }
        for ((newIdx, oldIdx) in plan.triggerMatches) {
            seen[newIdx] = old.seen[oldIdx]
        }
        for ((newSlot, oldSlot) in plan.sourceKeepLive) {
            write(newSlot, old.read(oldSlot))
            old.paused[oldSlot]?.let { paused[newSlot] = it }
            old.sourceSessions.remove(oldSlot)?.let { binding ->
                binding.lease?.transfer(owner)
                binding.instance = this
                binding.slot = newSlot
                binding.source = program.globals[newSlot] as Global.Source
                sourceSessions[newSlot] = binding
            }
            old.senders.remove(oldSlot)?.let { senders[newSlot] = it }
        }
        if (plan.sourceKeepLive.isNotEmpty()) {
            refreshes = old.refreshes
        }
        for ((newKey, oldKey) in plan.nodeMatches) {
            old.terminals.remove(oldKey)?.let { term ->
                term.surface.transfer(owner)
                terminals[newKey] = term
            }
            old.browsers.remove(oldKey)?.let { b -> browsers[newKey] = b }
            old.inputFields.remove(oldKey)?.let { f -> inputFields[newKey] = f }
            old.scrollStates.remove(oldKey)?.let { s -> scrollStates[newKey] = s }
            old.lazyListStates.remove(oldKey)?.let { s -> lazyListStates[newKey] = s }
            old.lazyGridStates.remove(oldKey)?.let { s -> lazyGridStates[newKey] = s }
        }
        focusGeneration = old.focusGeneration
        onFocusTransfer(old, this)
    }

    fun adopt(old: WidgetInstance) {
        program.globals.forEachIndexed { i, g ->
            if (g is Global.Source || g is Global.State || g is Global.Sampled) {
                val j = old.program.globals.indexOfFirst { it.name == g.name && it::class == g::class }
                val wasSecret = (old.program.globals.getOrNull(j) as? Global.State)?.secret == true
                val isSecret = (g as? Global.State)?.secret == true
                if ((wasSecret || isSecret) && (wasSecret != isSecret || old.program.secretHosts[g.name] != program.secretHosts[g.name])) return@forEachIndexed
                if (j < 0) return@forEachIndexed
                val v = old.read(j)
                val closed = (g as? Global.Source)?.takeIf { it.kind == "ws" && it.status }?.let { (v as? Obj)?.let { o -> Obj(o.fields + ("open" to FALSE)) } }
                write(i, closed ?: v)
            }
        }
        program.triggers.forEachIndexed { i, t ->
            val o = old.program.triggers.getOrNull(i)
            if (o?.kind == t.kind) seen[i] = old.seen[i]
        }
    }

    fun loaded() = program.globals.indices.all { program.globals[it] !is Global.Source || read(it) != Null || paused[it] == true }

    private val paused = mutableStateMapOf<Int, Boolean>()

    private var refreshes = MutableStateFlow(0)

    private fun refresh() = refreshes.update { it + 1 }

    private var fetches by mutableIntStateOf(0)

    fun fetching() = fetches > 0

    fun start(
        scope: CoroutineScope,
        timer: DueTimer,
        active: () -> Boolean,
        refreshing: () -> Boolean,
    ) {
        this.scope = scope
        images.scope = scope
        fonts.scope = scope
        picked?.let { store ->
            val kept = PickedImages.mentioned(persisted.map { read(it) })
            jobs += scope.launch(Dispatchers.IO) { store.sweep(kept) }
        }
        jobs +=
            scope.launch {
                var shown = foreground()
                snapshotFlow { foreground() }.collect { now ->
                    if (shown && !now) services.sound(this@WidgetInstance, null, null)
                    shown = now
                }
            }
        if (secrets.isNotEmpty() && secretFile != null) {
            jobs +=
                scope.launch {
                    snapshotFlow { secrets.map { read(it) } }.collect { values -> withContext(writer) { seal(values) } }
                }
        }
        if (persisted.isNotEmpty() && savedFile != null) {
            jobs +=
                scope.launch {
                    snapshotFlow { persisted.map { read(it) } }.conflate().collect { values ->
                        withContext(writer) { save(values) }
                        delay(5000)
                    }
                }
        }
        startTriggers(scope, timer, refreshing)
        program.globals.forEachIndexed { initialSlot, initialSource ->
            if (initialSource !is Global.Source) return@forEachIndexed
            if (initialSlot in sourceSessions) return@forEachIndexed
            lateinit var binding: SourceBinding
            val job =
                scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    val lease = resources.open(ResourceKind.SOURCE, owner)
                    binding.lease = lease
                    lease.use {
                        var last: Value? = null
                        var lastAsked: List<Value>? = null
                        var lastAt = 0L
                        var lastWait = 0L
                        var due = true
                        var batchId = 0L
                        var manualRefresh = false
                        val polling = {
                            refreshing() && (lastAt == 0L || binding.source.kind !in PRELOAD_ONCE || !binding.instance.preloadOnly())
                        }
                        while (isActive) {
                            awaitTrue(active)
                            val inst = binding.instance
                            val slot = binding.slot
                            val g = binding.source
                            if (g.optional && !inst.linux()) {
                                inst.write(slot, Null)
                                awaitTrue { inst.linux() }
                                continue
                            }
                            val pushed =
                                when {
                                    g.kind == "android.speech" -> inst.services.speechUpdates(inst.owner.id)
                                    g.kind == "android.search" -> inst.services.searchUpdates({ inst.query() })
                                    g.kind == "android.motion" && inst.program.kind == OwlKind.Wallpaper ->
                                        inst.services.androidUpdates("motion")?.let { inst.unlessStill(it) }
                                    g.kind == "android.media" && inst.program.kind == OwlKind.Wallpaper ->
                                        inst.services.androidUpdates("media")?.map(::onlyWhetherPlaying)?.distinctUntilChanged()
                                    g.kind.startsWith("android.") ->
                                        inst.services.androidUpdates(
                                            g.kind.removePrefix("android."),
                                            g.arg?.let { inst.eval(it, inst.root, g.name) },
                                        )
                                    else -> null
                                }
                            if (pushed != null) {
                                inst.untilPaused(active, g) {
                                    pushed.collect { v ->
                                        val cur = binding.instance
                                        val curSlot = binding.slot
                                        val curSource = binding.source
                                        cur.write(curSlot, v)
                                        cur.sample(curSource)
                                    }
                                }
                                continue
                            }
                            when (g.kind) {
                                "stream" -> {
                                    val command = inst.eval(g.arg!!, inst.root, g.name)
                                    if (command == Null) {
                                        inst.untilPaused(active, g) { snapshotFlow { binding.instance.eval(binding.source.arg!!, binding.instance.root, binding.source.name) }.first { it != Null } }
                                        continue
                                    }
                                    val current = if (g.arg!!.const == null) ({ active() && binding.instance.eval(binding.source.arg!!, binding.instance.root, binding.source.name) == command }) else active
                                    inst.usage.guestRan()
                                    val ended = inst.untilPaused(current, g) { inst.services.stream(inst.widgetId, command.toString()) { line -> binding.instance.set(binding.slot, binding.source, valueOf(binding.source, line)) } }
                                    if (ended) delay(5000)
                                }
                                "ws" -> inst.untilPaused(active, g) { binding.instance.listen(binding) }
                                "feed" -> awaitCancellation()
                                "file" ->
                                    inst.untilPaused(active, g) {
                                        snapshotFlow { binding.instance.eval(binding.source.arg!!, binding.instance.root, binding.source.name) }.collectLatest { path ->
                                            if (path != Null) binding.instance.services.fileUpdates(path.toString()).collect { text -> binding.instance.set(binding.slot, binding.source, valueOf(binding.source, text)) }
                                        }
                                    }
                                "storage" ->
                                    inst.untilPaused(active, g) {
                                        val updates = binding.instance.services.storageUpdates()
                                        suspend fun loadOnce() {
                                            val curInst = binding.instance
                                            val key = curInst.eval(g.arg!!, curInst.root, g.name)
                                            if (key == Null) {
                                                curInst.write(binding.slot, Null)
                                                return
                                            }
                                            val scopeName = g.headers?.let { curInst.eval(it, curInst.root, g.name).textOrNull() } ?: "durable"
                                            val r = curInst.services.storageRead(key.toString(), scopeName)
                                            if (g.status) {
                                                val v =
                                                    if (!r.ok || r.text == null) {
                                                        Null
                                                    } else if (g.json || r.isJson) {
                                                        Json.parseOrText(r.text)
                                                    } else {
                                                        Str(r.text)
                                                    }
                                                curInst.write(
                                                    binding.slot,
                                                    Obj(
                                                        mapOf(
                                                            "ok" to if (r.ok) TRUE else FALSE,
                                                            "status" to Str(r.status),
                                                            "value" to v,
                                                            "bytes" to Num(r.bytes.toDouble()),
                                                            "version" to Num(r.version.toDouble()),
                                                        ),
                                                    ),
                                                )
                                            } else if (r.ok && r.text != null) {
                                                curInst.set(binding.slot, binding.source, valueOf(binding.source, r.text))
                                            } else {
                                                curInst.write(binding.slot, Null)
                                            }
                                        }
                                        loadOnce()
                                        updates?.collect { loadOnce() } ?: awaitCancellation()
                                    }
                                "storageList" ->
                                    inst.untilPaused(active, g) {
                                        val updates = binding.instance.services.storageUpdates()
                                        suspend fun loadOnce() {
                                            val curInst = binding.instance
                                            val prefix = g.arg?.let { curInst.eval(it, curInst.root, g.name).textOrNull() } ?: ""
                                            val scopeName = g.headers?.let { curInst.eval(it, curInst.root, g.name).textOrNull() } ?: "durable"
                                            val r = curInst.services.storageList(prefix, scopeName)
                                            curInst.write(binding.slot, Lst(if (r.ok) r.keys.map { Str(it) } else emptyList()))
                                        }
                                        loadOnce()
                                        updates?.collect { loadOnce() } ?: awaitCancellation()
                                    }
                                "storageQuota" ->
                                    inst.untilPaused(active, g) {
                                        val updates = binding.instance.services.storageUpdates()
                                        binding.instance.write(binding.slot, binding.instance.services.storageQuota())
                                        updates?.collect { binding.instance.write(binding.slot, binding.instance.services.storageQuota()) } ?: awaitCancellation()
                                    }
                                else -> {
                                    if (g.arg?.const == Null) {
                                        inst.paused[slot] = true
                                        awaitCancellation()
                                    }
                                    awaitTrue(polling)
                                    val curInst = binding.instance
                                    val curSlot = binding.slot
                                    val curG = binding.source
                                    val seen = curInst.refreshes.value
                                    val built = curG.arg?.takeIf { it.const == null }
                                    val arg = built?.let { curInst.eval(it, curInst.root, curG.name) }
                                    if (arg == Null) {
                                        curInst.paused[curSlot] = true
                                        curInst.untilPaused(active, curG) { snapshotFlow { binding.instance.eval(built, binding.instance.root, binding.source.name) }.first { it != Null } }
                                        binding.instance.paused.remove(binding.slot)
                                        due = false
                                        continue
                                    }
                                    val extras = curInst.asks(curG)
                                    val asked = extras?.invoke()
                                    val periodMs = curInst.refreshPeriodMs(curG)
                                    val periodNanos = periodMs * NANOS_PER_MS
                                    if (due || arg != last || asked != lastAsked || System.nanoTime() >= lastAt + lastWait) {
                                        last = arg
                                        lastAsked = asked
                                        lastAt = System.nanoTime()
                                        curInst.fetches++
                                        val fetched =
                                            try {
                                                curInst.update(curSlot, curG, batchId, manualRefresh)
                                            } finally {
                                                curInst.fetches--
                                                val elapsed = System.nanoTime() - lastAt
                                                curInst.usage.refreshed(elapsed)
                                                if (OwlProfiler.enabled) {
                                                    OwlProfiler.recordExternalIo(curInst.program.name, curInst.program.sourceDigest, curG.name, elapsed)
                                                }
                                            }
                                        lastWait = if (fetched) periodNanos else minOf(periodNanos, RETRY_MS * NANOS_PER_MS)
                                    }
                                    val deadline =
                                        if (curG.kind == "clock") System.nanoTime() + (periodMs - System.currentTimeMillis() % periodMs) * NANOS_PER_MS else lastAt + lastWait
                                    val result =
                                        curInst.waitFor(timer, deadline, polling) {
                                            merge(
                                                binding.instance.refreshes.filter { it != seen }.map { Wake.REFRESH },
                                                built?.let { snapshotFlow { binding.instance.eval(it, binding.instance.root, binding.source.name) }.filter { v -> v != arg }.map { Wake.CHANGED } } ?: emptyFlow(),
                                                extras?.let { snapshotFlow { it() }.filter { v -> v != asked }.map { Wake.CHANGED } } ?: emptyFlow(),
                                            ).first()
                                        }
                                    val wake = result.wake
                                    due = wake == Wake.DUE || wake == Wake.REFRESH || curG.kind == "clock"
                                    batchId = if (wake == Wake.DUE) result.batchId else 0L
                                    manualRefresh = wake == Wake.REFRESH
                                    if ((built != null || extras != null) && !due) {
                                        binding.instance.waitFor(timer, lastAt + MIN_RERUN_MS * NANOS_PER_MS, polling) { awaitCancellation() }
                                    }
                                }
                            }
                        }
                    }
                }
            binding = SourceBinding(this@WidgetInstance, initialSlot, initialSource, null, job)
            sourceSessions[initialSlot] = binding
            job.start()
        }
    }

    private suspend fun awaitTrue(condition: () -> Boolean) {
        if (!condition()) snapshotFlow(condition).first { it }
    }

    private suspend fun untilPaused(
        active: () -> Boolean,
        g: Global.Source,
        block: suspend () -> Unit,
    ): Boolean {
        var ended = false
        coroutineScope {
            val reader =
                launch {
                    try {
                        block()
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        report("${g.name}: ${e.message ?: e}")
                    }
                    ended = true
                }
            val pause = launch { snapshotFlow { active() }.first { !it } }
            select {
                reader.onJoin {}
                pause.onJoin {}
            }
            reader.cancel()
            pause.cancel()
        }
        return ended
    }

    private fun refreshPeriodMs(g: Global.Source): Long {
        val every = (g.every * 1000).toLong().coerceAtLeast(100)
        return if (g.kind == "clock") every else (every * ceilings().refreshStretch).toLong()
    }

    private suspend fun waitFor(
        timer: DueTimer,
        deadline: Long,
        refreshing: () -> Boolean,
        signal: suspend () -> Wake,
    ): WakeResult =
        coroutineScope {
            val reached =
                async {
                    WakeResult(Wake.DUE, timer.until(deadline))
                }
            val signalled = async { WakeResult(signal(), 0L) }
            val away =
                async {
                    snapshotFlow { refreshing() }.first { !it }
                    WakeResult(Wake.AWAY, 0L)
                }
            try {
                select {
                    reached.onAwait { it }
                    signalled.onAwait { it }
                    away.onAwait { it }
                }
            } finally {
                reached.cancel()
                signalled.cancel()
                away.cancel()
            }
        }

    private val seen = arrayOfNulls<Value>(program.triggers.size)

    private val triggerRuns = RunLimit(program.triggers.size, MAX_TRIGGER_RUNS)

    private val eachRuns = RunLimit(program.triggers.size, MAX_EACH_RUNS)

    private val senders = java.util.concurrent.ConcurrentHashMap<Int, (String) -> Boolean>()

    private suspend fun listen(binding: SourceBinding) {
        val initialInst = binding.instance
        val initialSlot = binding.slot
        val initialG = binding.source
        var out: Value = (initialInst.read(initialSlot) as? Obj)?.fields?.get("out") ?: Null
        fun status(
            open: Boolean,
            err: String,
        ) {
            val cur = binding.instance
            val g = binding.source
            if (g.status) cur.write(binding.slot, Obj(mapOf("out" to out, "open" to bool(open), "err" to Str(err))))
        }
        snapshotFlow {
            val cur = binding.instance
            val g = binding.source
            val url = cur.eval(g.arg!!, cur.root, g.name)
            Triple(url, g.headers?.let { cur.eval(it, cur.root, g.name) }.textFields(), g.pin?.let { cur.eval(it, cur.root, g.name) }.textOrNull())
        }.collectLatest { (url, headers, pin) ->
            if (url == Null) return@collectLatest status(false, "")
            val job = currentCoroutineContext()[Job]
            var wait = WS_RETRY_MS
            while (true) {
                val began = System.currentTimeMillis()
                // A server ending it with 1000 isn't an error, though it may end each one at once.
                var err = ""
                val messages = WsInbox<Value?>(MAX_WS_QUEUE, MAX_WS_QUEUE_TEXT)
                val binary = java.util.concurrent.atomic.AtomicBoolean()
                try {
                    coroutineScope {
                        launch {
                            var binaryTold = false
                            messages.take({ binding.instance.report("${binding.source.name}: messages came faster than the widget took them; the oldest were skipped") }) { m ->
                                val cur = binding.instance
                                val g = binding.source
                                val slot = binding.slot
                                if (!binaryTold && binary.get()) {
                                    binaryTold = true
                                    cur.report("${g.name}: the server sends binary messages, which ws(...) skips; only text ones become its value")
                                }
                                if (m == null) return@take status(true, "")
                                if (g.status) {
                                    out = m
                                    status(true, "")
                                } else {
                                    cur.write(slot, m)
                                }
                                cur.sample(g)
                                for ((i, t) in cur.program.triggers.withIndex()) {
                                    if (t.each == slot) cur.fire(i, t, listOf(m, Null))
                                }
                            }
                        }
                        try {
                            val g = binding.source
                            binding.instance.services.webSocket(
                                url.toString(),
                                headers,
                                pin,
                                opened = { send ->
                                    if (job?.isActive != false) {
                                        binding.instance.senders[binding.slot] = send
                                        messages.put(null, 0)
                                    }
                                },
                                onText = { text -> messages.put(if (g.json) Json.parseOrText(text) else Str(text), text.length) },
                                onBinary = { if (binary.compareAndSet(false, true)) messages.put(null, 0) },
                            )
                        } finally {
                            messages.close()
                        }
                    }
                } catch (e: java.io.IOException) {
                    err = e.message ?: e.toString()
                    if (!binding.source.status) binding.instance.report("${binding.source.name}: $err")
                } finally {
                    binding.instance.senders.remove(binding.slot)
                    status(false, err)
                }
                if (System.currentTimeMillis() - began > WS_STEADY_MS) wait = WS_RETRY_MS
                delay(wait)
                wait = (wait * 2).coerceAtMost(WS_MAX_RETRY_MS)
            }
        }
    }

    override fun send(
        slot: Int,
        message: Value,
    ) {
        val text = if (message is Obj || message is Lst) Json.write(message, MAX_TEXT) ?: return report("send: a message with colors or functions in it isn't JSON") else message.toString()
        val send = senders[slot] ?: return report("send: ${program.globals[slot].name} isn't connected")
        if (!send(text)) report("send: ${program.globals[slot].name}'s connection is closing")
    }

    private fun startTriggers(
        scope: CoroutineScope,
        timer: DueTimer,
        refreshing: () -> Boolean,
    ) {
        program.triggers.forEachIndexed { i, t ->
            if (t.each != null) return@forEachIndexed
            if (t.kind == TriggerKind.FRAME) return@forEachIndexed
            jobs +=
                scope.launch {
                    when (t.kind) {
                        TriggerKind.EVERY -> {
                            val ms = (t.expr.const!!.num()!! * 1000).toLong().coerceAtLeast(1000)
                            while (isActive) {
                                awaitTrue(refreshing)
                                val deadline = System.nanoTime() + (ms * ceilings().refreshStretch).toLong() * NANOS_PER_MS
                                if (waitFor(timer, deadline, refreshing) { awaitCancellation() }.wake == Wake.DUE) fire(i, t)
                            }
                        }
                        TriggerKind.AT ->
                            snapshotFlow { eval(t.expr, root, "at") }.collectLatest { v ->
                                val at = v.num()?.takeIf { it > 0 } ?: return@collectLatest
                                if (seen[i] == Num(at)) return@collectLatest
                                // In steps: the clock behind delay stops while the phone sleeps, so one long wait would end late.
                                while (true) {
                                    val left = (at * 1000).toLong() - System.currentTimeMillis()
                                    if (left <= 0) break
                                    delay(left.coerceAtMost(30_000))
                                }
                                seen[i] = Num(at)
                                fire(i, t)
                            }
                        TriggerKind.WHEN ->
                            snapshotFlow { eval(t.expr, root, "when").truthy }.collect { now ->
                                val was = seen[i]?.truthy ?: false
                                seen[i] = bool(now)
                                if (now && !was) fire(i, t)
                            }
                        TriggerKind.FRAME -> Unit
                        TriggerKind.ON ->
                            snapshotFlow { eval(t.expr, root, "on") }.collect { v ->
                                if (v == Null) return@collect
                                val old = seen[i]
                                seen[i] = v
                                if (old != null && old != v) {
                                    fire(i, t, listOf(v, old))
                                } else if (old == null && t.first) {
                                    fire(i, t, listOf(v, Null))
                                }
                            }
                    }
                }
        }
    }

    private fun fire(
        i: Int,
        t: Trigger,
        values: List<Value> = emptyList(),
    ) {
        val each = t.each != null
        when ((if (each) eachRuns else triggerRuns).check(i, System.nanoTime() / 1_000_000)) {
            RunLimit.Verdict.RUN -> {}
            RunLimit.Verdict.JUST_HELD -> {
                usage.held()
                return report(
                    if (each) {
                        "on … each ran over $MAX_EACH_RUNS times in a second; the messages past that were skipped"
                    } else {
                        "${t.kind.word} ran over $MAX_TRIGGER_RUNS times in a second; does it change what it watches?"
                    },
                )
            }
            RunLimit.Verdict.HELD -> {
                usage.held()
                return
            }
        }
        inTrigger = true
        byDictation = t.dictation && (values.firstOrNull() as? Str)?.v?.let { it == services.heard(owner.id) } == true
        val began = System.nanoTime()
        try {
            t.action.run(root, values)
        } finally {
            usage.triggered(System.nanoTime() - began)
            inTrigger = false
            byDictation = false
        }
    }

    val runsEachFrame = program.triggers.any { it.kind == TriggerKind.FRAME }

    fun frame(dt: Double) {
        if (!runsEachFrame) return
        val values = listOf(Num(dt.coerceIn(0.0, MAX_FRAME_DT)))
        inTrigger = true
        inFrame = true
        val began = System.nanoTime()
        try {
            for (t in program.triggers) if (t.kind == TriggerKind.FRAME) t.action.run(root, values)
        } finally {
            usage.framed(System.nanoTime() - began)
            inTrigger = false
            inFrame = false
        }
    }

    private var inTrigger = false

    private var byDictation = false

    private var sounds = 0

    /**
     * A trigger plays only while the app or the widget's screen is showing, so nothing on the home screen makes a sound
     * on its own.
     */
    private fun sound(src: String) {
        val n = ++sounds
        if (src == "stop") return services.sound(this, null, null)
        if (inTrigger && !foreground()) return report("sound(...) in a trigger plays only while the app or screen is open")
        val scope = scope ?: return
        scope.launch {
            val (file, bytes) =
                withContext(Dispatchers.IO) {
                    when {
                        src.startsWith("https://") -> services.remoteFile(src) to null
                        src.startsWith("asset:") -> null to program.asset(src.removePrefix("asset:"))
                        else -> services.guestFile(src)?.takeIf { it.isFile } to null
                    }
                }
            if (n != sounds) return@launch
            if (file == null && bytes == null) return@launch report("sound '$src' couldn't be ${if (src.startsWith("https://")) "downloaded" else "found"}")
            services.sound(this@WidgetInstance, file, bytes) { report("sound '$src' couldn't play: $it") }
        }
    }

    fun setState(
        name: String,
        value: Value,
    ): String? {
        if (frozen) return "the widget is stopped by recovery"
        val i = program.globals.indexOfFirst { it.name == name }
        if (i < 0 || program.globals[i] !is Global.State) {
            val states = program.globals.filterIsInstance<Global.State>().joinToString { it.name }
            return if (i < 0) "no state '$name' (states: ${states.ifEmpty { "none" }})" else "'$name' isn't a state, so it can't be set (states: ${states.ifEmpty { "none" }})"
        }
        if ((program.globals[i] as Global.State).secret) return "'$name' is a secret, so it can't be set from outside"
        write(i, value)
        refresh()
        return null
    }

    fun showsStatusBar() = program.statusBar?.let { eval(it, root, "statusBar").truthy } ?: true

    private fun declaredFrameRate(): Double {
        val ev = program.fps ?: return MAX_FPS.toDouble()
        val read = timeRead
        val n = (eval(ev, root, "fps") as? Num)?.v
        timeRead = read
        val fewest = if (program.kind == OwlKind.Wallpaper && n != null && n <= 0) 0.0 else 1.0
        return if (n == null || n.isNaN()) MAX_FPS.toDouble() else n.coerceIn(fewest, MAX_FPS.toDouble())
    }

    fun frameRate(): Double = minOf(declaredFrameRate(), ceilings().maxFps)

    val standsStill get() = frameRate() == 0.0

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun unlessStill(updates: Flow<Value>): Flow<Value> = snapshotFlow { standsStill }.flatMapLatest { if (it) emptyFlow() else updates }

    fun holdsHome() = program.lock?.let { eval(it, root, "lock").truthy } == true

    fun canGoUp() = program.back?.let { eval(it, root, "back").truthy } == true

    fun goUp(): Boolean {
        if (frozen || !canGoUp()) return false
        program.onBack?.run(root, emptyList())
        return true
    }

    fun enterHint(): String? = program.enter?.let { eval(it, root, "enter").text() }

    fun barLook(): Obj? = program.bar?.let { eval(it, root, "bar") as? Obj }

    fun panelOpacity(): Float = program.opacity?.let { eval(it, root, "opacity").num()?.toFloat()?.coerceIn(0f, 1f) } ?: 0.97f

    fun tap() {
        if (frozen) return
        program.onTap?.run(root, emptyList())
    }

    fun submit(text: String): Boolean {
        val action = program.onSubmit ?: return false
        if (frozen) return false
        action.run(root, listOf(Str(text)))
        return true
    }

    fun key(key: String): Boolean {
        val action = program.onKey ?: return false
        if (frozen) return false
        action.run(root, listOf(Str(key)))
        return true
    }

    fun refreshNow() {
        if (!frozen) refresh()
    }

    var frozen = false
        private set

    private var screensMounted by mutableIntStateOf(0)

    val screenShowing: Boolean get() = screensMounted > 0

    fun screenMounted(mounted: Boolean) {
        screensMounted += if (mounted) 1 else -1
    }

    fun freeze() {
        frozen = true
        stop()
    }

    private val terminals = HashMap<Any, EmbeddedTerminal>()

    /** The compiler allows two Browsers in a file, never in a `for` or a component, so each node has one page. */
    private val browsers = HashMap<Any, EmbeddedBrowser>()

    fun terminal(
        node: Any,
        command: String?,
        fontSize: Double?,
    ): EmbeddedTerminal? {
        terminals[node]?.let { if (it.command == command && it.fontSize == fontSize) return it else it.closeOrDetachOrigin() }
        return services.terminal(command, fontSize, owner)?.also { terminals[node] = it }
    }

    fun browser(
        node: Any,
        url: String?,
        js: Boolean,
        zoom: Double,
    ): EmbeddedBrowser? {
        browsers[node]?.let {
            if (it.url == url && it.js == js && it.zoom == zoom) return it
            it.close()
        }
        return services.browser(url, js, zoom)?.also { browsers[node] = it }
    }

    fun revoke(revoked: Set<WidgetPermission>) {
        if (revoked.isEmpty()) return
        if (WidgetPermission.GUEST in revoked) {
            terminals.values.forEach { it.close() }
            terminals.clear()
        }
        if (WidgetPermission.NETWORK in revoked) {
            fonts.revokeRemote()
            browsers.values.forEach { it.close() }
            browsers.clear()
            services.invalidateRemoteFiles("")
        }
        program.globals.forEachIndexed { slot, g ->
            if (g !is Global.Source) return@forEachIndexed
            val perm =
                when {
                    g.kind == "cmd" || g.kind == "stream" -> WidgetPermission.GUEST
                    g.kind == "http" || g.kind == "ws" -> WidgetPermission.NETWORK
                    g.kind == "file" -> WidgetPermission.FILES
                    g.kind == "storage" || g.kind == "storageList" || g.kind == "storageQuota" -> WidgetPermission.STORAGE
                    g.kind.startsWith("android.") -> permissionForAndroidSource(g.kind.removePrefix("android."))
                    else -> null
                }
            if (perm != null && perm in revoked) {
                val cleared = if (g.kind.startsWith("android.")) deniedAndroidValue(g.kind.removePrefix("android.")) else Null
                write(slot, cleared)
            }
        }
        permissionGeneration++
    }

    fun owns(term: EmbeddedTerminal?) = term != null && term in terminals.values

    fun owns(b: EmbeddedBrowser?) = b != null && b in browsers.values

    @MainThread
    @CheckResult
    fun stop(): () -> Unit {
        disposed = true
        fonts.close()
        onStop()
        resources.retire(owner)
        services.sound(this, null, null)
        jobs.forEach { it.cancel() }
        jobs.clear()
        sourceSessions.values.forEach { it.job.cancel() }
        sourceSessions.clear()
        terminals.values.forEach { it.closeOrDetachOrigin() }
        terminals.clear()
        browsers.values.forEach { it.close() }
        browsers.clear()
        images.close()
        val current = !persistenceFenced && persistenceFence.current() == persistenceGen
        val saved = persisted.takeIf { current && it.isNotEmpty() }?.map { read(it) }
        val sealed = secrets.takeIf { current && it.isNotEmpty() }?.map { read(it) }
        return {
            saved?.let(::writeSaved)
            sealed?.let(::writeSealed)
        }
    }

    private fun asks(g: Global.Source): (() -> List<Value>)? {
        if (g.kind != "http" || listOfNotNull(g.headers, g.pin).all { it.const != null }) return null
        return { listOf(g.headers?.let { eval(it, root, g.name) } ?: Null, g.pin?.let { eval(it, root, g.name) } ?: Null) }
    }

    private val secretHostSet by lazy { program.secretHosts.values.flatten().toSet() }

    private suspend fun update(
        slot: Int,
        g: Global.Source,
        batchId: Long = 0L,
        manualRefresh: Boolean = false,
    ): Boolean {
        var fetched = true
        val permGen = permissionGeneration
        val value: Value =
            when (g.kind) {
                "clock" -> Num(Math.floor(System.currentTimeMillis() / 1000.0))
                "cmd", "http" -> {
                    val target = eval(g.arg!!, root, g.name).toString()
                    val sent = asks(g)?.invoke()
                    if (g.kind == "cmd") usage.guestRan()
                    try {
                        val r =
                            if (g.kind == "http") {
                                val headers = g.headers?.let { eval(it, root, g.name) }.textFields()
                                val pin = g.pin?.let { eval(it, root, g.name) }.textOrNull()
                                if (services is SharedServices) {
                                    services.httpSource(
                                        target,
                                        headers,
                                        g.timeout,
                                        pin = pin,
                                        shareable = !manualRefresh,
                                        secretHosts = secretHostSet,
                                    )
                                } else {
                                    services.http(target, headers, g.timeout, pin = pin)
                                }
                            } else {
                                withContext(WorkPriorityContext(priority())) { services.cmd(target, g.timeout) }
                            }
                        if (permissionGeneration != permGen || eval(g.arg!!, root, g.name).toString() != target || asks(g)?.invoke() != sent) return true
                        val out = if (g.json) withContext(Dispatchers.Default) { Json.parseOrText(r.out) } else Str(r.out)
                        fetched = g.kind != "http" || ok(g, r) || r.err == HTTP_TOO_BIG
                        if (g.status) {
                            Obj(mapOf("out" to out, "err" to Str(r.err), "code" to Num(r.code.toDouble()), "ok" to bool(ok(g, r))))
                        } else {
                            reportFailure(g, r)
                            out
                        }
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        if (e is AdmissionRefused) return false
                        report("${g.name}: ${e.message}")
                        return g.kind != "http"
                    }
                }
                else ->
                    try {
                        val name = g.kind.removePrefix("android.")
                        val arg = g.arg?.let { eval(it, root, g.name) }
                        val v =
                            if (batchId > 0L && services is SharedServices) {
                                services.androidBatch(name, arg, batchId)
                            } else {
                                services.android(name, arg)
                            }
                        if (permissionGeneration != permGen) return true
                        v
                    } catch (e: RuntimeException) {
                        report("${g.name}: ${e.message ?: e}")
                        return true
                    }
            }
        write(slot, value)
        sample(g)
        return fetched
    }

    private fun ok(
        g: Global.Source,
        r: ShellResult,
    ) = if (g.kind == "http") r.code in 200..299 else r.code == 0

    private fun reportFailure(
        g: Global.Source,
        r: ShellResult,
    ) {
        when {
            g.kind == "http" -> if (!ok(g, r)) report("${g.name}: ${httpFailure(r)}")
            r.timedOut -> report("${g.name}: timed out after ${g.timeout}s; add `timeout 30s` to the source if it needs longer")
            // grep finding nothing and pacman -Qu with no updates exit non-zero without printing to stderr.
            r.code != 0 && r.err.isNotBlank() -> report("${g.name}: ${commandFailure(r)}")
        }
    }

    private fun valueOf(
        g: Global.Source,
        text: String,
    ) = if (g.json) Json.parseOrText(text) else Str(text)

    private fun set(
        slot: Int,
        g: Global.Source,
        value: Value,
    ) {
        write(slot, value)
        sample(g)
    }

    private fun sample(g: Global.Source) {
        updates.intValue++
        images.recheck(g.kind)
        program.globals.forEachIndexed { i, g ->
            if (g !is Global.Sampled) return@forEachIndexed
            val v = eval(g.of, root, g.name)
            if (v == Null) return@forEachIndexed
            if (g.prev) {
                val last = lastSample[i]
                if (last != v) {
                    write(i, last ?: Null)
                    lastSample[i] = v
                }
            } else {
                val list = (read(i) as? Lst)?.items.orEmpty()
                write(i, Lst((list + v).takeLast(g.keep)))
            }
        }
    }

    private val lastSample = HashMap<Int, Value>()

    class Kept(
        val saved: KeptFile,
        val sealed: KeptFile,
    )

    sealed interface KeptFile {
        data object Missing : KeptFile

        data object Unreadable : KeptFile

        class Read(
            val values: Map<Int, Value>,
        ) : KeptFile
    }

    companion object {
        @WorkerThread
        fun kept(
            program: Program,
            services: Services,
            savedFile: File?,
            secretFile: File?,
        ) = Kept(readSaved(program, savedFile), readSealed(program, services, secretFile))

        private fun readSaved(
            program: Program,
            file: File?,
        ): KeptFile {
            val found = file?.takeIf { PersistedValues.slots(program).isNotEmpty() && it.exists() } ?: return KeptFile.Missing
            val text = runCatching { found.readText() }.getOrNull() ?: return KeptFile.Unreadable
            return KeptFile.Read(PersistedValues.decode(program, text, System.currentTimeMillis() / 1000.0))
        }

        private fun readSealed(
            program: Program,
            services: Services,
            file: File?,
        ): KeptFile {
            val secrets = secretSlots(program)
            val found = file?.takeIf { secrets.isNotEmpty() && it.exists() } ?: return KeptFile.Missing
            val text = runCatching { found.readBytes() }.getOrNull()?.let(services::unseal)?.toString(Charsets.UTF_8) ?: return KeptFile.Unreadable
            val saved = (runCatching { Json.parse(text) }.getOrNull() as? Obj)?.fields ?: return KeptFile.Unreadable
            val values = HashMap<Int, Value>()
            for (i in secrets) {
                val name = program.globals[i].name
                // Sealed for other servers: the file was changed to send it elsewhere, so it's asked for again.
                if ((saved[name] as? Obj)?.fields?.get("hosts") == hosts(program, name)) (saved[name] as Obj).fields["value"]?.let { values[i] = it }
            }
            return KeptFile.Read(values)
        }

        private fun secretSlots(program: Program) = program.globals.indices.filter { (program.globals[it] as? Global.State)?.secret == true }

        private fun hosts(
            program: Program,
            name: String,
        ): Value = Lst(program.secretHosts[name].orEmpty().map { Str(it) })

        private const val SLOW_DRAW_NANOS = 4_000_000.0

        private const val NOT_STARTED = Long.MIN_VALUE

        private const val WARMUP_DRAWS = 120

        private const val MIN_RERUN_MS = 1_000L

        private const val MAX_FRAME_DT = 0.1

        private const val MAX_TRIGGER_RUNS = 10

        private const val MAX_EACH_RUNS = 100

        private const val MAX_WS_QUEUE = 256

        private const val MAX_WS_QUEUE_TEXT = 2L shl 20

        private const val WS_RETRY_MS = 1_000L
        private const val WS_MAX_RETRY_MS = 60_000L

        private const val WS_STEADY_MS = 30_000L

        private const val MAX_SPRITES = 64

        private const val RETRY_MS = 30_000L

        private const val NANOS_PER_MS = 1_000_000L

        private const val POST_TIMEOUT_S = 30
    }
}

private fun httpFailure(r: ShellResult) = "${if (r.code > 0) "HTTP ${r.code}" else "request failed"}: ${r.err}"

private fun commandFailure(r: ShellResult) = "exit ${r.code}: ${r.err.lines().take(3).joinToString(" / ")}"

private enum class Wake { DUE, REFRESH, CHANGED, AWAY }

private data class WakeResult(val wake: Wake, val batchId: Long)

internal fun onlyWhetherPlaying(media: Value): Value = Obj((media as? Obj)?.fields.orEmpty().filterKeys { it == "available" || it == "playing" })
