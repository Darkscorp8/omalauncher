package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.apps.shortcutMenu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import android.app.WallpaperManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import dev.omalauncher.widgets.FACE_PAGE
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.app
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBars
import dev.omalauncher.theme.HomeBackdrop
import dev.omalauncher.theme.Style
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import kotlinx.coroutines.CoroutineScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import dev.omalauncher.widgets.render.LocalHomeTiles
import dev.omalauncher.widgets.editWidgetPrompt
import dev.omalauncher.widgets.fixDependenciesPrompt
import dev.omalauncher.widgets.newOwlPrompt
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.ExtraKeys
import dev.omalauncher.ui.ExtraKeysHeight
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.KeyboardSink
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.MenuItems
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.extraKeysWanted
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.SettingsPage
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.apps.shortcutMenu

@Composable
internal fun HomeScreen(
    runtime: Runtime,
    state: LauncherState,
    actions: LauncherActions,
    modifier: Modifier = Modifier,
) {
    val engine = runtime.widgets
    val resources = LocalResources.current
    val gesturesPage: () -> Unit = { state.show(SettingsPage.Gestures) }
    val linuxState = linuxPhase(runtime)
    val arrange = remember { Arrange() }
    val screen =
        when {
            coverScreen() -> Screen.COVER
            unfoldedScreen() -> Screen.UNFOLDED
            landscapeScreen() -> Screen.LANDSCAPE
            else -> Screen.MAIN
        }
    SideEffect { engine.show(screen) }
    val per = if (showsTwoPages(windowSize())) 2 else 1
    val pageNumbers =
        pagerPages(
            engine.pages,
            lastEmpty = engine.itemsOn(engine.pages.last()).isEmpty(),
            // Compose's pager: a page added before the one on screen would shift it under the finger.
            emptyPageLeft = LauncherStyle.emptyPageLeft,
            emptyPageRight = LauncherStyle.emptyPageRight || arrange.carry != null,
        )
    fun faceOn(page: Int?) = page?.let { engine.layout.owner(engine.itemsOn(it)) as? WidgetItem }?.takeIf { it.isFace }
    fun full(page: Int?) = page != null && (isFacePage(page) || faceOn(page) != null)
    val slots = if (engine.loaded) slotsOf(pageNumbers, per, ::full) else emptyList()
    fun slotOf(page: Int) = slots.indexOfFirst { page in it }
    fun homePage() = homePageIn(engine.pages, LauncherStyle.homePage)
    val pager = key(engine.loaded) { rememberPagerState(initialPage = slotOf(state.restoredPage ?: homePage()).coerceAtLeast(0)) { slots.size } }
    LaunchedEffect(state.restoredPage, engine.loaded) {
        val target = state.restoredPage ?: return@LaunchedEffect
        if (!engine.loaded) return@LaunchedEffect
        slotOf(target).takeIf { it >= 0 }?.let { pager.scrollToPage(it) }
        state.restoredPage = null
    }
    LaunchedEffect(pager) {
        try {
            snapshotFlow { pager.isScrollInProgress }.collect { state.pageScrolling = it }
        } finally {
            state.pageScrolling = false
        }
    }
    var showPage by remember { mutableStateOf<Int?>(null) }
    var renaming by remember { mutableStateOf<WidgetSpec?>(null) }
    val scope = rememberCoroutineScope()
    val currentSlots by rememberUpdatedState(slots)
    LaunchedEffect(showPage) {
        val page = showPage ?: return@LaunchedEffect
        try {
            withTimeoutOrNull(2_000) { snapshotFlow { currentSlots.indexOfFirst { page in it } }.first { it >= 0 } }?.let { pager.scrollToPage(it) }
        } finally {
            if (showPage == page) showPage = null
        }
    }

    val terminals = runtime.terminals
    val editing = state.editing != null || arrange.folder != null
    SideEffect { terminals.editing = editing }
    // A BackHandler composed later takes Back first.
    BackHandler(enabled = terminals.locked) { terminals.unlock() }
    BackHandler(enabled = terminals.typing) { terminals.deactivate() }
    val page = terminals.browser
    BackHandler(enabled = page != null && page.canGoBack) { page?.back() }
    BackHandler(enabled = arrange.carry != null) {
        arrange.drop()
        runtime.inputRouter.cancelAll()
    }
    BackHandler(enabled = state.homeMenuOpen) { state.homeMenuOpen = false }
    BackHandler(enabled = arrange.folder != null && !state.homeMenuOpen) { arrange.folder = null }
    // After the folder's, so back puts down an app selected in it before closing it.
    BackHandler(enabled = state.editing != null && !state.homeMenuOpen) { state.editing = null }
    LaunchedEffect(arrange.folder) {
        if (arrange.folder == null && engine.shortcuts.items.any { it.key == state.editing && it.folder != null }) state.editing = null
    }
    LaunchedEffect(engine) {
        engine.launcherAction = { word -> LauncherWord.of(word)?.let { actions.run(it) } }
    }
    var shownPer by remember { mutableIntStateOf(per) }
    LaunchedEffect(per) {
        if (per == shownPer) return@LaunchedEffect
        val i = slotOf(engine.activePage)
        shownPer = per
        if (i >= 0) pager.scrollToPage(i)
    }
    val lastPage = remember { HashMap<Screen, Int>() }
    var shownScreen by remember { mutableStateOf(screen) }
    LaunchedEffect(screen) {
        if (screen == shownScreen) return@LaunchedEffect
        shownScreen = screen
        state.editing = null
        arrange.folder = null
        arrange.drop()
        showPage = lastPage[screen] ?: homePage()
    }
    val listed = remember { arrayOf(slots) }
    OnPage(pager, slots, engine.loaded) {
        if (!engine.loaded) return@OnPage
        if (slots != listed[0]) {
            if (listed[0].isEmpty()) engine.showPage(slots.getOrNull(pager.currentPage)?.first() ?: 1)
            listed[0] = slots
            val i = slotOf(engine.activePage)
            if (showPage == null && i >= 0 && i != pager.currentPage) {
                pager.scrollToPage(i)
                return@OnPage
            }
        }
        engine.showPage(slots.getOrNull(pager.currentPage)?.first() ?: 1)
        if (engine.layout.screen == shownScreen && showPage == null) lastPage[shownScreen] = engine.activePage
        state.currentPage = engine.activePage.takeIf { it >= 1 && !full(it) } ?: 1
    }
    val shown = remember(pager, engine) { derivedStateOf(structuralEqualityPolicy()) { currentSlots.getOrElse(pager.currentPage) { listOf(1) } } }
    val faceTyping = remember(shown, terminals) { derivedStateOf { shown.value.mapNotNull(::faceOn).any { f -> engine.instance(f.spec)?.let(terminals::typingIn) == true } } }
    val faceShowing by remember(shown) { derivedStateOf { shown.value.all(::full) } }
    val statusBarAway by remember(shown) { derivedStateOf { shown.value.all { faceOn(it)?.let { f -> engine.instance(f.spec) }?.showsStatusBar() == false } } }
    LaunchedEffect(engine, shown) {
        snapshotFlow {
            val showing = shown.value.flatMap(engine::itemsOn).filterIsInstance<WidgetItem>().mapNotNullTo(HashSet()) { engine.instance(it.spec) }
            showing to showing.filterTo(HashSet()) { it.holdsHome() }
        }.collect { (showing, holding) -> terminals.holdWidgets(showing, holding) }
    }
    val fullSlots by rememberUpdatedState(slots.map { it.all(::full) })
    val faceShowingNow = faceShowing
    val statusBarAwayNow = statusBarAway
    SideEffect {
        state.faceShowing = faceShowingNow
        state.statusBarAway = statusBarAwayNow
    }
    DisposableEffect(state, pager) {
        state.homeMoving = { pager.isScrollInProgress }
        state.barShift = { barShift(fullSlots, pager.currentPage + pager.currentPageOffsetFraction) }
        onDispose {}
    }
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
    LaunchedEffect(pager, view) {
        val wallpapers = WallpaperManager.getInstance(view.context)
        snapshotFlow {
            val last = pager.pageCount - 1
            val offset = if (last <= 0 || !LauncherStyle.parallax) 0.5f else ((pager.currentPage + pager.currentPageOffsetFraction) / last).coerceIn(0f, 1f)
            offset to (runtime.themes.homeBackdrop() == HomeBackdrop.ANDROID)
        }.collect { (offset, drawnByAndroid) ->
            state.wallpaperOffset = offset
            if (drawnByAndroid) {
                view.windowToken?.let {
                    wallpapers.setWallpaperOffsetSteps(if (pager.pageCount > 1) 1f / (pager.pageCount - 1) else 1f, 1f)
                    wallpapers.setWallpaperOffsets(it, offset, 0.5f)
                }
            }
        }
    }
    OnPage(pager) { terminals.deactivate() }
    val displayId = view.display?.displayId ?: 0
    OnPage(pager, arrange.folder, view.width, view.height) {
        runtime.androidApps.openAnimation.bounds.bumpGeneration(displayId)
        if (arrange.folder == null) runtime.androidApps.openAnimation.bounds.clearSurface("folder", displayId)
    }
    val typing = terminals.active != null
    LaunchedEffect(typing) { if (!typing) terminals.keyboard?.hide() }
    DisposableEffect(state) {
        state.onHomeAgain = { if (arrange.folder != null) arrange.folder = null else state.requestedPage = homePage() }
        onDispose { state.onHomeAgain = {} }
    }
    LaunchedEffect(state.requestedPage) {
        state.requestedPage?.let { slotOf(it).takeIf { i -> i >= 0 }?.let { i -> pager.animateScrollToPage(i) } }
        state.requestedPage = null
    }
    LaunchedEffect(state.requestedPageStep) {
        state.requestedPageStep?.let { step -> pager.animateScrollToPage(pageAfter(pager.targetPage, step, pager.pageCount)) }
        state.requestedPageStep = null
    }

    fun remove(item: HomeItem) {
        state.editing = null
        when (item) {
            is WidgetItem -> engine.dropFromHome(item.spec)
            is Shortcut, is Folder -> engine.shortcuts.remove(item.key)
            is AndroidWidgetItem -> engine.removeAndroidWidget(item.id)
            is StackItem -> engine.removeStack(item.id)
        }
        engine.layout.remove(item.key)
    }

    fun edit(spec: WidgetSpec) {
        state.editing = null
        state.withAgent(runtime, resources.getString(R.string.agent_title_edit, spec.name)) { editWidgetPrompt(spec) }
    }

    fun editByVoice(spec: WidgetSpec) {
        state.editing = null
        runtime.editByVoice(spec)
    }

    val density = LocalDensity.current
    val ime = WindowInsets.ime
    @OptIn(ExperimentalLayoutApi::class)
    val imeTarget = WindowInsets.imeAnimationTarget
    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout)
    // Android: Back with the soft keyboard up only reaches the keyboard app, which closes itself. Hiding it again while a
    // back swipe still drives its animation leaves home taking no touches.
    LaunchedEffect(terminals) {
        snapshotFlow { ime.getBottom(density) > 0 }.collect { shown ->
            if (!shown && (terminals.keyboard?.wanted == true || terminals.field != null)) terminals.deactivate()
        }
    }
    LaunchedEffect(terminals) {
        snapshotFlow { imeTarget.getBottom(density) == 0 && (terminals.keyboard?.wanted == true || terminals.field != null) }
            .collect { terminals.keyboardLeaving = it }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val extraKeys = (terminals.active != null || terminals.activeBuiltIn != null) && extraKeysWanted()
    val side = homeSide()
    val focusManager = LocalFocusManager.current
    val turned = homeTurned()
    val sideRoom = sideWidth(runtime)
    val barRoom = with(density) { state.barHeight.takeIf { it > 0 }?.toDp() ?: (PromptBarHeight + HomeGap + EdgeGap) }
    LaunchedEffect(extraKeys) { if (!extraKeys) terminals.extraKeys = null }
    Box(
        modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .pointerInput(terminals) {
                awaitEachGesture { terminals.pressAt(origin + awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
            },
    ) {
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { sink -> terminals.keyboard = sink } },
            onRelease = { if (terminals.keyboard === it) terminals.keyboard = null },
            modifier = Modifier.size(1.dp),
        )
    CompositionLocalProvider(LocalHomeTiles provides terminals) {
    Column(
        Modifier
            .fillMaxSize()
            .homeSwipe(runtime, state, actions, enabled = !terminals.typing && state.editing == null && arrange.folder == null && !terminals.locked)
            .homeTwoFingers(runtime, actions, enabled = !terminals.typing && state.editing == null && arrange.folder == null && !terminals.locked && terminals.browser == null, onServiceOff = gesturesPage)
            .graphicsLayer {
                val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                translationY =
                    -terminals.liftFor(
                        imeHeight = ime.getBottom(density),
                        imeTarget = imeTarget.getBottom(density),
                        windowHeight = view.height,
                        margin = 8.dp.toPx() + keys,
                        top = statusBar.getTop(density) + EdgeGap.toPx(),
                        minHeight = 40.dp.toPx(),
                    )
            }
            .drawWithContent {
                // Reading the keyboard's inset would draw this again on each frame it slides.
                val keyboard = if (!terminals.typing || faceTyping.value) 0 else ime.getBottom(density)
                if (keyboard == 0) {
                    drawContent()
                } else {
                    val keys = if (extraKeys) terminals.extraKeysHeight.takeIf { it > 0f } ?: ExtraKeysHeight.toPx() else 0f
                    val lift = terminals.lift - origin.y
                    clipRect(
                        top = statusBar.getTop(density) + lift,
                        bottom = view.height - keyboard - keys - 8.dp.toPx() + lift,
                    ) { this@drawWithContent.drawContent() }
                }
            }
    ) {
        @OptIn(ExperimentalLayoutApi::class)
        val bars = (if (LauncherStyle.style[Style.STATUS_BAR_SHOWN]) WindowInsets.systemBarsIgnoringVisibility else WindowInsets.systemBars).union(WindowInsets.displayCutout)
        val direction = LocalLayoutDirection.current
        val keepClear =
            with(density) {
                GridPad(
                    left = bars.getLeft(density, direction) + if (side == HomeSide.Left) sideRoom.roundToPx() else 0,
                    top = bars.getTop(density),
                    right = bars.getRight(density, direction) + if (side == HomeSide.Right) sideRoom.roundToPx() else 0,
                    bottom = bars.getBottom(density) + if (side != null) 0 else barRoom.roundToPx(),
                )
            }
        val recognizer = rememberRecognizer()
        val doubleTapChoice = runtime.gestures.doubleTap
        val doubleTap = remember(runtime, state, doubleTapChoice) { actions.gesture(GestureAction.of(doubleTapChoice), onServiceOff = gesturesPage) }
        LeftToRight {
        HomeGrid(
            pager = pager,
            keepClear = keepClear,
            slots = slots,
            full = ::full,
            itemsOn = engine::itemsOn,
            temporaryOn = { page -> if (page == engine.activePage && !isFacePage(page)) engine.temporaryItems() else emptyList() },
            noRoom = { item ->
                val spec = (item as WidgetItem).spec
                TemporaryNoRoom(spec.name, onPin = { engine.pinTemporary(spec) }, onDismiss = { engine.dismissTemporary(spec) })
            },
            layout = engine.layout,
            arrange = arrange,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // Compose's focus search passes over the recent apps going Down out of the tiles.
                    .focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Down) state.stripEntry.requestFocus() } }
                    .then(
                        if (side == null) {
                            Modifier
                        } else {
                            Modifier.onKeyEvent { e ->
                                val direction =
                                    when (e.key) {
                                        Key.DirectionDown -> FocusDirection.Down
                                        Key.DirectionLeft -> FocusDirection.Left.takeIf { side == HomeSide.Left }
                                        Key.DirectionRight -> FocusDirection.Right.takeIf { side == HomeSide.Right }
                                        else -> null
                                    } ?: return@onKeyEvent false
                                e.type == KeyEventType.KeyDown && (focusManager.moveFocus(direction) || state.stripEntry.requestFocus())
                            }
                        },
                    )
                    .focusRequester(state.homeEntry)
                    .focusGroup(),
            selected = state.editing,
            locked = terminals.locked,
            layoutLocked = engine.home.lock.locked,
            onSelect = { state.editing = it },
            actions = { item ->
                val app = (item as? Shortcut)?.component?.let { runtime.androidApps.pinned(it, item.profile) }
                val (menu, offered) =
                    offeredShortcuts(item.key) {
                        app?.let { shortcutMenu(runtime, it, page = { item.page }, folder = { (item as? Shortcut)?.folder }, onOpen = { arrange.folder = null }) }
                    }
                if (offered != null) LauncherDirection { Column {
                    if (menu != null && offered.isNotEmpty()) {
                        MenuItems(emptyList(), { state.editing = null }, minWidth = 160.dp, itemPadding = 12.dp) {
                            ShortcutRows(offered, menu, { state.editing = null }, TextSize.Item, rule = false)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    EditBar {
                        val spec = if (item is WidgetItem) item.spec else (item as? Shortcut)?.owl?.let(engine.specs::app)
                        if (spec != null) EditAction(stringResource(R.string.home_edit)) { edit(spec) }
                        if (spec != null) {
                            EditAction(stringResource(R.string.files_rename)) {
                                state.editing = null
                                renaming = spec
                            }
                        }
                        if (spec != null && recognizer.value && runtime.voice.canTalk) VoiceEditAction { editByVoice(spec) }
                        if (spec != null && !engine.isAgentWidget(spec)) {
                            EditAction(stringResource(R.string.home_share)) {
                                state.editing = null
                                state.sharing = spec
                            }
                        }
                        if (spec != null && spec.program?.screen != null && engine.instance(spec) != null) {
                            if (engine.canQuickView(spec)) {
                                EditAction(stringResource(R.string.home_quick_view)) {
                                    state.editing = null
                                    engine.showQuickView(spec)
                                }
                            } else {
                                EditAction(stringResource(R.string.home_quick_view_full)) {
                                    state.editing = null
                                    engine.openScreen = spec.file.name
                                }
                            }
                        }
                        if (spec != null && engine.isShownTemporary(spec)) {
                            EditAction(stringResource(R.string.home_temporary_pin)) {
                                state.editing = null
                                engine.pinTemporary(spec)
                            }
                            EditAction(stringResource(R.string.home_temporary_dismiss), Palette.red) {
                                state.editing = null
                                engine.dismissTemporary(spec)
                            }
                        } else if (spec != null && engine.canBeTemporary(spec)) {
                            EditAction(stringResource(R.string.home_temporary)) {
                                state.editing = null
                                state.choosingTemporary = spec
                            }
                        }
                        if (spec != null) {
                            val paused = spec.file.name in runtime.widgets.power.paused
                            EditAction(stringResource(if (paused) R.string.home_widget_resume else R.string.home_widget_pause)) {
                                runtime.widgets.setRefreshesPaused(spec, !paused)
                            }
                            EditAction(stringResource(R.string.home_widget_usage)) {
                                state.editing = null
                                state.reviewing = spec
                            }
                            EditAction(stringResource(R.string.home_widget_permissions)) {
                                state.editing = null
                                state.permissionsFor = spec
                            }
                            EditAction(stringResource(R.string.home_widget_reload)) {
                                state.editing = null
                                engine.coldReload(spec)
                            }
                        }
                        if (item is AndroidWidgetItem && runtime.androidWidgets.canConfigure(item.id)) {
                            EditAction(stringResource(R.string.home_android_widget_configure)) {
                                state.editing = null
                                state.onConfigureAndroidWidget(item)
                            }
                        }
                        if (item is WidgetItem || item is AndroidWidgetItem) {
                            EditAction(stringResource(R.string.home_stack)) {
                                state.editing = null
                                state.stackTarget = item
                            }
                        }
                        if (item is StackItem) {
                            EditAction(stringResource(R.string.home_stack_add)) {
                                state.editing = null
                                state.stackTarget = item
                            }
                            if (item.members.size > 1) {
                                EditAction(stringResource(R.string.home_stack_unstack)) {
                                    state.editing = null
                                    engine.unstackMember(item.id, item.activeIndex)
                                }
                                EditAction(stringResource(R.string.home_stack_remove_item), Palette.red) {
                                    engine.removeFromStack(item.id, item.activeIndex)
                                }
                            }
                            val activeMember = item.activeMember
                            if (activeMember is AndroidWidgetItem && runtime.androidWidgets.canConfigure(activeMember.id)) {
                                EditAction(stringResource(R.string.home_android_widget_configure)) {
                                    state.editing = null
                                    state.onConfigureAndroidWidget(activeMember)
                                }
                            }
                        }
                        EditAction(stringResource(R.string.home_remove), Palette.red) { remove(item) }
                    }
                } }
            },
            // Compose skips a function of its own when its tile didn't change; a lambda's body here would run for every tile.
            quick = engine.quickView,
            preview = { item ->
                (item as? WidgetItem)?.spec?.let { spec ->
                    engine.instance(spec)?.let { QuickViewPopup(spec, it, onClose = engine::closeQuickView, onExpand = engine::expandQuickView) }
                }
            },
            render = { item, placed, selected -> HomeTile(item, placed, selected, runtime, state, arrange, turned, linuxState) },
            room = if (LauncherStyle.recentApps && side == null) stripRoom(runtime, vertical = false) else 0.dp,
            turned = turned,
            side = side,
            per = per,
            onLongPressEmpty = { state.homeMenuOpen = true },
            onDoubleTap = doubleTap,
            feed = { page ->
                val agent = runtime.agents.default?.name
                LauncherDirection {
                PageInvite(
                    stringResource(R.string.home_face_invite_title),
                    agent?.let { stringResource(R.string.home_face_invite_text, it) } ?: stringResource(R.string.home_face_invite_text_no_agent),
                    agent,
                    onBrowse = { state.show(SettingsPage.FaceStore) },
                ) {
                    runtime.whenLinux({ state.withAgent(runtime, resources.getString(R.string.agent_title_new_face)) { newOwlPrompt(OwlKind.Face, page) } }, unavailable = { state.show(SettingsPage.Linux) })
                }
                }
            },
            invite = {
                val agent = runtime.agents.default?.name
                LauncherDirection {
                PageInvite(
                    stringResource(R.string.home_widget_invite_title),
                    agent?.let { stringResource(R.string.home_widget_invite_text, it) } ?: stringResource(R.string.home_widget_invite_text_no_agent),
                    agent,
                    onBrowse = { state.show(SettingsPage.Store) },
                ) {
                    runtime.whenLinux({ state.withAgent(runtime, resources.getString(R.string.agent_title_new_widget)) { newOwlPrompt(OwlKind.Widget) } }, unavailable = { state.show(SettingsPage.Linux) })
                }
                }
            },
            onNoRoom = { item ->
                val turn = engine.placedOnPhone(item)
                val page = engine.moveToFreePage(item)
                if (turn) showPage = page
            },
            onMove = { item, page ->
                engine.moveToPage(item, page)
                showPage = page
            },
            onGroup = { app, target -> engine.shortcuts.group(app, target) },
            onReorder = { app, before -> engine.shortcuts.moveBefore(app.key, before) },
            onRenameFolder = { folder, name -> engine.shortcuts.rename(folder.key, name) },
            onDropAppToFolder = { folder, app ->
                engine.shortcuts.addAppToFolder(folder.key, app.packageName, app.label, app.componentName, app.userId, app.profile)
            },
        )
        }
    }
    }

    BuiltInTerminalTiles(
        runtime = runtime,
        tiles = terminals,
        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 12.dp),
    )

    // Over the pages, so a widget that covers the tile area can't cover the way out.
    if (terminals.locked) {
        LockCue(
            face = faceShowing,
            onUnlock = terminals::unlock,
        )
    }

    if (extraKeys) {
        ExtraKeys(
            runtime,
            Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .onGloballyPositioned {
                    terminals.extraKeys = it.boundsInWindow()
                    terminals.extraKeysHeight = it.size.height.toFloat()
                },
        )
    }

    renaming?.let { spec ->
        dev.omalauncher.ui.TextDialog(
            stringResource(R.string.files_rename),
            spec.file.name,
            stringResource(R.string.files_rename),
            onDismiss = { renaming = null },
        ) { newName ->
            renaming = null
            scope.launch { engine.renameWidget(spec, newName) }
        }
    }

    }
}

