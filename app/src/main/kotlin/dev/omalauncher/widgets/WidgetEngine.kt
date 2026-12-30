package dev.omalauncher.widgets

import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import dev.omalauncher.recovery.Recovery
import dev.omalauncher.recovery.compilerIdentity
import dev.omalauncher.recovery.restoreCompatibleRevision
import dev.omalauncher.recovery.RevisionCompilation
import dev.omalauncher.recovery.awaitRestoredCompilation
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.ConfigTransaction
import dev.omalauncher.storage.DirectoryWatcher
import dev.omalauncher.widgets.lang.sha256Hex
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.FileObserver
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import dev.omalauncher.system.AndroidNotifyBackend
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.Notify
import dev.omalauncher.system.NotifyProducerKind
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.widgets.runtime.PublishedNotificationStore
import dev.omalauncher.BuildConfig
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.pacmanInstall
import dev.omalauncher.linux.runJob
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.voice.RecognizerKind
import dev.omalauncher.voice.SpeechModelManifest
import dev.omalauncher.voice.SpeechModelProposals
import dev.omalauncher.voice.VoiceKind
import dev.omalauncher.apps.IconProposals
import dev.omalauncher.search.SearchTargets
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.TileLook
import dev.omalauncher.theme.WallpaperPlace
import dev.omalauncher.theme.wallpaperState
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.widgets.runtime.HotReloadPlan
import dev.omalauncher.widgets.runtime.PersistenceFence
import dev.omalauncher.widgets.runtime.planHotReload
import dev.omalauncher.widgets.lang.CompatibilityChecker
import dev.omalauncher.widgets.lang.CompatibilityTarget
import dev.omalauncher.widgets.lang.CompileCache
import dev.omalauncher.widgets.lang.CompileCancelledException
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.ComponentExtractor
import dev.omalauncher.widgets.lang.LauncherModules
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.ModuleResolver
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.ResolvedModule
import dev.omalauncher.widgets.lang.RevisionGate
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.lang.textsLanguage
import dev.omalauncher.widgets.market.Shared
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import dev.omalauncher.widgets.runtime.DecodedImages
import dev.omalauncher.widgets.runtime.ImageDecodeCoordinator
import dev.omalauncher.widgets.runtime.InProcessImageWorker
import dev.omalauncher.widgets.runtime.IsolatedImageWorker
import dev.omalauncher.system.WidgetDiagnosticsSnapshot
import dev.omalauncher.system.WidgetWorkEntry
import dev.omalauncher.widgets.runtime.DueTimer
import dev.omalauncher.widgets.runtime.EvalCounts
import dev.omalauncher.widgets.runtime.WidgetEventBroker
import dev.omalauncher.widgets.runtime.WidgetImage
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.widgets.runtime.WidgetPowerSettings
import dev.omalauncher.widgets.runtime.WidgetUsage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import dev.omalauncher.widgets.render.Previews

class WidgetSpec(
    val file: File,
    val id: String,
    val name: String,
    val page: Int,
    val order: Int,
    val program: Program?,
    val error: String? = null,
    val size: Pair<Int, Int>? = null,
    val minSize: Pair<Int, Int> = 1 to 1,
    val stamp: Long = 0,
    val kind: OwlKind = OwlKind.Widget,
    val restorable: Boolean = false,
) {
    val isFace get() = kind == OwlKind.Face

    fun onPage(page: Int) = WidgetSpec(file, id, name, page, order, program, error, size, minSize, stamp, kind, restorable)
}

enum class WidgetHealth { RUNNING, STALE, BROKEN, QUARANTINED }

fun List<WidgetSpec>.app(file: String) = firstOrNull { it.file.name == file && it.kind == OwlKind.App }

data class AndroidWidgetSizing(
    val label: String?,
    val defaultSize: Pair<Int, Int>,
    val minSize: Pair<Int, Int>,
    val resizable: Boolean,
)

