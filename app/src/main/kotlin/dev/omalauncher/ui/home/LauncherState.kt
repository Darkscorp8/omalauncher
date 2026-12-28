package dev.omalauncher.ui.home

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import dev.omalauncher.jobs.RunSource
import dev.omalauncher.linux.AgentPrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Dispatchers
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.system.FocusRegistry
import dev.omalauncher.system.RestoredDestination
import dev.omalauncher.system.ScrollAnchor
import dev.omalauncher.system.SurfaceKind
import dev.omalauncher.system.TextSelectionSnapshot
import dev.omalauncher.system.UiDestination
import dev.omalauncher.system.UiSnapshot
import dev.omalauncher.theme.LookReview
import dev.omalauncher.search.PromptTarget
import dev.omalauncher.search.PromptDispatch
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.render.Backdrop

class LauncherState {
    val drawer = Animatable(0f)

    var pageScrolling by mutableStateOf(false)

    val frameMotion: Boolean
        get() = drawer.value.let { it > 0f && it < 1f } || pull.value.let { it > 0f && it < 1f } || pageScrolling

    var onSettings: (SettingsPage, Int) -> Unit = { _, _ -> }

    fun show(page: SettingsPage = SettingsPage.Settings) = onSettings(page, currentPage)

    var uninstalling by mutableStateOf<Pair<dev.omalauncher.linux.LinuxApp, dev.omalauncher.linux.AppRemoval>?>(null)