@Composable
private fun PageInvite(
    title: String,
    text: String,
    agent: String?,
    onBrowse: () -> Unit,
    onCreate: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .frame(1.dp, Palette.border, Palette.background.copy(alpha = 0.85f))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(title, style = Mono.copy(color = Palette.accent))
            BasicText(text, style = Mono)
            Column(Modifier.offset(x = (-8).dp)) {
                BracketAction(createWithLabel(agent), Palette.accent, onClick = onCreate)
                BracketAction(stringResource(R.string.home_browse_store), Palette.accent, onClick = onBrowse)
            }
        }
    }
}

@Composable
internal fun createWithLabel(agent: String?): String =
    agent?.let { stringResource(R.string.home_create_with, it.lowercase()) } ?: stringResource(R.string.home_create_with_an_agent)

internal fun pagerPages(
    pages: List<Int>,
    lastEmpty: Boolean,
    emptyPageLeft: Boolean,
    emptyPageRight: Boolean,
): List<Int> {
    val withFace = if (emptyPageLeft) listOf(minOf(pages.first(), FACE_PAGE + 1) - 1) + pages else pages
    return if (!emptyPageRight || lastEmpty) withFace else withFace + (withFace.last() + 1)
}

internal fun homePageIn(
    pages: List<Int>,
    wanted: Int,
): Int = pages.firstOrNull { it >= wanted } ?: pages.last()

