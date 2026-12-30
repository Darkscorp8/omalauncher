package dev.omalauncher.ui.home

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalDensity
import dev.omalauncher.apps.HomeTransitionPhase
import dev.omalauncher.ui.EffectTier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import dev.omalauncher.ui.bubble.BubbleLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.omalauncher.linux.ComputerLink
import dev.omalauncher.ui.settings.LinkComputerScreen
import dev.omalauncher.Runtime
import dev.omalauncher.theme.HomeBackdrop
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.HomeStore
import dev.omalauncher.widgets.render.AccessRequests
import dev.omalauncher.widgets.render.LocalAccessRequests
import dev.omalauncher.widgets.checkSecretsPrompt
import dev.omalauncher.widgets.editWidgetPrompt
import dev.omalauncher.widgets.publishWidgetPrompt
import dev.omalauncher.widgets.reviewSharedWidgetPrompt
import dev.omalauncher.widgets.render.Backdrop
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.widgets.render.LocalBackdrop
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalInputFocus
import dev.omalauncher.widgets.render.LocalMenuOpened
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.EffectFloor
import dev.omalauncher.ui.EffectFrames
import dev.omalauncher.ui.EffectGovernor
import dev.omalauncher.ui.EffectQuality
import dev.omalauncher.ui.LocalEffectQuality
import dev.omalauncher.ui.rememberReduceMotion
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.PanelGap
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.settings.SetupScreen
import dev.omalauncher.ui.settings.style.LookImportDialog
import dev.omalauncher.ui.store.AddSource
import dev.omalauncher.ui.store.ShareWidgetScreen
import dev.omalauncher.ui.store.SharedWidgetScreen
import dev.omalauncher.graphics.drawWallpaper
import dev.omalauncher.apps.AppHandlers
import dev.omalauncher.apps.AppHit
import dev.omalauncher.apps.shortcutMenu
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiPlural
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.omalauncher.apps.open
import dev.omalauncher.apps.opensAnimated
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.keysRoot
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.screenBackground
import androidx.compose.foundation.background

@Composable
fun LauncherRoot(
    runtime: Runtime,
    state: LauncherState,
) {
    state.bindScope()
    val actions = remember(runtime, state) { LauncherActions(runtime, state) }
    val ready = runtime.launcherReady
    val backdrop = if (ready) runtime.themes.homeBackdrop() else HomeBackdrop.OWN_COLOR
    Box(
        Modifier
            .fillMaxSize()
            .then(if (backdrop == HomeBackdrop.OWN_COLOR) Modifier.screenBackground() else Modifier)
            .keysRoot()
            .then(if (ready) Modifier.finishDrawerGestureAtRoot(state) else Modifier),
    ) {
        if (backdrop == HomeBackdrop.ANDROID && LauncherStyle.homeBackgroundDim > 0.0) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = LauncherStyle.homeBackgroundDim.toFloat())))
        }
        if (ready) {
            val access = remember(runtime, state) { AccessRequests(runtime.widgets.permissions) { id -> state.permissionsFor = runtime.widgets.specs.firstOrNull { it.id == id } } }
            val wallpaper = remember(runtime, state) { Backdrop({ runtime.themes.backdrop }, { state.wallpaperOffset }) }
            CompositionLocalProvider(LocalAccessRequests provides access, LocalBackdrop provides wallpaper) {
                DesktopScreen(runtime, state, actions)
            }
        } else {
            SetupScreen(runtime)
        }
    }
}