    var sharing by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    var reviewing by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    var permissionsFor by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)
    var connectionsFor by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    var choosingTemporary by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    var pickingAndroidWidget by mutableStateOf(false)
    var catalogOpen by mutableStateOf(false)
    var stackTarget by mutableStateOf<dev.omalauncher.widgets.HomeItem?>(null)
    var lookEditing by mutableStateOf<String?>(null)

    internal var lookTile by mutableStateOf<TileMirror?>(null)
    var pendingStackTarget by mutableStateOf<dev.omalauncher.widgets.HomeItem?>(null)

    var onAddAndroidWidget: (dev.omalauncher.widgets.android.AndroidWidgetProvider, Int) -> Unit = { _, _ -> }
    var onRebindAndroidWidget: (dev.omalauncher.widgets.AndroidWidgetItem) -> Unit = {}
    var onConfigureAndroidWidget: (dev.omalauncher.widgets.AndroidWidgetItem) -> Unit = {}

    var shared by mutableStateOf<String?>(null)

    var sourceAsked by mutableStateOf<String?>(null)

    var importedLook by mutableStateOf<LookReview?>(null)
    var namingFolder by mutableStateOf(false)

    var homeMenuOpen by mutableStateOf(false)

    val homeCovered: Boolean
        get() = drawer.value > 0.99f || shared != null || sourceAsked != null || importedLook != null || sharing != null || pickingAndroidWidget || catalogOpen || lookEditing != null || stackTarget != null

    fun closeScreens() {
        homeMenuOpen = false
        shared = null
        sourceAsked = null
        importedLook = null
        sharing = null
        reviewing = null
        permissionsFor = null
        choosingTemporary = null
        pickingAndroidWidget = false
        catalogOpen = false
        lookEditing = null
        stackTarget = null
        pendingStackTarget = null
    }

    var editing by mutableStateOf<String?>(null)

    val homeEntry = FocusRequester()

    val stripEntry = FocusRequester()

    fun focusHome() =
        drawer.value == 0f &&
            pulled == null &&
            !homeMenuOpen &&
            shared == null &&
            sourceAsked == null &&
            importedLook == null &&
            sharing == null &&
            reviewing == null &&
            permissionsFor == null &&
            connectionsFor == null &&
            choosingTemporary == null &&
            !pickingAndroidWidget &&
            !catalogOpen &&
            lookEditing == null &&
            stackTarget == null &&
            editing == null &&
            homeEntry.requestFocus()

    var wallpaperOffset by mutableFloatStateOf(Backdrop.CENTERED)

    var barHeight by mutableIntStateOf(0)

    var faceShowing by mutableStateOf(false)

    var barShift by mutableStateOf<() -> Float>({ 0f })

    var homeMoving by mutableStateOf<() -> Boolean>({ false })

    var statusBarAway by mutableStateOf(false)

    val fullScreen: Boolean
        get() = statusBarAway && drawer.value < 0.01f && !homeMenuOpen && shared == null && sourceAsked == null && importedLook == null && sharing == null && !pickingAndroidWidget

    var currentPage by mutableIntStateOf(1)

    var restoredPage by mutableStateOf<Int?>(null)

    var prompt by mutableStateOf(TextFieldValue())

    private val promptText by derivedStateOf { prompt.text }

    var query: String
        get() = promptText
        set(value) {
            prompt = TextFieldValue(value, TextRange(value.length))
        }

    var targetOverride by mutableStateOf<PromptTarget?>(null)

    val promptTarget: PromptTarget
        get() = targetOverride ?: PromptTarget.Drawer

    val showsDrawerResults: Boolean
        get() = PromptDispatch.showsMatches(promptTarget)

    val panelQuery: String get() = if (showsDrawerResults) query else ""

    fun resetPrompt() {
        query = ""
        targetOverride = null
    }

    var drawerScrollAnchor by mutableStateOf<ScrollAnchor?>(null)

    var pendingRestore by mutableStateOf<UiSnapshot?>(null)

    var promptRequest by mutableStateOf<PromptRequest?>(null)

    var requestedPage by mutableStateOf<Int?>(null)

    var requestedPageStep by mutableStateOf<Int?>(null)

    var onHomeAgain: () -> Unit = {}
    var onRemovalUndone: (page: Int) -> Unit = {}

    /** Compose animations need a composition's frame clock. */
    private var composeScope: CoroutineScope? = null
    private val scope get() = composeScope ?: CoroutineScope(Dispatchers.Main)

    @Composable
    fun bindScope() {
        val s = rememberCoroutineScope()
        SideEffect { composeScope = s }
    }

    private fun animate(
        target: Float,
        stiffness: Float,
    ): Job {
        drawerNeedsSettle = false
        val drag = drawerDrag
        val compose = composeScope
        drawerSettle?.cancel()
        return scope.launch {
            drag?.join()
            if (compose != null) drawer.animateTo(target, spring(stiffness = stiffness)) else drawer.snapTo(target)
        }.also { drawerSettle = it }
    }

    fun open() = animate(1f, Spring.StiffnessMediumLow)

    fun close() = animate(0f, Spring.StiffnessMedium)

    /** Compose animations pause while the launcher is in the background, and could leave an invisible drawer catching touches. */
    fun closeNow(): Job {
        drawerNeedsSettle = false
        drawerSettle?.cancel()
        val drag = drawerDrag
        return scope.launch {
            drag?.join()
            drawer.snapTo(0f)
            if (pulled != null && pull.targetValue > 0.5f) {
                pull.snapTo(1f)
            } else {
                pull.snapTo(0f)
                pulled = null
            }
        }
    }

    fun toggle() = if (drawer.targetValue > 0.5f) close() else open()

    private var lastDragUp = false
    private var drawerDrag: Job? = null
    private var drawerSettle: Job? = null
    private var drawerNeedsSettle = false

    fun dragBy(fraction: Float) {
        if (fraction == 0f) return
        val previousDrag = drawerDrag
        drawerSettle?.cancel()
        drawerNeedsSettle = true
        lastDragUp = fraction > 0f
        drawerDrag = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            previousDrag?.join()
            drawer.snapTo((drawer.value + fraction).coerceIn(0f, 1f))
        }
    }

    fun finishDrawerGestureAtRoot(pointerIsUp: () -> Boolean) {
        val compose = composeScope ?: return
        compose.launch {
            withFrameNanos {}
            if (pointerIsUp() && drawerNeedsSettle) settle(0f)
        }
    }

    val pull = Animatable(0f)

    var pulled by mutableStateOf<String?>(null)

    /** A finger lifting can turn a slow drag's last step the other way. */
    private var pullFromOpen = false

    fun startPull() {
        pullFromOpen = pull.targetValue > 0.5f
    }

    fun pullBy(fraction: Float) = scope.launch { pull.snapTo((pull.value + fraction).coerceIn(0f, 1f)) }

    fun settlePull(velocity: Float) {
        val open =
            when {
                velocity > 800f -> true
                velocity < -800f -> false
                pullFromOpen -> pull.value > 0.8f
                else -> pull.value > 0.2f
            }
        if (open) composeScope?.launch { pull.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) } else closePull()
    }

    fun openPull(name: String) {
        val compose = composeScope ?: return
        close()
        pulled = name
        compose.launch { pull.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) }
    }

    fun closePull() {
        // Read once: composition can start between launching and running, and animating outside it has no frame clock.
        val compose = composeScope
        (compose ?: CoroutineScope(Dispatchers.Main)).launch {
            if (compose != null) pull.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) else pull.snapTo(0f)
            pulled = null
        }
    }

    fun settle(velocity: Float) {
        if (!drawerNeedsSettle) return
        drawerNeedsSettle = false
        val drag = drawerDrag
        val compose = composeScope
        drawerSettle = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            drag?.join()
            val open = shouldOpenDrawer(drawer.value, velocity, lastDragUp)
            val end = if (open) 1f else 0f
            val stiffness = if (open) Spring.StiffnessMediumLow else Spring.StiffnessMedium
            if (compose != null) drawer.animateTo(end, spring(stiffness = stiffness)) else drawer.snapTo(end)
        }
    }

    fun cancelPendingRestore() {
        pendingRestore = null
    }

    fun snapshot(
        widgets: WidgetEngine,
        focusRegistry: FocusRegistry? = null,
        scopeId: Any? = null,
    ): UiSnapshot {
        fun idFor(fileName: String?): String? = fileName?.let { name -> widgets.specs.firstOrNull { it.file.name == name }?.id }
        val (dest, widgetId) =
            when {
                widgets.quickView != null -> UiDestination.QUICK_VIEW to idFor(widgets.quickView)
                widgets.openScreen != null -> UiDestination.WIDGET_SCREEN to idFor(widgets.openScreen)
                pulled != null -> UiDestination.PULLED_PANEL to idFor(pulled)
                reviewing != null -> UiDestination.WIDGET_USAGE to reviewing?.id
                connectionsFor != null -> UiDestination.WIDGET_CONNECTIONS to connectionsFor?.id
                drawer.targetValue > 0.5f || drawer.value > 0.01f -> UiDestination.DRAWER to null
                else -> UiDestination.HOME to null
            }
        val focusTarget = scopeId?.let { focusRegistry?.existingScope(it)?.activeTarget }
        val selection =
            if (dest == UiDestination.DRAWER) {
                prompt.selection.let { TextSelectionSnapshot(it.start, it.end) }
            } else {
                null
            }
        return UiSnapshot(
            destination = dest,
            page = currentPage,
            widgetId = widgetId,
            drawerQuery = if (dest == UiDestination.DRAWER) query else "",
            drawerSelection = selection,
            scroll = if (dest == UiDestination.DRAWER) drawerScrollAnchor else null,
            focusSurface = focusTarget?.kind,
            focusOwnerId = widgetId,
        ).sanitized()
    }

    fun applyRestored(
        resolved: RestoredDestination,
        widgets: WidgetEngine,
    ) {
        restoredPage = resolved.page
        currentPage = resolved.page
        closeScreens()
        connectionsFor = null
        editing = null
        widgets.openScreen = null
        widgets.closeQuickView()
        pulled = null
        when (resolved) {
            is RestoredDestination.Home -> {
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(0f)
                }
            }
            is RestoredDestination.Drawer -> {
                prompt = TextFieldValue(resolved.query, resolved.selection?.let { TextRange(it.start, it.end) } ?: TextRange(resolved.query.length))
                drawerScrollAnchor = resolved.scroll
                scope.launch {
                    drawer.snapTo(1f)
                    pull.snapTo(0f)
                }
            }
            is RestoredDestination.WidgetScreen -> {
                widgets.openScreen = resolved.fileName
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(0f)
                }
            }
            is RestoredDestination.QuickView -> {
                widgets.specs.firstOrNull { it.file.name == resolved.fileName }?.let(widgets::showQuickView)
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(0f)
                }
            }
            is RestoredDestination.PulledPanel -> {
                pulled = resolved.fileName
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(1f)
                }
            }
            is RestoredDestination.WidgetUsage -> {
                reviewing = widgets.specs.firstOrNull { it.file.name == resolved.fileName }
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(0f)
                }
            }
            is RestoredDestination.Connections -> {
                connectionsFor = widgets.specs.firstOrNull { it.file.name == resolved.fileName }
                scope.launch {
                    drawer.snapTo(0f)
                    pull.snapTo(0f)
                }
            }
        }
    }
}

fun LauncherState.withAgent(
    runtime: Runtime,
    title: String,
    prompt: () -> AgentPrompt,
) {
    val agent = runtime.agents.default ?: return show(SettingsPage.Agents)
    runtime.runAgentInTerminal(agent, prompt(), title, RunSource.PROMPT, projectId = null)
}