internal fun pageAfter(
    current: Int,
    step: Int,
    count: Int,
): Int = (current + step).coerceIn(0, (count - 1).coerceAtLeast(0))

internal fun slotsOf(
    pages: List<Int>,
    per: Int,
    full: (Int) -> Boolean,
): List<List<Int>> {
    if (per == 1) return pages.map { listOf(it) }
    val slots = ArrayList<List<Int>>()
    var i = 0
    while (i < pages.size) {
        val page = pages[i]
        val next = pages.getOrNull(i + 1)
        slots +=
            when {
                full(page) -> listOf(page)
                next == null -> listOf(page, page + 1)
                full(next) -> listOf(page)
                else -> listOf(page, next).also { i++ }
            }
        i++
    }
    return slots
}

internal fun barShift(
    full: List<Boolean>,
    position: Float,
): Float {
    val left = kotlin.math.floor(position).toInt()
    val f = position - left
    val leftFull = full.getOrElse(left) { false }
    val rightFull = full.getOrElse(left + 1) { leftFull }
    return when {
        !leftFull && !rightFull -> 0f
        !leftFull -> -f
        !rightFull -> 1f - f
        else -> 1f
    }
}

@Composable
private fun OnPage(
    pager: PagerState,
    vararg keys: Any?,
    block: suspend CoroutineScope.() -> Unit,
) {
    LaunchedEffect(pager.currentPage, *keys, block = block)
}

