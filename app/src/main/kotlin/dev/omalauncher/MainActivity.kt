package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.widgets.render.BrowserPages
import dev.omalauncher.ui.ImagePicker
import dev.omalauncher.ui.WidgetAsks
import dev.omalauncher.theme.LookImports
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.InputRouter
import dev.omalauncher.ui.KeyRouteRequest
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.system.RestoreEnvironment
import dev.omalauncher.ui.RoutingDecision
import dev.omalauncher.system.UiDestination
import dev.omalauncher.system.UiRestorer
import dev.omalauncher.system.WidgetTarget
import dev.omalauncher.ui.keyPressed
import dev.omalauncher.ui.keysFocused
import dev.omalauncher.ui.keysStartAgain
import dev.omalauncher.ui.movesFocus
import dev.omalauncher.ui.home.homePageIn
import dev.omalauncher.ui.home.panelOf
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.SystemBarsEffect
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.showStatusBar
import dev.omalauncher.ui.home.LauncherRoot
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.ui.home.PromptRequest
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.backup.Backup
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.system.Coalesced

class MainActivity : ComponentActivity() {
    private lateinit var runtime: Runtime

    private val isHome get() = ::runtime.isInitialized
    private val state = LauncherState()
    private val imagePicker = ImagePicker(this) { runtime }
    private val asks = WidgetAsks(this)
    private val staleTasks = Coalesced(lifecycleScope) { removeStaleWindowTasks() }
    private var pendingAndroidWidget: dev.omalauncher.widgets.android.PendingAndroidWidgetBind? = null
    private var configuringAndroidWidget: Boolean = false
    private val bindWidgetLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val pending = pendingAndroidWidget ?: return@registerForActivityResult
            if (result.resultCode == RESULT_OK) {
                if (runtime.androidWidgets.needsConfigure(pending.appWidgetId)) {
                    if (!runtime.androidWidgets.startConfigure(this, pending.appWidgetId, REQUEST_CONFIGURE_WIDGET)) {
                        finishAndroidWidgetBind(pending)
                    }
                } else {
                    finishAndroidWidgetBind(pending)
                }
            } else {
                runtime.androidWidgets.cancelBind(pending.appWidgetId)
                pendingAndroidWidget = null
            }
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, Android gives the process a plain Application, and Home starts this activity in it anyway.
        if (application !is App) {
            finish()
            return
        }
        if ((application as App).starting) {
            startActivity(Intent(this, StartingActivity::class.java))
            finish()
            return
        }
        if ((application as App).safeMode) {
            startActivity(Intent(this, SafeModeActivity::class.java))
            finish()
            return
        }
        runtime = (application as App).runtime
        applySystemBars(this, Palette.isLight)
        runtime.start()
        runtime.wm.windowLost = staleTasks::request
        state.onSettings = { page, homePage -> runtime.openSettings(page, homePage) }
        state.onAddAndroidWidget = ::startAndroidWidgetBind
        state.onRebindAndroidWidget = ::rebindAndroidWidget
        state.onConfigureAndroidWidget = ::configureAndroidWidget
        setContent {
            KeyIndicated { LauncherDirection { LauncherRoot(runtime, state) } }
            SystemBarsEffect(this@MainActivity)
            val fullScreen by remember { derivedStateOf { state.fullScreen && runtime.widgets.openScreen == null } }
            val statusBar = LauncherStyle.style[Style.STATUS_BAR_SHOWN] && !fullScreen
            LaunchedEffect(statusBar) { showStatusBar(this@MainActivity, statusBar) }
        }
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        val explicitLaunch = savedInstanceState == null && !fromHistory && (hasDebugExec(intent) || hasSharedWidget(intent) || hasLauncherWord(intent) || hasPinnedLinuxApp(intent))
        if (savedInstanceState == null && !fromHistory) {
            handleDebugExec(intent)
            handleSharedWidget(intent)
            handleSharedLook(intent)
            handleLauncherWord(intent)
            handlePinnedLinuxApp(intent)
        }
        if (!explicitLaunch) {
            state.pendingRestore = runtime.uiRestoration.load()
            if (state.pendingRestore?.destination != UiDestination.DRAWER) {
                runtime.drafts.peekPromptDraft()?.let { draft ->
                    state.query = draft.text
                    state.querySelection = TextRange(draft.selectionStart, draft.selectionEnd)
                }
            }
        }
        if (Backup.takeOutcomeToShow()) runtime.openSettings(SettingsPage.Backup)
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady }.first { it }
            withResumed { requestHomeRole() }
        }
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady && runtime.widgets.loaded }.first { it }
            val pending = state.pendingRestore ?: return@launch
            state.pendingRestore = null
            val widgets = runtime.widgets
            val env =
                RestoreEnvironment(
                    pages = widgets.pages,
                    homePage = homePageIn(widgets.pages, LauncherStyle.homePage),
                    widgets =
                        widgets.specs.map { spec ->
                            WidgetTarget(
                                id = spec.id,
                                fileName = spec.file.name,
                                hasScreen = widgets.instance(spec)?.program?.screen != null,
                                canQuickView = widgets.canQuickView(spec),
                                isPanel = spec.kind == OwlKind.Panel,
                                page = spec.page,
                            )
                        },
                    canOpenDrawer = widgets.drawerPanel() != null,
                )
            val resolved = UiRestorer.resolve(pending, env)
            state.applyRestored(resolved, widgets)
            if (UiRestorer.canRestoreFocus(pending, resolved, runtime.focus, window.decorView)) {
                runtime.focus.existingScope(window.decorView)?.activeTarget?.requestFocus?.invoke()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (isHome) persistUiState()
    }

    private fun persistUiState() {
        if (!runtime.launcherReady) return
        runtime.uiRestoration.save(state.snapshot(runtime.widgets, runtime.focus, window.decorView))
        if (state.drawer.value <= 0.01f && state.query.isNotEmpty()) {
            val sel = state.querySelection
            runtime.drafts.savePromptDraft(
                state.query,
                sel?.start ?: state.query.length,
                sel?.end ?: state.query.length,
            )
        }
    }

    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        val prefs = LauncherData.prefs(this)
        if (prefs.getBoolean("home_role_asked", false)) return
        prefs.edit { putBoolean("home_role_asked", true) }
        @Suppress("DEPRECATION")
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
    }

    private fun hasDebugExec(intent: Intent): Boolean =
        BuildConfig.DEBUG && (intent.hasExtra("exec") || intent.hasExtra("theme"))

    /** Debug builds: `--es exec foot`, or `--es theme kanagawa` (scripts/collage-captures.sh). */
    private fun handleDebugExec(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("exec")?.let { runtime.launchApp(it, GuestOwner.AppWindow(it.substringBefore(' '))) }
        intent.getStringExtra("theme")?.let { name ->
            lifecycleScope.launch {
                snapshotFlow { runtime.themes.loaded }.first { it }
                runtime.themes.themes.firstOrNull { it.name == name }?.let { runtime.themes.apply(it) }
                    ?: Log.w("debug", "no theme $name")
            }
        }
    }

    private fun hasSharedWidget(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_VIEW) return false
        val data = intent.data
        return intent.getStringExtra("widget") != null ||
            (data?.host == Share.HOST && data.path.orEmpty().startsWith(Share.PATH))
    }

    /** The store page's "open in Omalauncher" button can't keep a widget link's fragment: it passes the data as the `widget` extra. */
    private fun handleSharedWidget(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val data = intent.data
        val link =
            intent.getStringExtra("widget")
                ?: data?.takeIf { it.host == Share.HOST && it.path.orEmpty().startsWith(Share.PATH) }?.toString()
                ?: return
        state.shared = link
    }

    private fun handleSharedLook(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val uri = intent.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT } ?: return
        lifecycleScope.launch {
            state.importedLook = withContext(Dispatchers.IO) { LookImports.read(this@MainActivity, uri) }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val displayId = window.decorView.display?.displayId ?: 0
        if (hasFocus) {
            runtime.focus.claimWindowFocus(window.decorView, displayId, dev.omalauncher.system.SurfaceKind.HOME)
        } else {
            runtime.inputRouter.onFocusLost(window.decorView)
            runtime.focus.releaseWindowFocus(window.decorView)
        }
    }

    override fun onResume() {
        super.onResume()
        away = false
        runtime.androidApps.openAnimation.onHomeResumed()
        if (runtime.focus.releaseWaylandFocus(window.decorView)) runtime.wm.focus(null)
        runtime.keyboard.imagePicker = imagePicker
        asks.resumed(runtime)
        staleTasks.request()
        // Android shows pinned shortcuts only to the default home app.
        runtime.androidApps.checkShortcutAccess()
        lifecycleScope.launch { runtime.themes.refreshLiveWallpaper() }
    }

    /** Android's task list goes through the system for each task, a few ms each. */
    private suspend fun removeStaleWindowTasks() {
        val windows =
            withContext(Dispatchers.IO) {
                getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
                    val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: return@mapNotNull null
                    if (data.scheme == "omarchy" && data.host == "window") task to data.lastPathSegment else null
                }
            }
        val stale = windows.filter { (_, handle) -> runtime.wm.windowByHandle(handle) == null }.map { it.first }
        // Android throws on finishing a task that's already gone.
        if (stale.isNotEmpty()) withContext(Dispatchers.IO) { stale.forEach { runCatching { it.finishAndRemoveTask() } } }
    }

    private var away = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!isHome) return
        state.cancelPendingRestore()
        val nothingOpen =
            state.drawer.value == 0f && state.pulled == null && !state.homeMenuOpen && state.shared == null &&
                state.sharing == null && runtime.widgets.openScreen == null && runtime.widgets.quickView == null && state.editing == null
        val homePressed = !away && intent.hasCategory(Intent.CATEGORY_HOME)
        if (homePressed && nothingOpen) state.onHomeAgain()
        if (homePressed) {
            runtime.uiRestoration.clear()
            runtime.drafts.clearPromptDraft()
            state.query = ""
            state.querySelection = null
            runtime.terminals.deactivate()
            currentFocus?.let {
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
                it.clearFocus()
            }
        }
        state.close()
        if (!away) state.closePull()
        state.closeScreens()
        state.connectionsFor = null
        runtime.widgets.openScreen = null
        runtime.widgets.closeQuickView()
        state.editing = null
        handleDebugExec(intent)
        handleSharedWidget(intent)
        handleSharedLook(intent)
        handleLauncherWord(intent)
        handlePinnedLinuxApp(intent)
    }

    private fun hasPinnedLinuxApp(intent: Intent?): Boolean =
        runCatching { intent?.getStringExtra(dev.omalauncher.system.EXTRA_LINUX_APP_ID) }.getOrNull()?.isNotBlank() == true

    private fun handlePinnedLinuxApp(intent: Intent?) {
        val appId =
            runCatching { intent?.getStringExtra(dev.omalauncher.system.EXTRA_LINUX_APP_ID) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady && runtime.linuxApps.listed }.first { it }
            if (!runtime.launchPinnedLinuxApp(appId)) {
                if (!runtime.bootstrap.wanted) {
                    state.show(dev.omalauncher.SettingsPage.Linux)
                } else {
                    state.open()
                }
            }
        }
    }

    private fun hasLauncherWord(intent: Intent?): Boolean =
        runCatching {
            intent?.getStringExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD) ?: intent?.getStringExtra(dev.omalauncher.system.EXTRA_LAUNCHER_ACTION)
        }.getOrNull() != null

    private fun handleLauncherWord(intent: Intent?) {
        val raw =
            runCatching {
                intent?.getStringExtra(ProcessTextActivity.EXTRA_LAUNCHER_WORD) ?: intent?.getStringExtra(dev.omalauncher.system.EXTRA_LAUNCHER_ACTION)
            }.getOrNull() ?: return
        val word = dev.omalauncher.actions.LauncherWord.of(raw) ?: return
        dev.omalauncher.ui.home.LauncherActions(runtime, state).run(word)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        runtime.androidApps.openAnimation.touched(window.decorView, event)
        val decor = window.decorView
        val displayId = decor.display?.displayId ?: 0
        return InputRouter.dispatchMotion(runtime.inputRouter, decor, displayId, event) { super.dispatchTouchEvent(it) }
    }

    // Lint flags super.dispatchKeyEvent: ComponentActivity marks its override @RestrictTo, but Activity's is public API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val decor = window.decorView
        val displayId = decor.display?.displayId ?: 0
        if (event.action == KeyEvent.ACTION_DOWN) keyPressed(decor)
        val imeVisible = ViewCompat.getRootWindowInsets(decor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val decision =
            runtime.inputRouter.routeKey(
                request = KeyRouteRequest.from(decor, displayId, event, imeComposing = imeVisible && runtime.terminals.active == null && runtime.terminals.field != null),
                isGuestActive = { runtime.terminals.active != null },
                onShortcut = ::shortcut,
                onAltShortcut = { code ->
                    if (code == KeyEvent.KEYCODE_SPACE) {
                        state.toggle()
                        true
                    } else {
                        false
                    }
                },
                onGuestKey = { req -> req.event?.let(runtime.keyboard::handle) == true },
                onFocusRecovery = {
                    val homeEligible = !runtime.terminals.typing && runtime.widgets.openScreen == null && runtime.widgets.quickView == null
                    movesFocus(event.keyCode) &&
                        (keysStartAgain(decor) || !keysFocused(decor) && homeEligible && state.focusHome())
                },
            )
        if (decision != RoutingDecision.PASS_THROUGH) return true
        val arrowFlip = event.action == KeyEvent.ACTION_DOWN && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        if (arrowFlip && pageStep(event)?.let(::flipPages) == true) return true
        if (super.dispatchKeyEvent(event) || escapeAsBack(event)) return true
        val pageKey = event.action == KeyEvent.ACTION_DOWN && (event.keyCode == KeyEvent.KEYCODE_PAGE_UP || event.keyCode == KeyEvent.KEYCODE_PAGE_DOWN)
        return pageKey && pageStep(event)?.let(::flipPages) == true
    }

    private fun pageStep(event: KeyEvent): Int? =
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (event.isMetaPressed) -1 else null
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.isMetaPressed) 1 else null
            KeyEvent.KEYCODE_PAGE_UP -> -1
            KeyEvent.KEYCODE_PAGE_DOWN -> 1
            else -> null
        }

    private fun flipPages(step: Int): Boolean {
        if (state.drawer.value != 0f || state.homeCovered || state.homeMenuOpen || state.pulled != null || state.promptRequest != null) return false
        if (runtime.terminals.active != null) return false
        if (ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true) return false
        state.requestedPageStep = step
        return true
    }

    override fun onStart() {
        super.onStart()
        runtime.widgets.homeStarted()
        runtime.androidWidgets.startListening()
        runtime.screenStarted()
        BrowserPages.started(true)
    }

    /** Android sends the lift of keys held as home goes, like Super, elsewhere. */
    override fun onPause() {
        super.onPause()
        runtime.inputRouter.onFocusLost(window.decorView)
        if (runtime.focus.releaseKeyboard(window.decorView)) runtime.keyboard.releaseHeld()
        if (runtime.keyboard.imagePicker === imagePicker) runtime.keyboard.imagePicker = null
        asks.paused(runtime)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isHome) runtime.focus.detachScope(window.decorView)
    }

    override fun onStop() {
        super.onStop()
        if (application is App) persistUiState()
        away = true
        runtime.androidApps.openAnimation.onHomeStopped()
        state.closeNow()
        runtime.usage.settle()
        runtime.widgets.homeStopped()
        runtime.androidWidgets.stopListening()
        runtime.screenStopped()
        BrowserPages.started(false)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        if (requestCode == REQUEST_CONFIGURE_WIDGET) {
            val pending = pendingAndroidWidget
            pendingAndroidWidget = null
            val reconfiguring = configuringAndroidWidget
            configuringAndroidWidget = false
            if (pending != null) {
                if (resultCode == RESULT_OK) {
                    finishAndroidWidgetBind(pending)
                } else {
                    runtime.androidWidgets.cancelBind(pending.appWidgetId)
                }
            } else if (reconfiguring && resultCode == RESULT_OK) {
                runtime.androidWidgets.reconcile()
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun startAndroidWidgetBind(
        provider: dev.omalauncher.widgets.android.AndroidWidgetProvider,
        page: Int,
    ) {
        val placementId = "aw-" + java.util.UUID.randomUUID().toString().take(8)
        val appWidgetId = runtime.androidWidgets.allocateId()
        val pending =
            dev.omalauncher.widgets.android.PendingAndroidWidgetBind(
                placementId = placementId,
                appWidgetId = appWidgetId,
                provider = provider.provider,
                profile = provider.profile,
                label = provider.label,
                page = page,
                size = provider.defaultSize,
                minSize = provider.minSize,
                resizable = provider.resizable,
                isRebind = false,
            )
        continueAndroidWidgetBind(pending)
    }

    private fun rebindAndroidWidget(item: dev.omalauncher.widgets.AndroidWidgetItem) {
        val appWidgetId = runtime.androidWidgets.allocateId()
        val pending =
            dev.omalauncher.widgets.android.PendingAndroidWidgetBind(
                placementId = item.id,
                appWidgetId = appWidgetId,
                provider = item.provider,
                profile = item.profile,
                label = item.label,
                page = item.page,
                size = item.size ?: (2 to 2),
                minSize = item.minSize,
                resizable = item.resizable,
                isRebind = true,
            )
        continueAndroidWidgetBind(pending)
    }

    private fun continueAndroidWidgetBind(pending: dev.omalauncher.widgets.android.PendingAndroidWidgetBind) {
        pendingAndroidWidget = pending
        configuringAndroidWidget = false
        if (runtime.androidWidgets.tryBind(pending.appWidgetId, pending.provider, pending.profile)) {
            if (runtime.androidWidgets.needsConfigure(pending.appWidgetId)) {
                if (!runtime.androidWidgets.startConfigure(this, pending.appWidgetId, REQUEST_CONFIGURE_WIDGET)) {
                    finishAndroidWidgetBind(pending)
                }
            } else {
                finishAndroidWidgetBind(pending)
            }
        } else {
            bindWidgetLauncher.launch(runtime.androidWidgets.bindIntent(pending.appWidgetId, pending.provider, pending.profile))
        }
    }

    private fun configureAndroidWidget(item: dev.omalauncher.widgets.AndroidWidgetItem) {
        val binding = runtime.androidWidgets.bindingFor(item.id) ?: return
        pendingAndroidWidget = null
        configuringAndroidWidget = true
        runtime.androidWidgets.startConfigure(this, binding.appWidgetId, REQUEST_CONFIGURE_WIDGET)
    }

    private fun finishAndroidWidgetBind(pending: dev.omalauncher.widgets.android.PendingAndroidWidgetBind) {
        runtime.androidWidgets.commitBind(pending.placementId, pending.appWidgetId, pending.provider, pending.profile)
        if (!pending.isRebind) {
            val widgets = runtime.widgets
            val item =
                dev.omalauncher.widgets.AndroidWidgetItem(
                    id = pending.placementId,
                    provider = pending.provider,
                    profile = pending.profile,
                    label = pending.label,
                    page = pending.page,
                    size = pending.size,
                    minSize = pending.minSize,
                    resizable = pending.resizable,
                )
            val page =
                if (widgets.layout.claim(item, widgets.itemsOn(pending.page))) {
                    pending.page
                } else {
                    val free =
                        widgets.pages.firstOrNull { it > pending.page && widgets.layout.claim(item, widgets.itemsOn(it)) }
                            ?: ((widgets.pages.maxOrNull() ?: 1) + 1)
                    if (widgets.layout.cell(item.key) == null) {
                        val cols = widgets.layout.columns
                        widgets.layout.set(item.key, dev.omalauncher.widgets.Cell(0, 0, pending.size.first.coerceIn(1, cols), pending.size.second.coerceIn(1, 6)))
                    }
                    free
                }
            val placedItem = item.copy(page = page)
            val stackTarget = state.pendingStackTarget
            state.pendingStackTarget = null
            if (stackTarget != null) {
                if (stackTarget is dev.omalauncher.widgets.StackItem) {
                    widgets.addAndroidWidgetToStack(stackTarget.id, placedItem)
                } else {
                    widgets.stackItems(stackTarget, placedItem)
                }
            } else {
                val cell = widgets.layout.cell(placedItem.key) ?: dev.omalauncher.widgets.Cell(0, 0, pending.size.first, pending.size.second)
                widgets.addAndroidWidget(placedItem, cell)
                if (page != pending.page) state.requestedPage = page
            }
        }
        pendingAndroidWidget = null
    }

    private companion object {
        private const val REQUEST_CONFIGURE_WIDGET = 1001
    }

    private fun shortcut(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> if (runtime.terminals.active != null) runtime.terminals.deactivate() else return false
            // Android keeps Super+Space (the Assistant on a Pixel) and Super+Enter (Home) for itself.
            KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_SPACE -> state.toggle()
            KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_ENTER -> runtime.terminal(null, "Terminal")
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (state.pulled != null) {
                    state.closePull()
                } else {
                    state.openPull(runtime.panelOf(runtime.gestures.swipeDown) ?: return false)
                }
            KeyEvent.KEYCODE_A -> state.promptRequest = PromptRequest.Type
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> state.requestedPage = keyCode - KeyEvent.KEYCODE_0
            else -> return false
        }
        return true
    }
}