@Composable
private fun DesktopScreen(
    runtime: Runtime,
    state: LauncherState,
    actions: LauncherActions,
) {
    val resources = LocalResources.current
    val context = LocalContext.current
    runtime.currentHomePage = { state.currentPage }
    runtime.onWorkspacePageRestored = { page -> state.requestedPage = page }
    var restoreItems by remember {
        mutableStateOf(
            if (runtime.workspaceSession.hasPendingAfterRestart()) runtime.resolveSessionRestoreCandidates() else emptyList(),
        )
    }
    BackHandler {
        when {
            state.shared != null -> state.shared = null
            state.sharing != null -> state.sharing = null
            state.reviewing != null -> state.reviewing = null
            state.permissionsFor != null -> state.permissionsFor = null
            state.choosingTemporary != null -> state.choosingTemporary = null
            runtime.widgets.quickView != null -> runtime.widgets.closeQuickView()
            runtime.widgets.openScreen != null -> runtime.widgets.openScreen = null
            state.pulled != null -> state.closePull()
            else -> state.close()
        }
    }

    if (runtime.themes.homeBackdrop() == HomeBackdrop.OWN_IMAGE) {
        runtime.themes.wallpaper?.let { bmp ->
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                drawWallpaper(bmp, state.wallpaperOffset)
            }
        }
    }
    if (!state.faceShowing) SystemBarFrames()
    val covered = remember(state) { { state.homeCovered || runtime.widgets.openScreen != null } }
    val governor = remember { EffectGovernor() }
    val power by runtime.powerState.state.collectAsState()
    val choice = runtime.widgets.power.choice
    LaunchedEffect(choice, power.savingFrames) { governor.setFloor(EffectFloor.of(choice, power.savingFrames)) }
    val frames by remember(state) { derivedStateOf { state.frameMotion } }
    EffectFrames(governor, frames)
    val reduceMotion = rememberReduceMotion()
    val quality = remember(governor.tier, reduceMotion) { EffectQuality(governor.tier, reduceMotion) }
    val openAnim = runtime.androidApps.openAnimation
    val activeTransition = openAnim.activeTransition
    val phase = openAnim.phase
    val homeTransitionProgress = remember { Animatable(0f) }
    LaunchedEffect(phase, activeTransition, quality.decorative) {
        val spec = activeTransition
        if (spec == null || !spec.enabled || !quality.decorative || phase == HomeTransitionPhase.IDLE) {
            homeTransitionProgress.snapTo(0f)
            if (phase == HomeTransitionPhase.RETURNING) openAnim.clearTransition()
            return@LaunchedEffect
        }
        when (phase) {
            HomeTransitionPhase.LAUNCHING -> {
                homeTransitionProgress.animateTo(1f, tween(spec.durationMs))
            }
            HomeTransitionPhase.RETURNING -> {
                homeTransitionProgress.snapTo(1f)
                homeTransitionProgress.animateTo(0f, tween(spec.durationMs))
                openAnim.clearTransition()
            }
            HomeTransitionPhase.IDLE -> Unit
        }
    }
    val density = LocalDensity.current
    val blurRadius = activeTransition?.blurRadiusDp?.takeIf { quality.tier == EffectTier.FULL && quality.decorative }
    val dim = activeTransition?.dimAlpha?.takeIf { quality.decorative }
    val transitionVisuals =
        remember(homeTransitionProgress, density, blurRadius, dim) {
            HomeTransitionVisuals(density, blurRadius, dim) { homeTransitionProgress.value }
        }
    val homeModifier =
        if (Build.VERSION.SDK_INT >= 31 && transitionVisuals.blurVisible.value) {
            Modifier.fillMaxSize().graphicsLayer {
                val blurPx = transitionVisuals.blurPx()
                renderEffect =
                    if (blurPx > HOME_BLUR_THRESHOLD) RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect() else null
            }
        } else {
            Modifier.fillMaxSize()
        }
    CompositionLocalProvider(LocalHomeCovered provides covered, LocalEffectQuality provides quality) {
        HomeScreen(runtime, state, actions, homeModifier)
    }
    if (transitionVisuals.dimVisible.value) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                val dimAlpha = transitionVisuals.dimAlpha()
                if (dimAlpha > HOME_DIM_THRESHOLD) drawRect(Color.Black.copy(alpha = dimAlpha))
            },
        )
    }

    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    val drawerOpen by remember(state) { derivedStateOf { state.drawer.value >= 1f } }
    LaunchedEffect(panelShown) { if (!panelShown) state.resetPrompt() }

    fun launch(hit: AppHit) {
        val staysUntilCovered = hit is AppHit.Linux && runtime.opensBuiltInTerminal(hit.app)
        if (!hit.opensAnimated && !staysUntilCovered) {
            state.query = ""
            state.closeNow()
        }
        hit.open(runtime)
    }

    val handlers =
        remember(runtime, state, resources) {
            AppHandlers(
                launch = ::launch,
                pin = { hit ->
                    when (hit) {
                        is AppHit.Linux -> runtime.widgets.shortcuts.addLinux(hit.app, state.currentPage)
                        is AppHit.Android -> runtime.widgets.shortcuts.addAndroid(hit.app, state.currentPage)
                        is AppHit.Shortcut -> runtime.widgets.shortcuts.addAndroidShortcut(hit.shortcut, state.currentPage)
                        is AppHit.Owl -> runtime.widgets.shortcuts.addOwl(hit.spec, state.currentPage)
                        is AppHit.Store -> runtime.widgets.shortcuts.addStore(hit.label, state.currentPage)
                    }
                    state.close()
                },
                info = { app ->
                    state.closeNow()
                    runtime.androidApps.openInfo(app)
                },
                uninstall = { app -> runtime.androidApps.uninstall(app) },
                archive = { app -> runtime.androidApps.archive(app) },
                hide = { app ->
                    runtime.androidApps.hidden.hide(app.key)
                    Toast.makeText(context, resources.getString(R.string.privacy_app_hidden, app.label), Toast.LENGTH_LONG).show()
                },
                uninstallLinux = { app, removal -> state.uninstalling = app to removal },
                remove = { shortcut ->
                    runtime.androidApps.remove(shortcut)
                    runtime.widgets.shortcuts.removeAndroidShortcut(shortcut)
                },
                shortcuts = { app -> shortcutMenu(runtime, app, page = { state.currentPage }, onOpen = state::closeNow, onPinned = state::close) },
                edit = { spec ->
                    if (!runtime.builtInTerminal) state.closeNow()
                    state.withAgent(runtime, resources.getString(R.string.agent_title_edit, spec.name)) { editWidgetPrompt(spec) }
                },
                voice = { spec ->
                    state.closeNow()
                    runtime.editByVoice(spec)
                },
                share = { spec ->
                    state.closeNow()
                    state.sharing = spec
                },
                removeOwl = { spec -> runtime.widgets.removeWidget(spec) },
            )
        }

    LaunchedEffect(state) { runtime.linuxWindowShown.collect { state.closeNow() } }
    LaunchedEffect(handlers) { runtime.widgets.appHandlers = handlers }

    val drawer by remember(runtime, state) { derivedStateOf { runtime.widgets.drawerPanel() } }
    val shownPanels by remember(state, drawer) {
        derivedStateOf { setOfNotNull(drawer?.takeIf { state.drawer.value > 0f }, state.pulled?.takeIf { state.pull.value > 0f }) }
    }
    LaunchedEffect(shownPanels) { runtime.widgets.shownPanels = shownPanels }
    LaunchedEffect(state) {
        runtime.widgets.panelCloses.collect { name ->
            if (name == state.pulled) state.closePull() else if (name == runtime.widgets.drawerPanel()) state.close()
        }
    }

    if (panelShown) {
        val opacity = drawer?.let { runtime.widgets.panelInstance(it)?.second?.panelOpacity() } ?: 0.97f
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = state.drawer.value.coerceAtMost(1f)
                    // A full-screen offscreen buffer each frame of the slide was most of a slow tablet's GPU time.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .screenBackground(alpha = opacity)
                .focusProperties { canFocus = false }
                .clickable { state.close() }
                .drawerSwipe(state),
        )
    }
    val locked = runtime.terminals.locked
    val side = homeSide()
    val railShown = side != null && !panelShown
    if (side != null && railShown && !runtime.terminals.typing) {
        LeftToRight {
            SideRail(runtime, state, handlers, side, Modifier.fillMaxSize().graphicsLayer { translationX = state.barShift() * size.width }.safePadding().lockedTaps(locked))
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .safePadding()
            .imePadding()
            .then(if (side != null) Modifier.wrapContentWidth().widthIn(max = ReadingWidth) else Modifier),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val slide =
                Modifier.graphicsLayer {
                    val progress = state.drawer.value
                    alpha = progress.coerceAtMost(1f)
                    // ModulateAlpha took a Galaxy Tab A8's slide from 40 ms a frame to 21.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    translationY = (1f - progress) * size.height * 0.6f
                }
            val release = remember(state) { { state.promptRequest = PromptRequest.Release } }
            // Composing and measuring the drawer's list on each opening held a Galaxy Tab A8's first frame for 120-220 ms.
            var drawerKept by remember(drawer) { mutableStateOf(false) }
            LaunchedEffect(drawer, panelShown) {
                if (!panelShown) {
                    delay(DRAWER_AHEAD_MS)
                    snapshotFlow { state.homeMoving() }.first { !it }
                }
                drawerKept = true
            }
            val panel = drawer
            if ((panelShown || drawerKept) && panel != null) {
                val keys = if (panelShown) Modifier.holdsKeys(enters = false, traps = false) else Modifier
                val hidden = remember(state) { { state.drawer.value <= 0.01f || !state.showsDrawerResults } }
                CompositionLocalProvider(LocalMenuOpened provides release) {
                    UpPanel(runtime, state, panel, hidden, Modifier.placedWhile { panelShown && state.showsDrawerResults }.then(slide).then(keys))
                }
            }
            if (!panelShown) RemovedBar(runtime, state, Modifier.align(Alignment.BottomCenter))
        }
        if (!railShown && !state.namingFolder && (!runtime.terminals.typing || runtime.terminals.keyboardLeaving)) {
            Column(Modifier.graphicsLayer { if (!panelShown) translationX = state.barShift() * size.width }) {
                // Compose's focus search doesn't go between the strip and home's tiles.
                if (LauncherStyle.recentApps && !drawerOpen) {
                    RecentStrip(
                        runtime,
                        Modifier
                            .leavesWith(state)
                            .homeSwipe(runtime, state, actions, enabled = !locked)
                            .lockedTaps(locked)
                            .focusRequester(state.stripEntry)
                            .focusGroup(),
                        home = state.homeEntry,
                    )
                }
                CompositionLocalProvider(LocalEffectQuality provides quality) {
                    PromptBar(runtime, state, modifier = Modifier.homeSwipe(runtime, state, actions, enabled = !locked).lockedTaps(locked))
                }
            }
        }
    }

    if (!panelShown) {
        val terminals = runtime.terminals
        BubbleLayer(
            runtime.bubbles,
            Modifier.safePadding(),
            keepClear = if (terminals.extraKeysShown()) with(LocalDensity.current) { terminals.extraKeysHeight.toDp() } else 0.dp,
        )
    }
    TerminalCloseConfirm(runtime.terminals)
    HomeMenu(runtime, state)
    WidgetCatalog(runtime, state)
    TileLookEditor(runtime, state)
    AndroidWidgetPicker(runtime, state)
    PulledPanel(runtime, state)
    ThemesOverlay(runtime, state)
    FileErrors(listOf(StyleStore.FILE to runtime.style.errors, HomeStore.FILE to runtime.widgets.home.errors) + runtime.gestureProblems())
    if (restoreItems.isNotEmpty()) {
        SessionRestoreDialog(
            items = restoreItems,
            onReopen = { selected ->
                runtime.reopenRestoreItems(selected)
                restoreItems = emptyList()
            },
            onSkip = {
                runtime.workspaceSession.markHandledForSession()
                restoreItems = emptyList()
            },
        )
    }
}