@Composable
private fun HomeTile(
    item: HomeItem,
    placed: Modifier,
    selected: Boolean,
    runtime: Runtime,
    state: LauncherState,
    arrange: Arrange,
    turned: Boolean,
    linuxState: LinuxPhase,
    stackInert: Boolean = false,
    onStackLongPress: (() -> Unit)? = null,
) {
    val engine = runtime.widgets
    val terminals = runtime.terminals
    val density = LocalDensity.current
    val resources = LocalResources.current
    val open: () -> Unit =
        when (item) {
            is WidgetItem -> { -> if (!stackInert) engine.tap(item.spec) }
            is Shortcut -> { ->
                if (!stackInert) {
                    arrange.folder = null
                    runtime.open(item)
                }
            }
            is Folder -> { -> if (!stackInert) arrange.folder = item.key }
            is AndroidWidgetItem, is StackItem -> { -> }
        }
    var keyed by remember(item.key) { mutableStateOf(false) }
    val dot by remember(item, runtime) {
        derivedStateOf {
            when (item) {
                is Shortcut -> runtime.hasDot(item)
                is Folder -> item.apps.any(runtime::hasDot)
                is WidgetItem, is AndroidWidgetItem, is StackItem -> false
            }
        }
    }
    val inside = remember(item.key) { FocusRequester() }
    val keyOpen: () -> Unit = if (item is WidgetItem && item.spec.program?.onTap == null) { { inside.requestFocus() } } else open
    val tile = placed.passesKeys(state.homeEntry).keyActivated(keyOpen, { state.editing = item.key }, inside) { keyed = it.hasFocus }
    val highlighted = selected || keyed
    when (item) {
        is WidgetItem -> {
            val instance = engine.instance(item.spec)
            val typing = instance != null && terminals.typingIn(instance)
            WidgetTile(
                spec = item.spec,
                instance = engine.instance(item.spec),
                cells = (if (item.isFace) engine.layout.grid else engine.layout.cell(item.key)?.let { it.w to it.h })?.let { (w, h) -> if (turned) h to w else w to h },
                focused = highlighted || (typing && !item.isFace),
                keyboard = if (typing && item.isFace) terminals.cut else 0f,
                modifier =
                    if (typing && item.isFace) {
                        tile.onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                    } else if (typing) {
                        tile
                            .onGloballyPositioned { terminals.tile = it.boundsInWindow().translate(0f, terminals.lift) }
                            .padding(bottom = with(density) { terminals.cut.toDp() })
                    } else {
                        tile
                    },
                onTap = open,
                needs = engine.missing[item.spec.file.name].orEmpty(),
                install = engine.installs[item.spec.file.name],
                onInstall = { engine.installDependencies(item.spec) },
                waitsForLinux = if (engine.waitsForLinux(item.spec)) linuxState else null,
                onInstallLinux = { if (linuxState == LinuxPhase.Stopped && !runtime.linuxStopped) runtime.startOnDemand() else state.show(SettingsPage.Linux) },
                onFix = { log -> state.withAgent(runtime, resources.getString(R.string.agent_title_fix, item.spec.name)) { fixDependenciesPrompt(item.spec, log) } },
                recovery =
                    WidgetRecovery(
                        health = engine.health(item.spec),
                        restorable = item.spec.restorable,
                        edit = { state.withAgent(runtime, resources.getString(R.string.agent_title_edit, item.spec.name)) { editWidgetPrompt(item.spec) } },
                        retry = { engine.retry(item.spec) },
                        restore = { engine.restore(item.spec) },
                        disable = { engine.disable(item.spec) },
                        tryOnce = { engine.tryOnce(item.spec) },
                    ),
            )
        }
        is Shortcut -> {
            val launchKey = item.launchKey()
            val surface = if (item.folder != null) "folder" else "home"
            val shortcutView = LocalView.current
            val displayId = shortcutView.display?.displayId ?: 0
            val gen = runtime.androidApps.openAnimation.bounds.currentGeneration(displayId)
            val positioned =
                if (launchKey != null) {
                    tile.onGloballyPositioned { coords ->
                        val b = coords.boundsInWindow()
                        runtime.androidApps.openAnimation.bounds.record(
                            launchKey,
                            dev.omalauncher.apps.BoundRect.fromFloats(b.left, b.top, b.right, b.bottom),
                            surface,
                            displayId,
                            gen,
                        )
                    }
                } else {
                    tile
                }
            ShortcutTile(
                shortcut = item,
                label = runtime.shortcutLabel(item),
                icon = runtime.shortcutIcon(item, LauncherStyle.monochromeIcons),
                focused = highlighted,
                modifier = positioned,
                onTap = open,
                paused = runtime.androidApps.paused(item.profile),
                clone = runtime.androidApps.cloned(item.profile),
                dot = dot,
            )
        }
        is Folder ->
            FolderTile(
                folder = item,
                icons = item.apps.take(4).map { runtime.shortcutIcon(it, LauncherStyle.monochromeIcons) },
                labels = item.apps.take(4).map { runtime.shortcutLabel(it) },
                focused = highlighted,
                modifier = tile,
                onTap = open,
                dot = dot,
            )
        is AndroidWidgetItem ->
            AndroidWidgetTile(
                item = item,
                androidWidgets = runtime.androidWidgets,
                providerInstalled = engine.androidWidgetInfo(item.provider, item.profile) != null,
                focused = highlighted,
                inert = stackInert || selected || terminals.locked || engine.home.lock.locked,
                onLongPress = onStackLongPress ?: { if (!engine.home.lock.locked) state.editing = item.key },
                onRebind = { state.onRebindAndroidWidget(item) },
                modifier = tile,
            )
        is StackItem ->
            StackTile(
                item = item,
                focused = highlighted,
                inert = selected || terminals.locked || engine.home.lock.locked,
                onActiveChanged = { engine.setStackActive(item.id, it) },
                modifier = tile,
            ) { member, memberMod, memberActive ->
                HomeTile(
                    item = member,
                    placed = memberMod,
                    selected = false,
                    runtime = runtime,
                    state = state,
                    arrange = arrange,
                    turned = turned,
                    linuxState = linuxState,
                    stackInert = !memberActive || selected || terminals.locked || engine.home.lock.locked,
                    onStackLongPress = { if (!engine.home.lock.locked) state.editing = item.key },
                )
            }
    }
}