class WidgetEngine(
    private val context: Context,
    private val proot: Proot,
    private val runtime: Runtime,
    private val recovery: Recovery,
) {
    val dir = LauncherData.widgetsDir(context)
    val componentsDir get() = File(dir, "components")
    private val launcherModulesDir get() = File(componentsDir, LauncherModules.FOLDER)

    private val limits by lazy { BuildLimits.of(context) }

    private val decoded = DecodedImages<WidgetImage.Raster>(memoryBudget = runtime.memory)

    private val imageDecoder =
        ImageDecodeCoordinator(
            primary = IsolatedImageWorker(context),
            fallback = InProcessImageWorker(),
            onRepeatedFailure = { ownerId ->
                specs.firstOrNull { it.id == ownerId }?.let { spec ->
                    recovery.startup.quarantine(spec.file.name)
                }
            },
        )

    val compileCache = CompileCache()

    private val compileRevisions = RevisionGate()

    /** Where `owl-send` drops requests (<id>.req) and reads the answers (<id>.done); see [receive]. */
    private val inboxDir get() = File(dir, ".inbox")

    private val previewDir get() = File(dir, ".preview")

    val missing get() = dependencies.missing

    val installs get() = dependencies.installs

    fun installDependencies(spec: WidgetSpec) = dependencies.install(spec)

    fun recheckDependencies() = dependencies.recheck()

    fun installDependenciesWhenLoaded(fileName: String) = dependencies.installWhenLoaded(fileName)

    fun forgetDependencyInstall(fileName: String) = dependencies.forget(fileName)

    suspend fun wallpaperStill(spec: WidgetSpec): File? = previews.wallpaperStill(spec)

    fun tileShape(spec: WidgetSpec) = previews.tileShape(spec)

    fun previewOf(spec: WidgetSpec): File = File(previewDir, "${spec.file.name}.png")

    private val retrying = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var lastLibDigest = "none"

    private val identity = recovery.identity
    private val stateDir = identity.stateDir
    private val pickedDir = File(context.filesDir, "widget-picked")
    val specs = mutableStateListOf<WidgetSpec>()
    private val namedSpecs = NamedStateList(specs) { it.file.name }

    internal fun specFor(name: String): WidgetSpec? = namedSpecs[name]
    /**
     * Observed: Linux coming up after the first load recomposes a tile that needs it before the reload starts its
     * instance, and when that reload changes no spec nothing else would draw the tile again.
     */
    private val instances = mutableStateMapOf<String, WidgetInstance>()
    private val homeSource = HomeSource(context)
    val layout = WidgetLayout(context, homeSource.seed)
    val shortcuts = Shortcuts(layout, homeSource.seed)

    val home =
        HomeStore(context, this, runtime, homeSource).also { home ->
            layout.onSave = home::changed
            shortcuts.onSave = home::changed
        }
    val transactions = ConfigTransaction(LauncherData.configTransactionDir(context), context.filesDir)
    val compatibility = CompatibilityStore(File(context.filesDir, CompatibilityStore.FILE_NAME))
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e("widgets", "a widget's job failed", e) })
    private val services = WidgetServices(context, proot, runtime, scope)
    val grants get() = services.grants
    private val dueTimer = DueTimer(scope)
    val power = WidgetPowerSettings(File(context.filesDir, "widget-power.json"))

    val temporary = TemporaryTiles(File(context.filesDir, TemporaryTiles.FILE_NAME))

    val permissions = WidgetPermissions(File(context.filesDir, WidgetPermissions.FILE_NAME))

    val storage = WidgetStorage(context.filesDir, isGranted = { id -> permissions.allows(id, WidgetPermission.STORAGE) })

    val connections = WidgetConnections(File(context.filesDir, WidgetConnections.FILE_NAME))

    val eventBroker =
        WidgetEventBroker(
            connections,
            dev.omalauncher.widgets.runtime.PermissionChecker { id, req -> req.all { permissions.allows(id, it) } },
        )

    internal val publishedNotifications =
        PublishedNotificationStore(
            Notify.hub,
            AndroidNotifyBackend(context.applicationContext),
            context.getString(dev.omalauncher.R.string.widgets_notify_channel),
        ) { producer, event ->
            if (producer.kind == NotifyProducerKind.WIDGET) {
                instances.values.firstOrNull { it.owner.id == producer.id }?.deliverNotifyEvent(event)
            }
        }

    private val checks = WidgetChecks(dir, scope)
    private val previews = WidgetPreviews(context, runtime, this, checks)
    private val dependencies = WidgetDependencies(proot, runtime, this, services, checks, scope)
    private val stateFiles = WidgetStateFiles(stateDir, pickedDir, File(context.cacheDir, "widget-removed"), scope)

    var launcherAction by services::launcherAction

    internal var appHandlers by services::appHandlers

    var view by services::view

    private val restoreBlocked = MutableStateFlow(false)

    private val restoreToFollow = AtomicBoolean(false)

    fun setRestoreBlocked(blocked: Boolean) {
        val prev = restoreBlocked.value
        if (blocked) restoreToFollow.set(true)
        restoreBlocked.value = blocked
        if (prev && !blocked) changes.trySend(false)
    }

    val airpods get() = services.airpods
    val surroundings get() = services.surroundings

    val volume get() = services.volume

    val calls get() = services.calls

    val sms get() = services.sms

    /** android.media and android.modes' Do Not Disturb switch need notification access. */
    val media get() = services.media

    fun connectivitySnapshot() = services.connectivity.snapshot()

    val sources = MarketSources(File(dir, ".market-sources.json"))
    val market = Market(this, OwlKind.Widget)
    val faceMarket = Market(this, OwlKind.Face)
    val appMarket = Market(this, OwlKind.App)
    val panelMarket = Market(this, OwlKind.Panel)
    val wallpaperMarket = Market(this, OwlKind.Wallpaper)

    val markets get() = listOf(market, faceMarket, appMarket, panelMarket, wallpaperMarket)

    fun market(kind: OwlKind) = markets.firstOrNull { it.kind == kind } ?: market

    var updating by mutableStateOf(false)
        private set

    var updateError by mutableStateOf<String?>(null)
        private set

    fun checkUpdates() {
        scope.launch { for (m in markets) m.refresh() }
    }

    fun updateAll() {
        if (updating) return
        updating = true
        updateError = null
        scope.launch {
            try {
                for (m in markets) {
                    for (e in m.updates.filterNot(m::edited)) {
                        m.install(e, page = 0)?.let { updateError = "${e.name}: $it" }
                    }
                }
            } finally {
                updating = false
            }
        }
    }

    /** Android replacing the home activity can deliver the old one's onStop after the new one's onStart: a count, not a flag. */
    private var started by mutableIntStateOf(0)

    val visible get() = started > 0

    fun homeStarted() {
        started++
        reconcileTemporary()
        if (loaded) scope.launch { loadMissedEdits() }
    }

    private suspend fun loadMissedEdits() {
        val known = specs.associate { it.file.name to it.stamp }
        val onDisk = withContext(Dispatchers.IO) { widgetFiles().associate { it.name to it.lastModified() } }
        if (onDisk == known) return
        DirectoryWatcher.shared.renew(dir)
        changes.trySend(true)
    }

    fun homeStopped() {
        started = (started - 1).coerceAtLeast(0)
        scheduleExpiry()
    }

    var linux by mutableStateOf(false)
        private set

    fun linuxChanged(on: Boolean) {
        if (linux == on) return
        linux = on
        if (!on) dependencies.clear()
        changes.trySend(false)
    }

    fun waitsForLinux(spec: WidgetSpec) = !linux && spec.program?.needsLinux == true

    var openScreen by mutableStateOf<String?>(null)

    fun persistedFile(name: String): File? = identity.linkedId(name)?.let(stateFiles::saved)

    @MainThread
    fun reloadPersisted(name: String) {
        instances[name]?.reloadPersisted()
    }

    fun isApp(name: String) = instances[name]?.program?.kind == OwlKind.App

    fun appInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specFor(name)?.takeIf { it.kind == OwlKind.App } ?: return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.App }?.let { spec to it }
    }

    private val ownWindows = mutableStateMapOf<String, Int>()

    fun windowShown(name: String) {
        ownWindows[name] = (ownWindows[name] ?: 0) + 1
    }

    fun windowHidden(name: String) {
        val n = (ownWindows[name] ?: 0) - 1
        if (n > 0) ownWindows[name] = n else ownWindows.remove(name)
    }

    val appCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private val availableApps by derivedStateOf(structuralEqualityPolicy()) {
        specs.filter { it.kind == OwlKind.App && it.program != null && !waitsForLinux(it) }
    }

    fun apps(): List<WidgetSpec> = availableApps

    internal fun appSpec(name: String): WidgetSpec? = specFor(name)?.takeIf { it.kind == OwlKind.App && it.program != null && !waitsForLinux(it) }

    fun panels(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.Panel && it.file.name != STOCK_DRAWER }

    fun drawerPanel(): String? = listOf(LauncherStyle.style[Style.SWIPE_UP], DRAWER, STOCK_DRAWER).firstOrNull { panelInstance(it) != null }

    fun panelInstance(name: String): Pair<WidgetSpec, WidgetInstance>? {
        val spec = specFor(name)?.takeIf { it.kind == OwlKind.Panel } ?: return null
        if (waitsForLinux(spec)) return null
        return instances[name]?.takeIf { it.program.kind == OwlKind.Panel }?.let { spec to it }
    }

    var shownPanels by mutableStateOf(emptySet<String>())

    val panelCloses = MutableSharedFlow<String>(extraBufferCapacity = 4)

    private fun gesturePanels() = setOfNotNull(drawerPanel(), LauncherStyle.style[Style.SWIPE_DOWN])

    fun keybarInstance(): WidgetInstance? =
        listOf(KEYBAR, STOCK_KEYBAR).firstNotNullOfOrNull { name -> specFor(name)?.takeIf { it.kind == OwlKind.Keybar }?.let(::instance) }

    private var keybarShown by mutableIntStateOf(0)

    fun keybarShown(shown: Boolean) {
        keybarShown += if (shown) 1 else -1
    }

    fun stripSpec(): WidgetSpec? = listOf(STRIP, STOCK_STRIP).firstNotNullOfOrNull { name -> specFor(name)?.takeIf { it.kind == OwlKind.Strip && it.program != null } }

    fun stripInstance(): WidgetInstance? = stripSpec()?.let(::instance)

    var stripVertical by mutableStateOf(false)

    private val stripPrefs = LauncherData.prefs(context)

    var stripHeightPx by mutableIntStateOf(stripPrefs.getInt(STRIP_HEIGHT, -1))
        private set
    var stripWidthPx by mutableIntStateOf(stripPrefs.getInt(STRIP_WIDTH, -1))
        private set

    fun stripMeasured(
        vertical: Boolean,
        px: Int,
    ) {
        if (px == if (vertical) stripWidthPx else stripHeightPx) return
        if (vertical) stripWidthPx = px else stripHeightPx = px
        stripPrefs.edit { putInt(if (vertical) STRIP_WIDTH else STRIP_HEIGHT, px) }
    }

    fun isHomeKind(spec: WidgetSpec) = spec.kind == OwlKind.Widget || spec.kind == OwlKind.Face

    private fun referenced(name: String) = layout.page(name, Screen.MAIN) != null || name in stackedWidgetNames()

    private fun standingOf(spec: WidgetSpec) = temporary.standing(spec.file.name, referenced(spec.file.name))

    fun isOffHome(spec: WidgetSpec) = isHomeKind(spec) && standingOf(spec) == TemporaryTiles.Standing.Hidden

    fun offHome(): List<WidgetSpec> = specs.filter(::isOffHome)

    fun isTerminal(spec: WidgetSpec) = spec.program?.terminal == true || spec.file.name.startsWith(TERMINAL_PREFIX)

    class Removed(
        val item: HomeItem,
        internal val shortcuts: Shortcuts.Kept,
        internal val places: WidgetLayout.Places,
    )

    var removed by mutableStateOf<Removed?>(null)
        private set

    @MainThread
    fun removeFromHome(item: HomeItem) {
        forgetRemoved()
        val kept = shortcuts.keep(item.key)
        val places = layout.places(kept.keys)
        when (item) {
            is WidgetItem -> takeOffHome(item.spec)
            is Shortcut, is Folder -> shortcuts.remove(item.key)
            else -> return
        }
        layout.remove(item.key)
        removed = Removed(item, kept, places)
    }

    @MainThread
    fun undoRemoval() {
        val back = removed ?: return
        removed = null
        val item = back.item
        val others = itemsOn(item.page).filter { it.key !in back.places.keys }
        if (item !is WidgetItem) shortcuts.putBack(back.shortcuts)
        layout.putBack(back.places)
        val cell = layout.cell(item.key)
        if (cell != null && others.any { layout.cell(it.key)?.overlaps(cell) == true }) layout.clearCell(item.key)
        home.changed()
        changes.trySend(false)
    }

    @MainThread
    fun forgetRemoved() {
        if (removed == null) return
        removed = null
    }

    fun dropFromHome(spec: WidgetSpec) {
        if (isTerminal(spec)) removeWidget(spec) else takeOffHome(spec)
    }

    fun takeOffHome(spec: WidgetSpec) {
        val name = spec.file.name
        if (openScreen == name) openScreen = null
        if (quickView == name) quickView = null
        temporary.remove(name)
        layout.remove(name)
        changes.trySend(false)
        home.changed()
    }

    fun placeOnHome(
        spec: WidgetSpec,
        page: Int = if (spec.isFace) newFacePage() else activePage,
    ) {
        val name = spec.file.name
        temporary.pin(name)
        placeOnPage(name, page)
        changes.trySend(false)
        home.changed()
    }

    fun settleUnreferenced(
        listed: Set<String>,
        leftOutStay: Boolean,
    ) {
        var changed = false
        for (spec in specs) {
            val name = spec.file.name
            if (!isHomeKind(spec)) continue
            if (name in listed) {
                changed = temporary.pin(name) || changed
                continue
            }
            if (layout.page(name, Screen.MAIN) != null) {
                if (leftOutStay) continue
                layout.remove(name)
                changed = true
            } else if (leftOutStay && !temporary.has(name)) {
                layout.setPage(name, spec.page)
                changed = true
            }
        }
        if (changed) changes.trySend(false)
    }

    fun onHome(spec: WidgetSpec) = isHomeKind(spec) && standingOf(spec) is TemporaryTiles.Standing.Permanent

    fun isShownTemporary(spec: WidgetSpec) = isHomeKind(spec) && standingOf(spec) is TemporaryTiles.Standing.Shown

    fun screenInstance(): Pair<WidgetSpec, WidgetInstance>? {
        val name = openScreen ?: return null
        val spec = specFor(name) ?: return null
        return instance(spec)?.takeIf { it.program.screen != null }?.let { spec to it }
    }

    var quickView by mutableStateOf<String?>(null)
        private set

    fun offersQuickView(spec: WidgetSpec): Boolean {
        val program = spec.program ?: return false
        return spec.kind == OwlKind.Widget && !program.isFace && program.screen != null && !program.screenTerminal
    }

    fun canQuickView(spec: WidgetSpec): Boolean = offersQuickView(spec) && instance(spec)?.frozen == false

    fun showQuickView(spec: WidgetSpec) {
        quickView = spec.file.name
    }

    fun closeQuickView() {
        quickView = null
    }

    fun expandQuickView() {
        quickView?.let { openScreen = it }
        quickView = null
    }

    fun previewFromGesture(name: String) {
        val spec = specFor(name) ?: return
        if (instance(spec)?.program?.screen == null) return
        if (canQuickView(spec) && onActivePage(spec)) showQuickView(spec) else openScreen = name
    }

    private fun onActivePage(spec: WidgetSpec) = onHome(spec) && pages.indexOf(spec.page) == pages.indexOf(activePage)

    var activePage by mutableIntStateOf(1)
        private set

    private var visiblePages by mutableStateOf(listOf(1))

    fun visibleShortcuts(): List<Shortcut> = buildList {
        for (page in visiblePages) {
            for (item in itemsOn(page)) {
                when (val shown = if (item is StackItem) item.activeMember else item) {
                    is Shortcut -> add(shown)
                    is Folder -> addAll(shown.apps)
                    else -> Unit
                }
            }
        }
    }

    fun showPages(shown: List<Int>) {
        val page = shown.firstOrNull() ?: 1
        if (page != activePage) quickView = null
        activePage = page
        visiblePages = shown.ifEmpty { listOf(page) }
    }

    fun setPage(
        fileName: String,
        page: Int,
    ) = layout.setPage(fileName, page)

    fun show(screen: Screen) {
        val seeding = screen.ownColumns && loaded && !layout.has(screen)
        if (seeding) seedFromMain(screen)
        if (layout.screen == screen) {
            if (seeding) repage()
            return
        }
        layout.show(screen)
        repage()
    }

    private fun seedFromMain(screen: Screen) {
        val main = itemsByPageOn(Screen.MAIN).values.flatten()
        val minWidth = main.associate { it.key to it.minSize.first }
        val seeded = if (screen == Screen.UNFOLDED) ::seedUnfolded else ::seedLandscape
        val seed =
            seeded(
                main.map { Triple(it.key, it.page, layout.cell(it.key, Screen.MAIN)) },
                layout.columnsOf(Screen.MAIN),
                layout.columnsOf(screen),
            ) { minWidth[it] ?: 1 }
        layout.seed(screen, seed)
    }

    val androidWidgets = mutableStateListOf<AndroidWidgetItem>()
    val stacks = mutableStateListOf<StackItem>()
    var onAndroidWidgetRemoved: (String) -> Unit = {}
    var onAndroidWidgetsSynced: (Set<String>) -> Unit = {}
    var androidWidgetInfo: (android.content.ComponentName, Long?) -> AndroidWidgetSizing? = { _, _ -> null }
    var preservedAndroidWidgetIds: () -> Set<String> = { emptySet() }

    fun allAndroidWidgetIds(): Set<String> =
        (androidWidgets.map { it.id } + stacks.flatMap { it.members }.filterIsInstance<AndroidWidgetItem>().map { it.id } + preservedAndroidWidgetIds()).toSet()

    private val stackedNames by derivedStateOf(structuralEqualityPolicy()) {
        stacks.flatMapTo(HashSet()) { it.members.filterIsInstance<WidgetItem>().map { w -> w.key } }
    }

    private fun stackedWidgetNames(): Set<String> = stackedNames

    private val stackByMember by derivedStateOf {
        buildMap {
            for (stack in stacks) for (member in stack.members) put(member.key, stack)
        }
    }

    fun stackOf(key: String): StackItem? = stackByMember[key]

    fun stackPageOf(fileName: String): Int? = stackOf(fileName)?.page

    fun lookOf(key: String): TileLook = layout.look(key).takeUnless { it.isEmpty } ?: stackOf(key)?.let { layout.look(it.key) } ?: TileLook.NONE

    fun setLook(
        key: String,
        look: TileLook,
    ) = layout.setLook(key, look)

    fun canHaveLook(item: HomeItem) = (item is WidgetItem && !item.isFace) || item is AndroidWidgetItem || item is StackItem

    fun homePageOf(spec: WidgetSpec): Int? = layout.page(spec.file.name, Screen.MAIN) ?: stackPageOf(spec.file.name)

    fun placedAndroidWidgets(): List<Pair<AndroidWidgetItem, StackItem?>> =
        androidWidgets.map { it to null } + stacks.flatMap { s -> s.members.filterIsInstance<AndroidWidgetItem>().map { it to s } }

    fun takeOffHome(item: AndroidWidgetItem) {
        val stack = stacks.firstOrNull { s -> s.members.any { it is AndroidWidgetItem && it.id == item.id } }
        if (stack == null) removeAndroidWidget(item.id) else removeFromStack(stack.id, stack.members.indexOfFirst { it is AndroidWidgetItem && it.id == item.id })
    }

    fun androidWidgetsOn(screen: Screen = layout.screen): List<AndroidWidgetItem> {
        if (screen == layout.screen) return androidWidgets
        layout.pageStamp
        return androidWidgets.map { it.copy(page = layout.page(it.key, screen) ?: screen.fromMain(it.page)) }
    }

    fun stacksOn(screen: Screen = layout.screen): List<StackItem> {
        if (screen != layout.screen) layout.pageStamp
        return stacks.map { stack ->
            val p = if (screen == layout.screen) stack.page else (layout.page(stack.key, screen) ?: screen.fromMain(stack.page))
            val resolved =
                stack.members.map { member ->
                    when (member) {
                        is WidgetItem -> WidgetItem((specFor(member.key) ?: member.spec).onPage(p))
                        is AndroidWidgetItem -> member.copy(page = p)
                        is Shortcut -> member.copy(page = p)
                        is Folder -> member.copy(page = p, apps = member.apps.map { it.copy(page = p) })
                        is StackItem -> member
                    }
                }
            stack.copy(members = resolved, page = p)
        }
    }

    fun setHomeTiles(
        androidItems: List<AndroidWidgetItem>,
        stackItems: List<StackItem>,
    ) {
        androidWidgets.clear()
        androidWidgets.addAll(androidItems)
        stacks.clear()
        stacks.addAll(stackItems)
        onAndroidWidgetsSynced(allAndroidWidgetIds())
    }

    fun setAndroidWidgets(items: List<AndroidWidgetItem>) {
        androidWidgets.clear()
        androidWidgets.addAll(items)
        onAndroidWidgetsSynced(allAndroidWidgetIds())
    }

    fun addAndroidWidget(
        item: AndroidWidgetItem,
        cell: Cell?,
    ) {
        androidWidgets += item
        layout.setPage(item.key, item.page)
        cell?.let { layout.set(item.key, it) }
        layout.save()
        home.changed()
    }

    fun removeAndroidWidget(id: String) {
        val key = androidWidgetKey(id)
        androidWidgets.removeAll { it.id == id }
        layout.remove(key)
        onAndroidWidgetRemoved(id)
        home.changed()
    }

    fun setStackActive(
        stackId: String,
        active: Int,
    ) {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return
        val s = stacks[i]
        if (s.members.isEmpty()) return
        val clamped = active.coerceIn(0, s.members.lastIndex)
        if (s.active == clamped) return
        stacks[i] = s.copy(active = clamped)
        home.changed()
    }

    private fun stackMetrics(members: List<HomeItem>): Pair<Pair<Int, Int>, Boolean> {
        val minW = members.maxOfOrNull { it.minSize.first } ?: 1
        val minH = members.maxOfOrNull { it.minSize.second } ?: 1
        val resizable = members.isEmpty() || members.any { it.resizable }
        return (minW to minH) to resizable
    }

    private fun detachStandalone(item: HomeItem) {
        when (item) {
            is AndroidWidgetItem -> androidWidgets.removeAll { it.id == item.id }
            is Shortcut -> {
                val i = shortcuts.items.indexOfFirst { it.key == item.key }
                if (i >= 0) shortcuts.items[i] = shortcuts.items[i].copy(folder = null, stack = "pending")
            }
            is Folder -> {}
            is WidgetItem, is StackItem -> {}
        }
        layout.remove(item.key)
    }

    fun stackItems(
        target: HomeItem,
        added: HomeItem,
    ): StackItem? {
        if (!canStack(added, target)) return null
        if (target is StackItem) {
            val i = stacks.indexOfFirst { it.id == target.id }
            if (i < 0) return null
            val live = stacks[i]
            if (live.members.any { it.key == added.key }) return null
            detachStandalone(added)
            if (added is Shortcut) {
                val si = shortcuts.items.indexOfFirst { it.key == added.key }
                if (si >= 0) shortcuts.items[si] = shortcuts.items[si].copy(stack = live.id, page = live.page)
            }
            val members = live.members + added
            val (minSize, resizable) = stackMetrics(members)
            val updated = live.copy(members = members, active = members.lastIndex, minSize = minSize, resizable = resizable)
            stacks[i] = updated
            keepStacked(added)
            layout.save()
            home.changed()
            return updated
        }
        val id = "st-" + java.util.UUID.randomUUID().toString().take(8)
        val cell = layout.cell(target.key)
        val page = target.page
        val screenCells = Screen.entries.mapNotNull { s -> layout.cell(target.key, s)?.let { s to it } }
        val screenPages = Screen.entries.mapNotNull { s -> layout.page(target.key, s)?.let { s to it } }
        detachStandalone(target)
        detachStandalone(added)
        for (m in listOf(target, added)) {
            if (m is Shortcut) {
                val si = shortcuts.items.indexOfFirst { it.key == m.key }
                if (si >= 0) shortcuts.items[si] = shortcuts.items[si].copy(stack = id, page = page)
            }
        }
        val members = listOf(target, added)
        val (minSize, resizable) = stackMetrics(members)
        val size = cell?.let { it.w to it.h } ?: target.size ?: added.size
        val stack = StackItem(id, members, active = 1, page = page, size = size, minSize = minSize, resizable = resizable)
        for ((s, p) in screenPages) layout.setPage(stack.key, p, s)
        for ((s, c) in screenCells) layout.set(stack.key, c, s)
        if (screenPages.none { it.first == layout.screen }) layout.setPage(stack.key, page)
        if (cell != null && screenCells.none { it.first == layout.screen }) layout.set(stack.key, cell)
        stacks += stack
        keepStacked(target)
        keepStacked(added)
        layout.save()
        home.changed()
        return stack
    }

    private fun keepStacked(member: HomeItem) {
        if (member !is WidgetItem) return
        temporary.pin(member.key)
        changes.trySend(false)
    }

    fun moveInStack(
        stackId: String,
        from: Int,
        to: Int,
    ) {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return
        val moved = stacks[i].moved(from, to)
        if (moved == stacks[i]) return
        stacks[i] = moved
        home.changed()
    }

    fun addAndroidWidgetToStack(
        stackId: String,
        item: AndroidWidgetItem,
    ): Boolean {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return false
        val s = stacks[i]
        val members = s.members + item.copy(page = s.page)
        val (minSize, resizable) = stackMetrics(members)
        stacks[i] = s.copy(members = members, active = members.lastIndex, minSize = minSize, resizable = resizable)
        home.changed()
        return true
    }

    private fun releaseMemberResources(member: HomeItem) {
        when (member) {
            is AndroidWidgetItem -> onAndroidWidgetRemoved(member.id)
            is WidgetItem -> if (isTerminal(member.spec)) removeWidget(member.spec) else changes.trySend(false)
            is Shortcut, is Folder -> shortcuts.remove(member.key)
            is StackItem -> member.members.forEach(::releaseMemberResources)
        }
    }

    fun removeFromStack(
        stackId: String,
        index: Int,
    ) {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return
        val s = stacks[i]
        if (index !in s.members.indices) return
        val removed = s.members[index]
        val remaining = s.members.filterIndexed { idx, _ -> idx != index }
        releaseMemberResources(removed)
        if (remaining.isEmpty()) {
            stacks.removeAt(i)
            layout.remove(s.key)
        } else {
            val nextActive = if (index < s.activeIndex) s.activeIndex - 1 else s.activeIndex.coerceIn(0, remaining.lastIndex)
            val (minSize, resizable) = stackMetrics(remaining)
            stacks[i] = s.copy(members = remaining, active = nextActive, minSize = minSize, resizable = resizable)
        }
        home.changed()
    }

    fun unstackMember(
        stackId: String,
        index: Int,
    ) {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return
        val s = stacks[i]
        if (index !in s.members.indices) return
        val member = s.members[index]
        val remaining = s.members.filterIndexed { idx, _ -> idx != index }
        val stackCell = layout.cell(s.key)
        if (remaining.isEmpty()) {
            stacks.removeAt(i)
            layout.remove(s.key)
        } else {
            val nextActive = if (index < s.activeIndex) s.activeIndex - 1 else s.activeIndex.coerceIn(0, remaining.lastIndex)
            val (minSize, resizable) = stackMetrics(remaining)
            stacks[i] = s.copy(members = remaining, active = nextActive, minSize = minSize, resizable = resizable)
        }
        when (member) {
            is AndroidWidgetItem -> {
                val restored = member.copy(page = s.page)
                androidWidgets += restored
                layout.setPage(restored.key, s.page)
                if (remaining.isEmpty() && stackCell != null) layout.set(restored.key, stackCell)
            }
            is WidgetItem -> {
                layout.setPage(member.key, s.page)
                if (remaining.isEmpty() && stackCell != null) layout.set(member.key, stackCell)
            }
            is Shortcut -> {
                val si = shortcuts.items.indexOfFirst { it.key == member.key }
                if (si >= 0) shortcuts.items[si] = shortcuts.items[si].copy(stack = null, page = s.page)
                layout.setPage(member.key, s.page)
                if (remaining.isEmpty() && stackCell != null) layout.set(member.key, stackCell.copy(w = 1, h = 1))
            }
            is Folder, is StackItem -> {}
        }
        layout.save()
        home.changed()
    }

    fun removeStack(stackId: String) {
        val i = stacks.indexOfFirst { it.id == stackId }
        if (i < 0) return
        val s = stacks.removeAt(i)
        s.members.forEach(::releaseMemberResources)
        layout.remove(s.key)
        home.changed()
    }

    private fun repage() {
        for (i in specs.indices) {
            val spec = specs[i]
            val page = layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1)
            if (spec.page != page) specs[i] = spec.onPage(page)
        }
    }

    fun placedOnPhone(item: HomeItem) = item !is WidgetItem || layout.page(item.key) != null

    fun moveToFreePage(item: HomeItem): Int {
        val page =
            if (item.isFace && item.page <= FACE_PAGE) {
                newFacePage()
            } else {
                pages.firstOrNull { it > item.page && layout.claim(item, itemsOn(it)) } ?: ((pages.maxOrNull() ?: 1) + 1)
            }
        moveToPage(item, page)
        return page
    }

    fun newFacePage() = minOf(pages.minOrNull() ?: 1, FACE_PAGE + 1) - 1

    fun arrangePages(order: List<Int>) {
        if (!loaded || order.sorted() != pages) return
        val first = order.indexOfFirst { p -> itemsOn(p).any { !it.isFace } }.let { if (it < 0) order.size else it }
        val moves = order.mapIndexed { i, p -> itemsOn(p) to i - first + 1 }
        for ((items, to) in moves) for (item in items) if (item.page != to) moveToPage(item, to)
    }

    fun removePage(page: Int) {
        if (!loaded) return
        for (item in itemsOn(page)) {
            when (item) {
                is WidgetItem -> dropFromHome(item.spec)
                is Shortcut, is Folder -> shortcuts.remove(item.key)
                is AndroidWidgetItem -> {
                    androidWidgets.removeAll { it.id == item.id }
                    onAndroidWidgetRemoved(item.id)
                }
                is StackItem -> {
                    stacks.removeAll { it.id == item.id }
                    item.members.forEach(::releaseMemberResources)
                }
            }
            layout.remove(item.key)
        }
        arrangePages(pages)
    }

    fun moveToPage(
        item: HomeItem,
        page: Int,
        screen: Screen = layout.screen,
    ) {
        when (item) {
            is WidgetItem -> if (screen == layout.screen) placeOnPage(item.key, page) else layout.setPage(item.key, page, screen)
            is Shortcut, is Folder -> shortcuts.move(item.key, page, screen)
            is AndroidWidgetItem -> {
                if (screen == layout.screen) {
                    val i = androidWidgets.indexOfFirst { it.id == item.id }
                    if (i >= 0) androidWidgets[i] = androidWidgets[i].copy(page = page)
                }
                layout.setPage(item.key, page, screen)
            }
            is StackItem -> {
                if (screen == layout.screen) {
                    val i = stacks.indexOfFirst { it.id == item.id }
                    if (i >= 0) stacks[i] = stacks[i].copy(page = page)
                }
                layout.setPage(item.key, page, screen)
            }
        }
    }

    fun placeOnPage(
        fileName: String,
        page: Int,
    ) {
        setPage(fileName, page)
        val i = specs.indexOfFirst { it.file.name == fileName }
        if (i >= 0) specs[i] = specs[i].onPage(page)
    }

    private fun agentWidgetFile(agent: Agent) = "$AGENT_PREFIX${agent.bin}.owl"

    fun isAgentWidget(spec: WidgetSpec) = spec.file.name.startsWith(AGENT_PREFIX)

    private val assetDigests by lazy {
        context.assets.open("widget-digests.txt").bufferedReader().useLines { lines ->
            lines.associate { it.substringAfter(' ') to it.substringBefore(' ') }
        }
    }

    private val bundledFiles by lazy {
        buildMap {
            for ((path, digest) in assetDigests) {
                if (!path.endsWith(".owl")) continue
                val folder = path.substringBeforeLast('/')
                if (folder == "widgets" || folder == "widgets/examples") put(path.substringAfterLast('/'), digest)
            }
            for (name in STOCK_FILES) put(name, assetDigests.getValue("widgets/" + name.removePrefix(".stock-")))
        }
    }

    @WorkerThread
    private fun isVerifiedBundled(spec: WidgetSpec, sources: SourceReads): Boolean {
        val name = spec.file.name
        val expected = bundledFiles[name] ?: return false
        val program = spec.program ?: return false
        if (spec.error != null || checks.hashes[name] != expected) return false
        for ((module, digest) in program.dependencies) {
            if (!module.startsWith("${LauncherModules.FOLDER}/")) return false
            if (assetDigests["$MODULE_ASSETS/${module.substringAfter('/')}.owl"] != digest) return false
        }
        return sourceReadResult { sources.source(spec.file).digest == expected }.getOrDefault(false)
    }

    fun isOwnWidget(spec: WidgetSpec): Boolean {
        val name = spec.file.name
        return name !in bundledFiles && !isAgentWidget(spec) && !name.startsWith(TERMINAL_PREFIX) && !name.startsWith(Shared.FILE_PREFIX) &&
            markets.none { it.installedFrom(name) }
    }

    @WorkerThread
    fun write(
        name: String,
        bytes: ByteArray,
    ) {
        writeWidget(dir, name, bytes)
        changes.trySend(true)
    }

    fun hasAgentWidget(agent: Agent) = specs.any { it.file.name == agentWidgetFile(agent) }

    suspend fun addAgentWidget(
        agent: Agent,
        page: Int,
    ) = withContext(Dispatchers.IO) {
        val name = agentWidgetFile(agent)
        setPage(name, page)
        write(name, agentWidget(agent).toByteArray())
    }

    suspend fun addTerminalWidget(page: Int) =
        withContext(Dispatchers.IO) {
            val name = TERMINAL_PREFIX + System.currentTimeMillis().toString(36) + ".owl"
            setPage(name, page)
            write(name, context.assets.open("widgets/$TERMINAL_ASSET").use { it.readBytes() })
        }

    fun sharedWidgetIsSame(shared: Shared): Boolean? = File(dir, shared.fileName).takeIf { it.exists() }?.let { it.readText() == shared.text }

    suspend fun addSharedWidget(
        shared: Shared,
        page: Int,
    ) = withContext(Dispatchers.IO) {
        val name = shared.fileName
        if (!File(dir, name).exists()) setPage(name, if (OwlKind.of(shared.text) == OwlKind.Face) newFacePage() else page)
        val id = identity.resolve(name)
        shared.program?.let { permissions.approveInstall(id, WidgetOrigin.SHARED, RequestedAccess.from(it)) }
        installDependenciesWhenLoaded(name)
        write(name, shared.text.toByteArray())
    }

    fun approveMarketInstall(files: Map<String, ByteArray>) {
        for ((name, raw) in files) {
            val program = runCatching { Compiler.compile(String(raw)) }.getOrNull() ?: continue
            permissions.approveInstall(identity.resolve(name), WidgetOrigin.STORE, RequestedAccess.from(program))
        }
    }

    suspend fun saveForReview(shared: Shared): String =
        withContext(Dispatchers.IO) {
            File(dir, ".review").apply { mkdirs() }.resolve(shared.fileName).writeText(shared.forReview)
            ".review/${shared.fileName}"
        }

    class Placement(
        val layoutPage: Int?,
        val specPage: Int?,
    )

    fun placementOf(fileName: String) = Placement(layout.page(fileName), specFor(fileName)?.page)

    fun restorePlacement(
        fileName: String,
        was: Placement,
    ) {
        was.layoutPage?.let { layout.setPage(fileName, it) } ?: layout.forgetPage(fileName)
        was.specPage?.let { page ->
            val i = specs.indexOfFirst { it.file.name == fileName }
            if (i >= 0) specs[i] = specs[i].onPage(page)
        }
    }

    fun showTemporarily(
        spec: WidgetSpec,
        duration: TemporaryDuration,
    ): Boolean {
        if (!canBeTemporary(spec)) return false
        val name = spec.file.name
        if (!temporary.show(name, duration)) return false
        if (layout.page(name, Screen.MAIN) != null) layout.remove(name)
        changes.trySend(false)
        scheduleExpiry()
        return true
    }

    fun canBeTemporary(spec: WidgetSpec): Boolean = spec.kind == OwlKind.Widget && spec.program != null && !isTerminal(spec)

    fun pinTemporary(
        spec: WidgetSpec,
        page: Int = activePage,
    ): Boolean {
        val name = spec.file.name
        if (!temporary.shown(name) || !temporary.pin(name)) return false
        placeOnPage(name, page)
        changes.trySend(false)
        return true
    }

    fun dismissTemporary(spec: WidgetSpec) {
        if (!temporary.dismiss(spec.file.name)) return
        changes.trySend(false)
        scheduleExpiry()
    }

    fun temporaryItems(): List<WidgetItem> = specs.filter { it.kind == OwlKind.Widget && isShownTemporary(it) }.map(::WidgetItem)

    private fun finishTemporary(
        name: String,
        token: String,
    ) {
        if (!temporary.finish(name, token)) return
        changes.trySend(false)
        scheduleExpiry()
    }

    private var expiry: Job? = null

    private fun reconcileTemporary() {
        if (temporary.reconcile().isNotEmpty()) changes.trySend(false)
        scheduleExpiry()
    }

    private fun scheduleExpiry() {
        expiry?.cancel()
        expiry = null
        if (!visible) return
        val due = temporary.nextDeadline() ?: return
        expiry =
            scope.launch {
                delay((due - SystemClock.elapsedRealtime()).coerceAtLeast(1))
                reconcileTemporary()
            }
    }

    fun removeWidget(spec: WidgetSpec) {
        val trash = File(dir, ".removed").apply { mkdirs() }
        spec.file.renameTo(File(trash, spec.file.name))
        instances.remove(spec.file.name)?.let(stateFiles::stop)
        if (spec.kind == OwlKind.App) dropAppTasks(setOf(spec.file.name))
        if (openScreen == spec.file.name) openScreen = null
        if (quickView == spec.file.name) quickView = null
        shortcuts.removeOwl(spec)
        specs.remove(spec)
        forgetFile(spec.file.name)
        stateFiles.discard(spec.id)
        permissions.remove(spec.id)
        storage.removeNamespace(spec.id)
        connections.forgetWidget(spec.id)
        publishedNotifications.forgetProducer(NotifyProducerKind.WIDGET, spec.id)
        identity.remove(spec.id)
    }

    suspend fun renameWidget(
        spec: WidgetSpec,
        to: String,
    ): Boolean {
        if (!to.endsWith(".owl") || to.startsWith(".") || '/' in to || to == spec.file.name) return false
        val target = File(dir, to)
        val moved =
            withContext(Dispatchers.IO) {
                if (target.exists()) return@withContext false
                identity.begin(spec.id, to)
                if (spec.file.renameTo(target)) {
                    true
                } else {
                    identity.cancel()
                    false
                }
            }
        if (!moved) return false
        changes.trySend(false)
        return true
    }

    private fun applyIdentity(
        outcome: WidgetIdentity.Outcome,
        listing: Set<String>,
    ) {
        val stores: List<FileKeyed> = listOf(layout, shortcuts, power, temporary, recovery.startup) + markets
        outcome.orphaned.forEach {
            connections.forgetWidget(it.id)
            publishedNotifications.forgetProducer(NotifyProducerKind.WIDGET, it.id)
        }
        identity.applyOutcome(outcome, stores, ::forgetFile)
        if (listing.isNotEmpty()) {
            power.retain(listing)
            recovery.startup.retain(listing)
        }
    }

    /** Android keeps the Recents card of an app in the background until it's opened again. */
    private fun dropAppTasks(names: Set<String>) {
        val hidden = names.filter { (ownWindows[it] ?: 0) == 0 }
        if (hidden.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                for (task in context.getSystemService(android.app.ActivityManager::class.java).appTasks) {
                    val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: continue
                    // The task may have gone since it was listed.
                    if (data.scheme == "owl" && data.schemeSpecificPart in hidden) runCatching { task.finishAndRemoveTask() }
                }
            }
        }
    }

    fun usage(spec: WidgetSpec): WidgetUsage? = instances[spec.file.name]?.usage

    fun diagnostics(): WidgetDiagnosticsSnapshot {
        val entries =
            instances.entries.map { (name, inst) ->
                val u = inst.usage
                WidgetWorkEntry(
                    name = name,
                    refreshes = u.refreshes,
                    refreshNanos = u.refreshNanos,
                    triggerRuns = u.triggerRuns,
                    triggerNanos = u.triggerNanos,
                    frameRuns = u.frameRuns,
                    frameNanos = u.frameNanos,
                    guestRuns = u.guestRuns,
                    heldRuns = u.heldRuns,
                    evaluations = if (EvalCounts.enabled) inst.evaluations else 0L,
                    animated = inst.program.animated,
                )
            }
        return WidgetDiagnosticsSnapshot(
            schedulerWakeups = dueTimer.wakeups,
            schedulerWaiting = dueTimer.waiting,
            loadedWidgets = entries.size,
            pausedWidgets = power.paused.size,
            animatedWidgets = entries.count { it.animated },
            evaluationsEnabled = EvalCounts.enabled,
            powerChoice = power.choice,
            sharedSources = services.sharingStats.snapshot(),
            widgets = entries,
            sourceDigests = instances.mapValues { it.value.program.sourceDigest },
        )
    }

    fun setRefreshesPaused(
        spec: WidgetSpec,
        on: Boolean,
    ) = power.setPaused(spec.file.name, on)

    private fun forgetFile(fileName: String) {
        power.forget(fileName)
        layout.remove(fileName)
        temporary.remove(fileName)
        stateFiles.forget(fileName)
        recovery.startup.release(fileName)
        checks.forget(fileName)
        previews.forget(fileName)
    }

    fun itemsOn(page: Int): List<HomeItem> = itemsByPage[page].orEmpty()

    fun itemsByPageOn(screen: Screen): Map<Int, List<HomeItem>> {
        if (screen == layout.screen) return itemsByPage
        val stacked = stackedWidgetNames()
        val widgets = specs.filter { onHome(it) && it.file.name !in stacked }.map { spec -> WidgetItem(spec.onPage(layout.pageOn(spec.file.name, spec.program?.page ?: if (spec.isFace) FACE_PAGE else 1, screen))) }
        return (widgets + shortcuts.onGrid(screen) + androidWidgetsOn(screen) + stacksOn(screen)).groupBy { it.page }
    }

    private val itemsByPage by derivedStateOf {
        val stacked = stackedWidgetNames()
        (specs.filter { onHome(it) && it.file.name !in stacked }.map(::WidgetItem) + shortcuts.onGrid() + androidWidgetsOn() + stacksOn()).groupBy { it.page }
    }

    private val pageList by derivedStateOf(structuralEqualityPolicy()) {
        itemsByPage.keys.sorted().ifEmpty { listOf(1) }
    }

    val pages: List<Int> get() = pageList

    fun instance(spec: WidgetSpec): WidgetInstance? = instances[spec.file.name]?.takeIf { it.program === spec.program }

    fun wallpapers(): List<WidgetSpec> = specs.filter { it.kind == OwlKind.Wallpaper && it.program != null }

    fun screensavers(): List<WidgetSpec> = specs.filter { it.kind in SCREENSAVER_KINDS && it.program != null && !waitsForLinux(it) }.sortedBy { it.kind != OwlKind.Wallpaper }

    class Wallpaper(
        val file: String,
        val stamp: Long,
        val instance: WidgetInstance,
    )

    fun wallpaperEdits(): Flow<Any> = snapshotFlow { specs.filter { it.kind == OwlKind.Wallpaper }.map { it.file.name to it.stamp } }

    @MainThread
    suspend fun newWallpaper(
        name: String,
        current: Wallpaper?,
        shown: () -> Boolean,
    ): Wallpaper? {
        val file = File(dir, name)
        val stamp = withContext(Dispatchers.IO) { file.lastModified() }
        if (current != null && current.file == file.name && current.stamp == stamp) return null
        val program =
            withContext(Dispatchers.IO) { runCatching { Compiler.compile(file.readText()) } }
                .onFailure { Log.w("widgets", "can't show the wallpaper ${file.name}", it) }
                .getOrNull()
        if (program?.kind != OwlKind.Wallpaper) return null
        val inst = WidgetInstance(program, services, { checks.error(file, it, append = true) }, linux = { linux })
        inst.start(scope, dueTimer, active = shown, refreshing = shown)
        return Wallpaper(file.name, stamp, inst)
    }

    fun tap(spec: WidgetSpec) {
        instance(spec)?.tap()
    }

    fun health(spec: WidgetSpec): WidgetHealth =
        when {
            spec.error != null -> if (spec.program != null) WidgetHealth.STALE else WidgetHealth.BROKEN
            recovery.startup.isQuarantined(spec.file.name) -> WidgetHealth.QUARANTINED
            else -> WidgetHealth.RUNNING
        }

    private val persistenceFences = HashMap<String, PersistenceFence>()
    private val coldReloads = HashSet<String>()
    val reloadReasons = mutableStateMapOf<String, String>()

    fun coldReload(spec: WidgetSpec) = coldReload(spec.file.name)

    fun coldReload(name: String) {
        coldReloads += name
        changes.trySend(false)
    }

    fun retry(spec: WidgetSpec) {
        retrying += spec.file.name
        changes.trySend(false)
    }

    fun restore(spec: WidgetSpec) {
        val seen = checks.hashes[spec.file.name] ?: return
        scope.launch { restoreAndVerify(spec, seen) }
    }

    @MainThread
    suspend fun restoreAndVerify(spec: WidgetSpec): Boolean {
        val seen = checks.hashes[spec.file.name] ?: return false
        return restoreAndVerify(spec, seen)
    }

    @MainThread
    private suspend fun restoreAndVerify(spec: WidgetSpec, seen: String): Boolean {
        val name = spec.file.name
        val checkedLanguage = language
        val revision = restoreCompatibleRevision(
            recovery.revisions, spec.id, spec.file, seen, compilerIdentity,
            compatible = { wanted ->
                val check = CompatibilityChecker.check(listOf(CompatibilityTarget(name, wanted)), LauncherModules.inFolder(componentsDir), checkedLanguage)
                if (!check.ok) {
                    val fail = check.failures.firstOrNull()
                    val msg = listOfNotNull(fail?.message, fail?.repair?.let { "repair: $it" }).joinToString("\n")
                    if (msg.isNotEmpty()) checks.error(spec.file, msg)
                }
                check.ok
            },
            stillCurrent = {
                withContext(Dispatchers.Main.immediate) {
                    specFor(name)?.id == spec.id && checks.hashes[name] == seen && language == checkedLanguage
                }
            },
            onFailure = { Log.w("widgets", "can't restore $name", it) },
        ) ?: return false
        if (specFor(name)?.id != spec.id) return false
        retry(spec)
        val compiled = awaitRestoredCompilation(spec.id, revision.digest, snapshotFlow {
            val current = specFor(name)
            RevisionCompilation(current?.id, current?.program?.rootSourceSha256, current?.error != null)
        })
        return compiled && withContext(Dispatchers.IO) {
            runCatching { recovery.revisions.isRestored(spec.id, spec.file, revision) }.getOrDefault(false)
        } &&
            specFor(name)?.let { it.id == spec.id && it.error == null && it.program?.rootSourceSha256 == revision.digest } == true
    }

    fun stepSource(
        spec: WidgetSpec,
        delta: Int,
    ) {
        scope.launch(Dispatchers.IO) { recovery.revisions.step(spec.id, spec.file, delta) }
    }

    fun disable(spec: WidgetSpec) {
        recovery.startup.quarantine(spec.file.name)
        changes.trySend(false)
    }

    fun tryOnce(spec: WidgetSpec) {
        recovery.startup.trial(spec.file.name)
        changes.trySend(false)
        scope.launch {
            delay(SETTLE_MS)
            recovery.startup.clear()
        }
    }

    private val changes = Channel<Boolean>(Channel.CONFLATED)

    private var language = textsLanguage()
    val currentLanguage: String get() = language

    fun start() {
        runtime.memory.registerPool(
            object : MemoryPool {
                override val id = "live-widgets"
                override val role = PoolRole.LIVE
                override val accuracy = AccountingAccuracy.ESTIMATED
                override val stage = ReclaimStage.NONE

                override fun bytes(): Long = instances.size * ESTIMATED_INSTANCE_BYTES

                override fun entries(): Int = instances.size

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long = 0L
            },
        )
        runtime.memory.registerPool(
            object : MemoryPool {
                override val id = "owl-compile-cache"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.ESTIMATED
                override val stage = ReclaimStage.STAGE_2_COLD_ARTIFACTS

                override fun bytes(): Long = compileCache.usedBytes()

                override fun entries(): Int = compileCache.entryCount()

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long = compileCache.evictTo(if (aggressive) 0L else targetBytes)
            },
        )
        scope.launch {
            withContext(Dispatchers.IO) {
                transactions.recover().problems.forEach { Log.w("widgets", it) }
                dir.mkdirs()
                launcherModulesDir.mkdirs()
                checks.dir.mkdirs()
                // Requests from before this start have been given up on: owl-send waits a few seconds at most.
                // The guest can write here: a link in the inbox's place must not take what it points to with it.
                runCatching { LauncherData.deleteTree(inboxDir) }
                inboxDir.mkdirs()
                sources.load()
                markets.forEach { it.load() }
            }
            // owl-check asks for a new preview by writing the file's hash to <file>.want, and takes the preview that's there once that's gone.
            DirectoryWatcher.shared.watch(checks.dir, FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) { _, path ->
                if (path != null && path.endsWith(".themes") && BuildConfig.DEBUG) {
                    val file = File(checks.dir, path)
                    val screens = runCatching { file.readLines() }.getOrDefault(emptyList()).map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
                    file.delete()
                    scope.launch { previews.themes(path.removeSuffix(".themes"), screens) }
                    return@watch
                }
                if (path == null || !path.endsWith(".want")) return@watch
                val want = File(checks.dir, path)
                val hash = runCatching { want.readText().trim() }.getOrNull()
                val name = path.removeSuffix(".want")
                scope.launch {
                    home.settle()
                    if (hash != null && checks.hashes[name] == hash) previews.renew(name, hash)
                    withContext(Dispatchers.IO) { want.delete() }
                }
            }
            launch { previews.drawQueued() }
            DirectoryWatcher.shared.watch(inboxDir, FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO) { _, path ->
                if (path != null && path.endsWith(".req")) scope.launch { receive(path.removeSuffix(".req")) }
            }
            for (sources in listOf(dir, componentsDir, launcherModulesDir)) {
                DirectoryWatcher.shared.watch(sources, SOURCE_CHANGES) { _, path ->
                    if (path != null && path.endsWith(".owl")) changes.trySend(true)
                }
            }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.MAIN).values.toList()) }
            }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.UNFOLDED_COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.UNFOLDED).values.toList(), Screen.UNFOLDED) }
            }
            launch {
                snapshotFlow { loaded }.first { it }
                snapshotFlow { runtime.style.style[Style.LANDSCAPE_COLUMNS] }.collect { layout.regrid(it, itemsByPageOn(Screen.LANDSCAPE).values.toList(), Screen.LANDSCAPE) }
            }
            launch { AppLanguage.language.drop(1).collect { changes.trySend(false) } }
            services.attachPublishedNotifications(publishedNotifications, connections)
            launch {
                connections.changes.collect { eventBroker.onConnectionsChanged() }
            }
            launch {
                permissions.changes.collect { change ->
                    eventBroker.onPermissionsChanged()
                    val spec = specs.firstOrNull { it.id == change.widgetId } ?: return@collect
                    instances[spec.file.name]?.revoke(change.revoked)
                    if (change.revoked.any { it == WidgetPermission.GUEST || it == WidgetPermission.NETWORK } || change.granted.isNotEmpty()) {
                        instances.remove(spec.file.name)?.let(stateFiles::stop)
                        changes.trySend(false)
                    }
                }
            }
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) {
                        if (textsLanguage() != language) changes.trySend(false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            changes.trySend(false)
            var previewCatalog: Set<String>? = null
            for (written in changes) {
                // Editors write in several steps (truncate, write, rename); let them finish.
                if (written) delay(200)
                changes.tryReceive()
                restoreBlocked.first { !it }
                val restored = restoreToFollow.getAndSet(false)
                val wasLoaded = loaded
                val (files, outcome, resolvedExisting) = withContext(Dispatchers.IO) {
                    val before = if (wasLoaded) emptyList() else identity.records()
                    val files = widgetFiles()
                    val result = identity.reconcile(files.mapTo(HashSet()) { it.name })
                    val existing = when {
                        wasLoaded -> emptySet()
                        before.isEmpty() -> identity.records().filter { it.orphanedAt == null }.mapTo(HashSet()) { it.id }
                        else -> before.filter { it.orphanedAt == null }.mapTo(HashSet()) { it.id }
                    }
                    Triple(files, result, existing)
                }
                val listing = files.mapTo(HashSet()) { it.name }
                home.holdingSaves { applyIdentity(outcome, listing) }
                val passContext = currentCoroutineContext()
                val sources = SourceReads(checkActive = { passContext.ensureActive() })
                suspend fun reloadAll() {
                    if (!loaded) reload(withContext(Dispatchers.IO) { files.filter { !isApp(it, sources) } }, sources, complete = false, existingBeforeMigration = resolvedExisting)
                    reload(files, sources, existingBeforeMigration = resolvedExisting)
                }
                if (restored) home.followRestore(::reloadAll) else reloadAll()
                if (restored || previewCatalog != listing) {
                    val protected = listing + previews.busyNames()
                    withContext(Dispatchers.IO) {
                        runCatching { removeObsoletePreviews(dir, previewDir, protected) }
                            .onFailure { Log.w("widgets", "could not clean old previews", it) }
                    }
                    previewCatalog = listing
                }
                if (outcome.renames.isNotEmpty() || outcome.orphaned.isNotEmpty()) home.changed()
            }
        }
    }

    private suspend fun offerNew(parsed: List<WidgetSpec>) {
        val unoffered = withContext(Dispatchers.IO) { identity.unoffered() }
        val arrived = parsed.filter { it.file.name in unoffered }
        if (arrived.isEmpty()) return
        for (spec in arrived) {
            val name = spec.file.name
            if (isHomeKind(spec) && !referenced(name) && !temporary.has(name)) layout.setPage(name, spec.page)
        }
        withContext(Dispatchers.IO) { identity.markOffered(arrived.mapTo(HashSet()) { it.file.name }) }
    }

    private fun widgetFiles() = dir.listFiles { f -> isWidgetFile(f) }.orEmpty().sortedBy { it.name }

    @WorkerThread
    private fun isApp(
        file: File,
        sources: SourceReads,
    ) = sourceReadResult { OwlKind.of(sources.source(file).text) == OwlKind.App }.getOrDefault(false)

    private val unsized = HashSet<String>()

    private fun moduleResolver(sources: SourceReads) =
        LauncherModules.inPreparedFolder(componentsDir) { file -> sources.source(file).prepared }

    @WorkerThread
    private fun checkLauncherModules(
        modules: LauncherModules,
        sources: SourceReads,
        lib: String,
    ) {
        val stock = File(componentsDir, LauncherModules.STOCK_FOLDER).listFiles { f -> f.extension == "owl" }.orEmpty()
        for (name in stock.map { it.name }) {
            val own = File(launcherModulesDir, name)
            if (!own.isFile) {
                checks.error(own, null)
                continue
            }
            val module = "${LauncherModules.FOLDER}/${name.removeSuffix(".owl")}"
            modules.resolve(module)
            val problem = modules.rejections[module]
            checks.error(own, problem)
            checks.result(own, sources.source(own).digest, if (problem == null) "ok" else "error", lib = lib)
        }
    }

    private fun libDigest(sources: SourceReads): String {
        if (!componentsDir.isDirectory) return "none"
        val files =
            componentsDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".owl") }
                .sortedBy { it.relativeTo(componentsDir).invariantSeparatorsPath }
                .toList()
        if (files.isEmpty()) return "none"
        val summary =
            buildString {
                for (f in files) {
                    val rel = f.relativeTo(componentsDir).invariantSeparatorsPath
                    val hash = sources.source(f).digest
                    append(rel).append(':').append(hash).append('\n')
                }
            }
        return sha256Hex(summary.toByteArray())
    }

    private fun dependenciesUnchanged(
        deps: Map<String, String>,
        resolver: ModuleResolver,
    ): Boolean {
        for ((name, digest) in deps) {
            val resolved = resolver.resolve(name) ?: return false
            if (resolved.digest != digest) return false
        }
        return true
    }

    private suspend fun reload(
        files: List<File>,
        sources: SourceReads,
        complete: Boolean = true,
        existingBeforeMigration: Set<String> = emptySet(),
    ) {
        val relanguaged = textsLanguage() != language
        language = textsLanguage()
        val old = specs.associateBy { it.file.name }
        val forced = retrying.toSet()
        retrying.clear()
        var libChanged = false
        val running = instances.mapValues { it.value.program }
        val linuxNow = linux
        val compiled =
            withContext(Dispatchers.IO) {
                stateFiles.settled()
                val resolver = moduleResolver(sources)
                val currentLibDigest = libDigest(sources)
                libChanged = currentLibDigest != lastLibDigest
                lastLibDigest = currentLibDigest
                checks.libDigest = currentLibDigest
                val checkedPrograms = HashMap<String, Program>()
                if (complete && (!loaded || libChanged)) {
                    checkLauncherModules(resolver, sources, currentLibDigest)
                    compatibility.checkDirectory(
                        dir, componentsDir, language, compilerIdentity,
                        sources = sources,
                        resolver = resolver,
                        prepared = if (relanguaged) emptyMap() else old.values.successfulPrograms(),
                        cache = compileCache,
                        onCompiled = { name, program -> checkedPrograms[name] = program },
                    )
                }
                files.mapCompiling { f ->
                        val id = identity.resolve(f.name)
                        val prev = old[f.name]
                        val depsOk = if (prev?.program != null) dependenciesUnchanged(prev.program.dependencies, resolver) else !libChanged
                        val spec =
                            prev?.takeIf { !relanguaged && it.id == id && it.stamp == f.lastModified() && f.name !in forced && depsOk }
                                ?: compile(f, prev, sources, resolver, currentLibDigest, checkedPrograms[f.name])
                        val starts = spec.program?.takeIf { running[f.name] !== it && (linuxNow || !it.needsLinux) }
                        spec to starts?.let { stateFiles.kept(it, services, spec.id) }
                }
            }
        val parsed = compiled.map { it.first }
        val kept = compiled.mapNotNull { (spec, k) -> k?.let { spec.file.name to it } }.toMap()
        temporary.reconcile()
        offerNew(parsed)
        unsized.retainAll(parsed.mapTo(HashSet()) { it.file.name })
        for (spec in parsed) {
            val name = spec.file.name
            if (spec.program == null) {
                if (old[name] == null && Screen.entries.none { layout.cell(name, it) != null }) unsized += name
            } else if (unsized.remove(name) && spec.size != null) {
                for (screen in Screen.entries) layout.clearCell(name, screen)
            }
        }
        val changed = parsed.filter { old[it.file.name] !== it }.map { it.file.name }
        if (complete && loaded && !libChanged && (changed.isNotEmpty() || parsed.size != old.size)) {
            withContext(Dispatchers.IO) {
                compatibility.checkDirectory(dir, componentsDir, language, compilerIdentity, sources = sources, prepared = parsed.successfulPrograms())
            }
        }
        if (complete) {
            val verifiedBundled = withContext(Dispatchers.IO) {
                parsed.filter { isVerifiedBundled(it, sources) }.mapTo(HashSet()) { it.file.name }
            }
            permissions.sync(
                parsed.mapNotNull { s -> s.program?.let { s.id to (s.file.name to RequestedAccess.from(it)) } }.toMap(),
                verifiedBundled,
                existingBeforeMigration,
                verifiedBundled = verifiedBundled,
            )
        }
        runtime.looks.retainOwlIcons(parsed)
        namedSpecs.replace(parsed.sortedWith(compareBy({ it.page }, { it.order }, { it.file.name })))
        val previous = HashMap(instances)
        for (spec in parsed) {
            val program = spec.program ?: continue
            if (program.needsLinux && !linux) continue
            val name = spec.file.name
            val lease =
                when (val standing = if (isHomeKind(spec)) standingOf(spec) else TemporaryTiles.Standing.Permanent) {
                    is TemporaryTiles.Standing.Shown -> standing.token
                    TemporaryTiles.Standing.Hidden, TemporaryTiles.Standing.Unknown -> continue
                    TemporaryTiles.Standing.Permanent -> null
                }
            val frozen = spec.error != null || recovery.startup.isQuarantined(name)
            val cold = coldReloads.remove(name)
            val prev = previous.remove(name)
            if (prev?.program === program && prev.frozen == frozen && prev.lease == lease && !cold) continue
            if (prev != null) instances.remove(name)
            val plan =
                if (prev != null && !frozen && prev.lease == lease) {
                    planHotReload(prev, program, spec.id, cold = cold)
                } else {
                    null
                }
            val fence = persistenceFences.getOrPut(spec.id) { PersistenceFence() }
            if (plan !is HotReloadPlan.Hot) prev?.let(stateFiles::stop)
            val gen = fence.advance()
            val current = { specFor(name) ?: spec }
            val inst =
                WidgetInstance(
                    program,
                    ScopedServices(spec.id, services, permissions, storage) { foregroundOf(name) },
                    { message ->
                        recovery.startup.faulted(name)
                        checks.error(spec.file, message, append = true)
                    },
                    stateFiles.saved(spec.id),
                    stateFiles.sealed(spec.id),
                    onScreen = { open ->
                        when {
                            program.kind == OwlKind.App -> if (!open) appCloses.tryEmit(name)
                            program.kind == OwlKind.Panel -> if (!open) panelCloses.tryEmit(name)
                            open -> openScreen = name
                            openScreen == name -> openScreen = null
                        }
                    },
                    linux = { linux },
                    look = { lookOf(name) },
                    foreground = { foregroundOf(name) },
                    onRetract = { message -> checks.retract(spec.file, message) },
                    ceilings = { power.ceilings(runtime.powerState.state.value.savingFrames) },
                    priority = { priorityOf(name) },
                    preloadOnly = {
                        val tile = current()
                        !previews.showing(name) && !foregroundOf(name) && onHome(tile) &&
                            power.preloadOnly(stackPageOf(name) ?: tile.page, visiblePages)
                    },
                    decoded = decoded,
                    imageDecoder = imageDecoder,
                    resources = runtime.resources,
                    owner = runtime.resources.owner(spec.id),
                    lease = lease,
                    onTemporaryDone = { lease?.let { finishTemporary(name, it) } },
                    persistenceFence = fence,
                    persistenceGen = gen,
                    eventAccepting = { isLive(current()) && name !in power.paused },
                    onStop = { eventBroker.unregister(spec.id) },
                    pickedDir = stateFiles.picked(name),
                    kept = kept[name],
                    writer = stateFiles.writer,
                )
            if (plan is HotReloadPlan.Hot && prev != null) {
                inst.commitHotReload(prev, plan) { oldInst, newInst -> runtime.terminals.transferFocus(oldInst, newInst) }
                stateFiles.stop(prev)
                reloadReasons[name] = plan.reason
            } else {
                prev?.let(inst::adopt)
                reloadReasons[name] = plan?.reason ?: if (frozen) "frozen" else "fresh"
            }
            instances[name] = inst
            eventBroker.register(inst)
            if (frozen) {
                inst.freeze()
                continue
            }
            inst.start(
                scope,
                dueTimer,
                active = { isLive(current()) },
                refreshing = {
                    isLive(current()) && name !in power.paused &&
                        (foregroundOf(name) || previews.showing(name) || stackOf(name)?.hides(name) != true)
                },
            )
        }
        previous.keys.forEach(instances::remove)
        if (openScreen?.let { instances[it]?.program?.screen } == null) openScreen = null
        if (quickView?.let { name -> specFor(name)?.takeIf { canQuickView(it) && onActivePage(it) } } == null) quickView = null
        previous.values.forEach(stateFiles::stop)
        dropAppTasks(previous.filterValues { it.program.kind == OwlKind.App }.keys.toSet())
        if (allLoaded) changed.forEach(previews::request)
        if (!loaded) {
            loaded = true
            val first = pages.firstOrNull { p -> itemsOn(p).any { !it.isFace } }
            if (first != null && first != 1) arrangePages(pages)
        }
        if (!complete) return
        if (!allLoaded) {
            allLoaded = true
            home.loaded()
            scope.launch {
                delay(SETTLE_MS)
                recovery.startup.clear()
            }
        }
        dependencies.check(parsed)
    }

    /**
     * Answers an `owl-send` request: lines of the widget's file name, the
     * command (set or refresh), and for set the state's name, then its value
     * to the end. The answer, `ok` or `error: ...`, goes to <id>.done.
     */
    private suspend fun receive(id: String) {
        val request = File(inboxDir, "$id.req")
        val text = withContext(Dispatchers.IO) { runCatching { request.readText() }.getOrNull().also { request.delete() } } ?: return
        val parts = text.split("\n", limit = 4)
        val name = parts[0]
        val spec = specFor(name)
        val inst = spec?.let(::instance)
        val reply =
            when {
                spec == null -> "error: the launcher hasn't loaded it"
                spec.program == null -> "error: it doesn't compile; run owl-check $name"
                inst == null -> "error: it isn't running" + if (waitsForLinux(spec)) ", because it needs Linux" else ""
                parts.getOrNull(1) == "refresh" -> "ok".also { inst.refreshNow() }
                parts.getOrNull(1) == "set" -> inst.setState(parts.getOrNull(2).orEmpty(), Json.parseOrText(parts.getOrNull(3).orEmpty()))?.let { "error: $it" } ?: "ok"
                else -> "error: unknown command '${parts.getOrNull(1).orEmpty()}'"
            }
        withContext(Dispatchers.IO) {
            runCatching { AtomicFiles.write(File(inboxDir, "$id.done"), (reply + "\n").toByteArray()) }
        }
    }

    var loaded by mutableStateOf(false)
        private set

    var allLoaded by mutableStateOf(false)
        private set

    private fun foregroundOf(name: String) = (ownWindows[name] ?: 0) > 0 || openScreen == name || quickView == name || name in shownPanels

    private fun priorityOf(name: String): WorkPriority {
        val spec = specFor(name) ?: return WorkPriority.DEFERRABLE
        val page = stackPageOf(name) ?: spec.page
        val onView = !onHome(spec) || page in visiblePages
        return when {
            foregroundOf(name) -> WorkPriority.INTERACTIVE
            isLive(spec) && onView -> WorkPriority.NEARBY
            else -> WorkPriority.DEFERRABLE
        }
    }

    private fun isLive(spec: WidgetSpec): Boolean {
        if (!missing[spec.file.name].isNullOrEmpty()) return false
        if (previews.showing(spec.file.name)) return true
        if ((ownWindows[spec.file.name] ?: 0) > 0) return true
        if (spec.kind == OwlKind.Keybar) return keybarShown > 0
        if (!visible) return false
        if (spec.kind == OwlKind.Strip) return LauncherStyle.recentApps && stripSpec()?.file?.name == spec.file.name
        if (spec.file.name == openScreen || spec.file.name == quickView) return true
        if (spec.kind == OwlKind.Panel) return spec.file.name in shownPanels || spec.file.name in gesturePanels()
        if (isHomeKind(spec) && standingOf(spec) !is TemporaryTiles.Standing.Permanent) return isShownTemporary(spec)
        if (!onHome(spec)) return false
        val pages = pages
        val here = pages.indexOf(activePage)
        val there = pages.indexOf(stackPageOf(spec.file.name) ?: spec.page)
        return here < 0 || there < 0 || kotlin.math.abs(here - there) <= 1
    }

    private fun Collection<WidgetSpec>.successfulPrograms(): Map<String, Program> =
        mapNotNull { spec -> spec.program?.takeIf { spec.error == null }?.let { spec.file.name to it } }.toMap()

    private fun compile(
        file: File,
        previous: WidgetSpec?,
        sources: SourceReads,
        resolver: ModuleResolver = moduleResolver(sources),
        lib: String = lastLibDigest,
        checked: Program? = null,
    ): WidgetSpec {
        val id = identity.resolve(file.name)
        val source = sourceReadResult { sources.source(file) }.getOrElse { return broken(file, id, previous, file.lastModified(), it.message ?: "can't read", "", lib = lib) }
        val stamp = source.stamp
        val text = source.text
        val hash = source.digest
        checks.hashes[file.name] = hash
        val isCancelled = compileRevisions.begin(file.name, hash)
        return try {
            val p = checked?.takeIf {
                it.rootSourceSha256 == hash && it.compilationLanguage == language && it.compilationCompiler == Compiler.IDENTITY &&
                    dependenciesUnchanged(it.dependencies, resolver)
            } ?: compileCache.compile(text, language, resolver, isCancelled)
            if (!compileRevisions.isCurrent(file.name, hash)) {
                return previous ?: WidgetSpec(file, id, file.nameWithoutExtension, layout.pageOn(file.name, OwlKind.of(text).let { if (it == OwlKind.Face) FACE_PAGE else 1 }), 999, null, null, null, 1 to 1, stamp, OwlKind.of(text))
            }
            checks.error(file, null)
            runCatching { recovery.revisions.record(id, source.prepared, compilerIdentity) }
                .onFailure { checks.error(file, "warning: this version was not kept as a revision: ${it.message}", append = true) }
            // Advice, after the clear and before the check result, so owl-check prints it with the rest.
            for (w in p.warnings + limits.warnings(p)) checks.error(file, "warning: $w", append = true)
            checks.result(file, hash, "ok", lib = lib)
            WidgetSpec(file, id, p.name, layout.pageOn(file.name, p.page), p.order, p, null, p.size, p.minSize, stamp, p.kind)
        } catch (_: CompileCancelledException) {
            previous ?: WidgetSpec(file, id, file.nameWithoutExtension, layout.pageOn(file.name, OwlKind.of(text).let { if (it == OwlKind.Face) FACE_PAGE else 1 }), 999, null, null, null, 1 to 1, stamp, OwlKind.of(text))
        } catch (e: CompileError) {
            val check = CompatibilityChecker.check(listOf(CompatibilityTarget(file.name, source.prepared, compatibility.priorOutcome(file.name))), resolver, language, cache = compileCache)
            val entry = check.entries.firstOrNull()
            val formatted = Source(text).format(e)
            val msg = listOfNotNull(formatted, entry?.repair?.let { "repair: $it" }).joinToString("\n")
            broken(file, id, previous, stamp, msg, hash, OwlKind.of(text), lib = lib)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            broken(file, id, previous, stamp, e.toString(), hash, OwlKind.of(text), lib = lib)
        }
    }

    private fun broken(
        file: File,
        id: String,
        previous: WidgetSpec?,
        stamp: Long,
        error: String,
        hash: String,
        kind: OwlKind = previous?.kind ?: OwlKind.Widget,
        lib: String = lastLibDigest,
    ): WidgetSpec {
        checks.error(file, error)
        checks.result(file, hash, "error", lib = lib)
        val keep = previous?.takeIf { it.program != null }
        val restorable = recovery.revisions.latestUsable(id)?.let { it.digest != hash } == true
        return WidgetSpec(
            file,
            id,
            keep?.name ?: file.nameWithoutExtension,
            previous?.page ?: layout.pageOn(file.name, if (kind == OwlKind.Face) FACE_PAGE else 1),
            previous?.order ?: 999,
            keep?.program,
            error,
            previous?.size,
            previous?.minSize ?: (1 to 1),
            stamp,
            keep?.kind ?: kind,
            restorable,
        )
    }

    fun isLiveWidgetFile(hostFile: File): Boolean =
        hostFile.name.endsWith(".owl") &&
            runCatching { hostFile.canonicalFile.parentFile == dir.canonicalFile }.getOrDefault(false)

    suspend fun extractComponent(
        widgetFileName: String,
        componentName: String,
        moduleName: String,
    ): List<String> =
        withContext(Dispatchers.IO) {
            val widgetFile = File(dir, widgetFileName)
            if (!widgetFile.isFile) return@withContext listOf("widget '$widgetFileName' not found")
            val modRel = if (moduleName.endsWith(".owl")) moduleName else "$moduleName.owl"
            val moduleFile = File(componentsDir, modRel)
            val widgetBytes = widgetFile.readBytes()
            val moduleBytes = if (moduleFile.isFile) moduleFile.readBytes() else null
            val baseResolver = LauncherModules.inFolder(componentsDir)
            val plan =
                ComponentExtractor.planExtraction(
                    String(widgetBytes),
                    componentName,
                    moduleName,
                    moduleBytes?.let(::String),
                    baseResolver,
                )
            if (plan.errors.isNotEmpty() || plan.updatedWidgetSrc == null || plan.updatedModuleSrc == null) {
                return@withContext plan.errors.ifEmpty { plan.report.blockers }
            }
            val nextWidgetBytes = plan.updatedWidgetSrc!!.toByteArray()
            val nextModuleBytes = plan.updatedModuleSrc!!.toByteArray()
            val edits =
                listOf(
                    ConfigTransaction.Edit(moduleFile, moduleBytes?.let(::sha256Hex), nextModuleBytes),
                    ConfigTransaction.Edit(widgetFile, sha256Hex(widgetBytes), nextWidgetBytes),
                )
            val outcome =
                transactions.commit(edits) { staged ->
                    CompatibilityStore.validateStaged(dir, componentsDir, staged, language)
                }
            when (outcome) {
                is ConfigTransaction.Outcome.Committed -> {
                    val id = identity.resolve(widgetFile.name)
                    runCatching { recovery.revisions.record(id, nextWidgetBytes, compilerIdentity) }
                    changes.trySend(false)
                    emptyList()
                }
                is ConfigTransaction.Outcome.Refused -> outcome.reasons
                is ConfigTransaction.Outcome.Reverted -> outcome.reasons
            }
        }

    suspend fun makeLocalCopy(
        widgetFileName: String,
        componentName: String,
    ): List<String> =
        withContext(Dispatchers.IO) {
            val widgetFile = File(dir, widgetFileName)
            if (!widgetFile.isFile) return@withContext listOf("widget '$widgetFileName' not found")
            val widgetBytes = widgetFile.readBytes()
            val baseResolver = LauncherModules.inFolder(componentsDir)
            val plan = ComponentExtractor.planLocalCopy(String(widgetBytes), componentName, baseResolver)
            if (plan.errors.isNotEmpty() || plan.updatedWidgetSrc == null) {
                return@withContext plan.errors
            }
            val nextWidgetBytes = plan.updatedWidgetSrc!!.toByteArray()
            val edits = listOf(ConfigTransaction.Edit(widgetFile, sha256Hex(widgetBytes), nextWidgetBytes))
            val outcome =
                transactions.commit(edits) { staged ->
                    CompatibilityStore.validateStaged(dir, componentsDir, staged, language)
                }
            when (outcome) {
                is ConfigTransaction.Outcome.Committed -> {
                    val id = identity.resolve(widgetFile.name)
                    runCatching { recovery.revisions.record(id, nextWidgetBytes, compilerIdentity) }
                    changes.trySend(false)
                    emptyList()
                }
                is ConfigTransaction.Outcome.Refused -> outcome.reasons
                is ConfigTransaction.Outcome.Reverted -> outcome.reasons
            }
        }

    fun managed(): List<Managed> {
        fun asset(
            path: String,
            target: File,
            policy: Policy,
        ) = Managed.asset(context, path, target, policy, digest = assetDigests[path])

        val assets = context.assets
        return buildList {
            add(asset("widgets/README.md", File(dir, "README.md"), Policy.Owned))
            for (name in assets.list("widgets/docs").orEmpty()) add(asset("widgets/docs/$name", File(dir, "docs/$name"), Policy.Owned))
            for (name in assets.list("widgets/examples").orEmpty()) add(asset("widgets/examples/$name", File(dir, "examples/$name"), Policy.Seeded))
            for (name in assets.list("widgets").orEmpty().filter { it.endsWith(".owl") }) add(asset("widgets/$name", File(dir, name), Policy.Seeded))
            for (name in assets.list(MODULE_ASSETS).orEmpty()) {
                add(asset("$MODULE_ASSETS/$name", File(componentsDir, "${LauncherModules.STOCK_FOLDER}/$name"), Policy.Owned))
            }
            add(asset("widgets/$DRAWER", File(dir, STOCK_DRAWER), Policy.Owned))
            add(asset("widgets/$KEYBAR", File(dir, STOCK_KEYBAR), Policy.Owned))
            add(asset("widgets/$STRIP", File(dir, STOCK_STRIP), Policy.Owned))
        }
    }

    /** Agents run in a project of their own read only their own global file, which points at the guide. */
    fun guestManaged(): List<Managed> =
        listOf(Managed.text(File(proot.home, GUEST_GUIDE), Policy.Owned) { AgentGuide.guide(limits) }) +
            listOf("AGENTS.md", "CLAUDE.md").map { Managed.text(File(proot.home, it), Policy.Seeded) { AgentGuide.guideCopy(limits) } } +
            AgentGuide.GLOBAL_FILES.map { Managed.text(File(proot.home, it), Policy.Seeded) { AgentGuide.pointer(limits) } } +
            listOf("owl-check", "owl-send").map { bin ->
                Managed.asset(context, "$bin.sh", File(proot.rootfs, "usr/local/bin/$bin"), Policy.Owned, executable = true)
            }

    companion object {
        val SCREENSAVER_KINDS = setOf(OwlKind.Wallpaper, OwlKind.Widget, OwlKind.Face)

        private const val SETTLE_MS = 15_000L

        private const val TERMINAL_ASSET = "45-terminal.owl"

        private const val SOURCE_CHANGES = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE or FileObserver.CREATE

        private const val MODULE_ASSETS = "widget-modules"

        const val DRAWER = "drawer.owl"

        fun isWidgetFile(file: File) = (!file.name.startsWith(".") || file.name in STOCK_FILES) && file.extension == "owl"

        private val STOCK_FILES = setOf(STOCK_DRAWER, STOCK_KEYBAR, STOCK_STRIP)

        const val STOCK_DRAWER = ".stock-drawer.owl"

        const val KEYBAR = "keybar.owl"

        const val STOCK_KEYBAR = ".stock-keybar.owl"

        const val STRIP = "strip.owl"

        const val STOCK_STRIP = ".stock-strip.owl"
        private const val STRIP_HEIGHT = "strip_height_px"
        private const val STRIP_WIDTH = "strip_width_px"
        private const val TERMINAL_PREFIX = "terminal-"
        private const val AGENT_PREFIX = "agent-"

        const val GUEST_DIR = ".config/omalauncher/widgets"

        const val GUEST_GUIDE = ".config/omalauncher/AGENTS.md"

        private const val ESTIMATED_INSTANCE_BYTES = 128L * 1024L

    }
}