@Composable
private fun FileErrors(files: List<Pair<String, List<String>>>) {
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    val shown = files.map { (name, errors) -> name to errors.filterNot { "$name: $it" in hidden } }.filter { it.second.isNotEmpty() }
    if (shown.isEmpty()) return
    Box(Modifier.fillMaxSize().safePadding().padding(PanelGap), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = ReadingWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
            for ((name, errors) in shown) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .framed(FrameLine.Danger, 2.dp, FrameFill.Background, radius = 16.dp)
                        .clickable { hidden = hidden + errors.map { "$name: $it" } }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(uiPlural(R.plurals.home_file_problems, errors.size, name, errors.size), tone = TextTone.Danger, verbatim = true)
                    for (line in errors.take(MAX_ERRORS)) BasicText(line, style = Mono.copy(fontSize = TextSize.Small))
                    val more = errors.size - MAX_ERRORS
                    Text(
                        if (more > 0) pluralStringResource(R.plurals.home_file_problems_more, more, more) else stringResource(R.string.home_file_problems_hide),
                        tone = TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
            }
        }
    }
}

private const val MAX_ERRORS = 3

private const val DRAWER_AHEAD_MS = 3_000L

@Composable
private fun ThemesOverlay(
    runtime: Runtime,
    state: LauncherState,
) {
    val resources = LocalResources.current
    runtime.widgets.screenInstance()?.let { (spec, inst) ->
        CompositionLocalProvider(LocalInputFocus provides true) {
            WidgetScreenPanel(spec, inst, onDismiss = { runtime.widgets.openScreen = null })
        }
    }
    state.stackTarget?.let { target ->
        StackMemberPicker(
            target = target,
            runtime = runtime,
            onPickItem = { picked ->
                runtime.widgets.stackItems(target, picked)
                state.stackTarget = null
            },
            onPickAndroidWidget = {
                state.pendingStackTarget = target
                state.stackTarget = null
                state.pickingAndroidWidget = true
            },
            onDismiss = { state.stackTarget = null },
        )
    }
    state.shared?.let { link ->
        if (ComputerLink.Invite.isInvite(link)) {
            LinkComputerScreen(runtime, link, onDismiss = { state.shared = null })
            return@let
        }
        SharedWidgetScreen(
            runtime.widgets,
            link,
            state.currentPage,
            onReview = { path -> state.withAgent(runtime, resources.getString(R.string.agent_title_review_widget)) { reviewSharedWidgetPrompt(path) } },
            onDismiss = { state.shared = null },
        )
    }
    state.sourceAsked?.let { link ->
        AddSource(runtime.widgets.sources, link) {
            state.sourceAsked = null
            for (market in runtime.widgets.markets) market.forgetRefresh()
        }
    }
    state.importedLook?.let { review ->
        LookImportDialog(runtime, review, onDone = { state.importedLook = null })
    }
    state.uninstalling?.let { (app, removal) ->
        UninstallLinuxDialog(app, removal, onDismiss = { state.uninstalling = null }) {
            state.uninstalling = null
            runtime.uninstall(app, removal)
        }
    }
    state.sharing?.let { spec ->
        ShareWidgetScreen(
            spec,
            // Only your own: a widget from the store or from someone else isn't yours to submit.
            onPublish =
                if (!runtime.widgets.isOwnWidget(spec)) {
                    null
                } else {
                    {
                        state.sharing = null
                        state.withAgent(runtime, resources.getString(R.string.agent_title_publish, spec.name)) { publishWidgetPrompt(spec) }
                    }
                },
            onCheck = {
                state.sharing = null
                state.withAgent(runtime, resources.getString(R.string.agent_title_check, spec.name)) { checkSecretsPrompt(spec) }
            },
            onDismiss = { state.sharing = null },
        )
    }
    state.reviewing?.let { spec ->
        WidgetUsageDialog(spec.name, runtime.widgets.usage(spec), onDismiss = { state.reviewing = null })
    }
    state.permissionsFor?.let { spec ->
        val hasPorts =
            spec.program?.inputs?.isNotEmpty() == true ||
                spec.program?.outputs?.isNotEmpty() == true ||
                runtime.widgets.connections.forWidget(spec.id).isNotEmpty()
        WidgetPermissionsDialog(
            spec,
            runtime.widgets.permissions,
            runtime.capabilities,
            onConnections =
                if (hasPorts) {
                    {
                        state.permissionsFor = null
                        state.connectionsFor = spec
                    }
                } else {
                    null
                },
            onDismiss = { state.permissionsFor = null },
        )
    }
    state.connectionsFor?.let { spec ->
        WidgetConnectionsDialog(
            spec = spec,
            specs = runtime.widgets.specs,
            connections = runtime.widgets.connections,
            permissions = runtime.widgets.permissions,
            onDismiss = { state.connectionsFor = null },
        )
    }
    state.choosingTemporary?.let { spec ->
        TemporaryDurationDialog(
            spec.name,
            onPick = {
                runtime.widgets.showTemporarily(spec, it)
                state.choosingTemporary = null
            },
            onDismiss = { state.choosingTemporary = null },
        )
    }
}