enum class LinuxPhase {
    Checking,
    Installing,
    Installed,

    Stopped,

    Absent,
}

@Composable
fun linuxPhase(runtime: Runtime): LinuxPhase {
    val bootstrap = runtime.bootstrap
    val phases = remember(bootstrap) { bootstrap.state.phases() }
    val initial = remember(bootstrap) { linuxPhase(bootstrap.state.value) }
    return phases.collectAsState(initial).value.started(
        stopped = runtime.linuxStopped,
        running = runtime.linuxRunning,
        starting = runtime.linuxStarting,
    )
}

internal fun LinuxPhase.started(
    stopped: Boolean,
    running: Boolean,
    starting: Boolean,
): LinuxPhase =
    when {
        this != LinuxPhase.Installed -> this
        stopped -> LinuxPhase.Stopped
        running -> LinuxPhase.Installed
        starting -> LinuxPhase.Checking
        else -> LinuxPhase.Stopped
    }

internal fun Flow<LinuxState>.phases(): Flow<LinuxPhase> = map(::linuxPhase).distinctUntilChanged()

private fun linuxPhase(state: LinuxState) =
    when (state) {
        LinuxState.Checking -> LinuxPhase.Checking
        is LinuxState.Installing -> LinuxPhase.Installing
        LinuxState.Installed -> LinuxPhase.Installed
        LinuxState.NotInstalled, is LinuxState.Failed, LinuxState.Removing -> LinuxPhase.Absent
    }