@Composable
private fun Modifier.safePadding() = windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))

@Composable
private fun SystemBarFrames() {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val status = WindowInsets.statusBars
    val nav = WindowInsets.navigationBars
    with(density) {
        val top = status.getTop(density).toDp()
        val bottom = nav.getBottom(density).toDp()
        // Three-button navigation stands at a side in a phone's landscape.
        val left = nav.getLeft(density, direction).toDp()
        val right = nav.getRight(density, direction).toDp()
        val status = Style.STATUS_BAR
        val navigation = Style.NAVIGATION_BAR
        Box(Modifier.fillMaxSize()) {
            fun Dp.band() = takeIf { it >= 8.dp }
            val across = Modifier.fillMaxWidth()
            top.band()?.let { Band(across.align(Alignment.TopCenter).height(it), status) { w -> Rect(0f, size.height - w, size.width, size.height) } }
            bottom.band()?.let { Band(across.align(Alignment.BottomCenter).height(it), navigation) { w -> Rect(0f, 0f, size.width, w) } }
            val between = Modifier.fillMaxSize().padding(top = top + EdgeGap, bottom = bottom + EdgeGap)
            left.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Left).width(it), navigation) { w -> Rect(size.width - w, 0f, size.width, size.height) } }
            right.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Right).width(it), navigation) { w -> Rect(0f, 0f, w, size.height) } }
        }
    }
}

@Composable
private fun Band(
    modifier: Modifier,
    bar: Style.Bar,
    line: DrawScope.(width: Float) -> Rect,
) {
    val fill = LauncherStyle.barFill(bar) ?: return
    val border = LauncherStyle.barLine(bar)
    val width = LauncherStyle.barLineWidth(bar)
    Box(
        modifier.background(fill).drawBehind {
            if (border == null || width == 0.dp) return@drawBehind
            val r = line(width.toPx())
            drawRect(border, r.topLeft, r.size)
        },
    )
}

@Composable
internal fun Modifier.placedWhile(shown: () -> Boolean): Modifier {
    val kept = remember { arrayOfNulls<Constraints>(1) }
    return layout { measurable, constraints ->
        val show = shown()
        if (show || kept[0] == null) kept[0] = constraints
        val placeable = measurable.measure(kept[0]!!)
        layout(constraints.constrainWidth(placeable.width), constraints.constrainHeight(placeable.height)) {
            if (show) placeable.place(0, 0)
        }
    }
}

private fun Modifier.leavesWith(state: LauncherState): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = if (state.drawer.value > 0.01f) 0 else placeable.height
        layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
    }.graphicsLayer {
        val out = (state.drawer.value * 2f).coerceIn(0f, 1f)
        alpha = 1f - out
        translationY = out * size.height
    }
