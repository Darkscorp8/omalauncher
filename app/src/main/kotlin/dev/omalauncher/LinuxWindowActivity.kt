package dev.omalauncher

import android.net.Uri
import androidx.compose.runtime.rememberCoroutineScope
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.appsForMime
import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.system.DragGrantHandle
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropProposal
import dev.omalauncher.system.DropTargetKind
import dev.omalauncher.system.DropTargetSpec
import dev.omalauncher.system.withDragGrant
import dev.omalauncher.ui.DropPreviewDialog
import dev.omalauncher.ui.androidDropTarget
import dev.omalauncher.ui.dropTargetHighlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import dev.omalauncher.ui.InputRouter
import dev.omalauncher.ui.KeyRouteRequest
import dev.omalauncher.ui.RoutingDecision
import android.view.SurfaceView
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import dev.omalauncher.system.availableExternalDisplayId
import dev.omalauncher.ui.ExtraKeys
import dev.omalauncher.ui.ImagePicker
import dev.omalauncher.ui.KeyboardSink
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.WidgetAsks
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.guestCursor
import dev.omalauncher.ui.Mark
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.linuxWindowInput
import dev.omalauncher.ui.terminal.AsciiArt
import dev.omalauncher.ui.terminal.LaunchSplash
import dev.omalauncher.ui.terminal.NativeTerminalView
import dev.omalauncher.ui.terminal.TerminalColors
import dev.omalauncher.terminal.TerminalStatus
import dev.omalauncher.ui.terminal.TerminalWindows
import dev.omalauncher.terminal.WhenDone
import dev.omalauncher.ui.terminal.terminalEndedText
import dev.omalauncher.wayland.FrameStats
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

class LinuxWindowActivity : InstantActivity() {
    private var window: XdgToplevel? = null
    private val imagePicker = ImagePicker(this) { runtime }
    private val asks = WidgetAsks(this)

    private var terminal: TerminalWindows.Window? = null
    private var terminalView: NativeTerminalView? = null
    private var hostGeneration: Long = 1L
    private var hostDisplayId: Int = 0
    private var expandAttemptId: Long? = null

    private var facesLoaded = false
    private val closeWhenEnded: () -> Unit = { if (terminal?.kept != true) closeInstantly() }

    override fun create(savedInstanceState: Bundle?) {
        openOverPrevious { runtime.linuxWindowShown.tryEmit(Unit) }
        if (intent.data?.host == TerminalWindows.HOST) return createTerminal()
        val window = runtime.wm.windowByHandle(intent.data?.lastPathSegment)
        if (window == null) {
            finishAndRemoveTask()
            return
        }
        this.window = window
        runtime.terminals.sessionForWindow(window)?.let { term ->
            hostGeneration = term.hostGeneration
            hostDisplayId = getWindow().decorView.display?.displayId ?: 0
            term.onCloseWindow = closeWhenEnded
        }
        setInstantContent {
            val inhibited by runtime.dbusPortal.inhibited.collectAsState()
            LaunchedEffect(inhibited) {
                if (inhibited) {
                    getWindow()?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    getWindow()?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            LeftToRight { AppWindow(runtime, window) }
            PredictiveLeaveBack { backInstantly() }
            LaunchedEffect(window) {
                snapshotFlow { window in runtime.wm.appWindows }.first { !it }
                closeInstantly()
            }
            val label = runtime.displayName(window.appId, window.title)
            val appIcon = runtime.iconNamed(runtime.agentOf(window.appId, label)?.name ?: label)
            LaunchedEffect(label, appIcon, Palette.accent) { describeTask(label, appIcon?.asAndroidBitmap()) }
        }
    }

    private fun createTerminal() {
        val terminal = runtime.terminalWindows[intent.data?.lastPathSegment]
        if (terminal == null) {
            finishAndRemoveTask()
            return
        }
        this.terminal = terminal
        hostGeneration = terminal.hostGeneration
        hostDisplayId = terminal.displayId
        expandAttemptId = terminal.pendingExpandAttemptId
        terminal.onEnd = closeWhenEnded
        val font = runtime.terminalFont
        // Android draws the wallpaper behind a window only when its background is transparent and it asks for it.
        if (LauncherStyle.style[Style.TERMINAL_OPACITY] < 1.0) {
            getWindow().setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            getWindow().setFormat(PixelFormat.TRANSLUCENT)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }
        setInstantContent {
            LeftToRight { TerminalWindow(terminal) }
            PredictiveLeaveBack(enabled = !terminal.minimized) { backInstantly() }
            val theme = runtime.themes.current
            val opacity = LauncherStyle.style[Style.TERMINAL_OPACITY].toFloat()
            LaunchedEffect(theme, opacity) { terminalView?.colors = TerminalColors.from(theme?.colors.orEmpty(), opacity) }
            LaunchedEffect(font.size) {
                terminalView?.let {
                    it.emPx = font.emPx(terminal.ownSize ?: font.size)
                    it.padPx = font.padPx
                }
            }
            LaunchedEffect(font.family) {
                val faces = runtime.terminalWindows.faces(font.family)
                terminalView?.let {
                    it.faces = faces
                    facesLoaded = true
                    startTerminal(it)
                }
            }
            val appIcon = runtime.iconNamed(terminal.agent?.name ?: terminal.name)
            val label =
                when (terminal.status) {
                    TerminalStatus.Working -> terminal.name
                    is TerminalStatus.Waiting -> "${terminal.name} · ${stringResource(R.string.home_terminal_waiting)}"
                    is TerminalStatus.Ended -> "${terminal.name} · ${stringResource(R.string.home_terminal_ended)}"
                }
            LaunchedEffect(label, appIcon, Palette.accent) { describeTask(label, appIcon?.asAndroidBitmap()) }
        }
    }

    @Composable
    private fun TerminalWindow(terminal: TerminalWindows.Window) {
        var sink by remember { mutableStateOf<KeyboardSink?>(null) }
        val splash =
            remember {
                if (terminal.session != null) return@remember null
                val picked = LauncherStyle.style[Style.TERMINAL_SPLASH]
                AsciiArt.ALL.filter { it.name in picked }.randomOrNull()
            }
        var ready by remember { mutableStateOf(false) }
        var typed by remember { mutableStateOf(false) }
        val density = LocalDensity.current
        val keyboard = ownKeyboardHeight(sink)
        val translucent = LauncherStyle.style[Style.TERMINAL_OPACITY] < 1.0
        Box(Modifier.fillMaxSize().background(if (translucent) androidx.compose.ui.graphics.Color.Transparent else Palette.background).systemBarsPadding()) {
            AndroidView(factory = { KeyboardSink(it, runtime.keyboard).also { v -> sink = v } }, modifier = Modifier.size(1.dp))
            Column(Modifier.fillMaxSize().padding(bottom = with(density) { keyboard.toDp() })) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { context ->
                            NativeTerminalView(context).also { v ->
                                terminalView = v
                                val font = runtime.terminalFont
                                v.emPx = font.emPx(terminal.ownSize ?: font.size)
                                v.padPx = font.padPx
                                v.postsNotifications = !terminal.signalsWaiting
                                v.colors = TerminalColors.from(runtime.themes.current?.colors.orEmpty(), LauncherStyle.style[Style.TERMINAL_OPACITY].toFloat())
                                v.onZoom = { font.zoomed(it) }
                                v.onTap = { sink?.takeUnless { it.showing }?.show() }
                                v.onFirstContent = { ready = true }
                                v.onInput = { typed = true }
                                v.onGrid = { _, _, _, _ -> startTerminal(v) }
                                terminal.session?.let {
                                    v.session = it
                                    val attemptId = expandAttemptId
                                    if (attemptId != null) {
                                        v.whenAttached {
                                            if (runtime.acknowledgeTerminalWindowAttached(terminal, attemptId)) {
                                                hostGeneration = terminal.hostGeneration
                                                hostDisplayId = terminal.displayId
                                            }
                                        }
                                    }
                                }
                                if (hasWindowFocus()) takeKeyboard()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (splash != null) LaunchSplash(terminal.name, ready, typed, splash, Modifier.background(Palette.background))
                }
                (terminal.status as? TerminalStatus.Ended)?.let { ended ->
                    TerminalEndedBar(
                        text = terminalEndedText(this@LinuxWindowActivity, ended.exitCode),
                        onRepeat = if (terminal.runId == null) ({ restartTerminal(terminal.command, terminal.whenDone) }) else null,
                        onShell = { restartTerminal(null, WhenDone.CLOSE) },
                        onClose = { closeTerminal(terminal) },
                    )
                }
                TerminalWindowActions(
                    modifier = Modifier,
                    showKeyboard = LauncherStyle.style[Style.KEYBOARD_BUTTON],
                    onKeyboard = { sink?.toggle() },
                    returnToTile = if (terminal.minimized) ({ runtime.restoreTerminalWindow(terminal) }) else runtime.terminalMinimizer(terminal),
                    returnLabel = if (terminal.minimized) R.string.home_terminal_expand else R.string.home_terminal_minimize,
                    moveDisplayLabel =
                        if (terminal.ended || terminal.minimized) {
                            null
                        } else if (terminal.displayId != 0) {
                            R.string.home_terminal_move_to_phone
                        } else if (availableExternalDisplayId(this@LinuxWindowActivity) != null) {
                            R.string.home_terminal_move_to_display
                        } else {
                            null
                        },
                    onMoveDisplay = {
                        val target = if (terminal.displayId != 0) 0 else availableExternalDisplayId(this@LinuxWindowActivity)
                        if (target != null) runtime.moveTerminalWindowToDisplay(terminal, target)
                    },
                )
                if (keyboard > 0) ExtraKeys(runtime, Modifier.background(Palette.background))
            }
        }
    }

    /** Claude Code doesn't draw its first frame again whole after a resize. */
    private fun startTerminal(v: NativeTerminalView) {
        val terminal = terminal ?: return
        if (terminal.session != null || !facesLoaded || v.columns == 0) return
        v.session =
            runCatching { runtime.terminalWindows.start(terminal, v.columns, v.rows, v.cellWidth, v.cellHeight) }.getOrElse {
                Log.w(TAG, "can't start the terminal", it)
                runtime.terminalWindows.close(terminal)
                closeInstantly()
                return
            }
    }

    private fun closeTerminal(terminal: TerminalWindows.Window) {
        runtime.terminalWindows.close(terminal)
        closeInstantly()
    }

    private fun restartTerminal(
        command: String?,
        whenDone: WhenDone,
    ) {
        val terminal = terminal ?: return
        val v = terminalView ?: return
        runtime.terminalWindows.restart(terminal, command, whenDone)
        v.session = null
        startTerminal(v)
    }

    private fun takeKeyboard() {
        val v = terminalView ?: return
        runtime.focus.claimKeyboard(getWindow().decorView)
        runtime.keyboard.target = v
        v.keyboardFocus = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val decor = getWindow().decorView
        val displayId = decor.display?.displayId ?: 0
        if (hasFocus) {
            val kind = if (terminal != null) dev.omalauncher.system.SurfaceKind.TERMINAL_WINDOW else dev.omalauncher.system.SurfaceKind.LINUX_WINDOW
            runtime.focus.claimWindowFocus(decor, displayId, kind, terminal ?: window)
            window?.let { runtime.focus.claimWaylandFocus(decor, displayId, it) }
        } else {
            runtime.inputRouter.onFocusLost(decor)
            runtime.focus.releaseWindowFocus(decor)
        }
        terminal?.let { runtime.terminalWindows.look(it, hasFocus) }
        val v = terminalView ?: return
        if (hasFocus) {
            takeKeyboard()
        } else {
            runtime.focus.releaseKeyboard(decor)
            if (runtime.keyboard.target === v) runtime.keyboard.target = null
            v.keyboardFocus = false
        }
    }

    override fun onStart() {
        super.onStart()
        runtime.screenStarted()
    }

    override fun onResume() {
        super.onResume()
        val decor = getWindow().decorView
        val displayId = decor.display?.displayId ?: 0
        window?.let {
            runtime.focus.claimWaylandFocus(decor, displayId, it)
            runtime.wm.focus(it)
            runtime.wm.setWindowDisplay(it, displayId)
        }
        if (terminal != null) takeKeyboard()
        runtime.keyboard.imagePicker = imagePicker
        asks.resumed(runtime)
    }

    override fun onStop() {
        super.onStop()
        runtime.screenStopped()
    }

    override fun onDestroy() {
        super.onDestroy()
        runtime.focus.detachScope(getWindow().decorView)
        terminal?.let { t ->
            if (runtime.keyboard.target === terminalView) runtime.keyboard.target = null
            if (t.onEnd === closeWhenEnded) t.onEnd = null
            if (isFinishing) {
                expandAttemptId?.let { runtime.failTerminalWindowAttach(t, it) }
                runtime.terminalWindows.closeIfHostMatches(t, hostDisplayId, hostGeneration)
            }
        }
        val w = window ?: return
        runtime.terminals.sessionForWindow(w)?.let { term ->
            if (term.onCloseWindow === closeWhenEnded) term.onCloseWindow = null
        }
        if (isFinishing && w in runtime.wm.appWindows && runtime.terminals.shouldCloseWindowOnDestroy(w, hostDisplayId, hostGeneration)) {
            runtime.wm.close(w)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val decor = getWindow().decorView
        val displayId = decor.display?.displayId ?: 0
        return InputRouter.dispatchMotion(runtime.inputRouter, decor, displayId, event) { super.dispatchTouchEvent(it) }
    }

    // Lint flags super.dispatchKeyEvent: ComponentActivity marks its override @RestrictTo, but Activity's is public API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val decor = getWindow().decorView
        val displayId = decor.display?.displayId ?: 0
        val decision =
            runtime.inputRouter.routeKey(
                request = KeyRouteRequest.from(decor, displayId, event),
                isGuestActive = { terminal != null || window != null },
                onShortcut = { keyCode ->
                    when (keyCode) {
                        KeyEvent.KEYCODE_ESCAPE -> {
                            if (event.repeatCount == 0) backInstantly()
                            true
                        }
                        KeyEvent.KEYCODE_W ->
                            terminal?.let {
                                if (event.repeatCount == 0) closeTerminal(it)
                                true
                            } ?: false
                        else -> false
                    }
                },
                onGuestKey = { req ->
                    val ev = req.event ?: return@routeKey false
                    if (terminal != null) {
                        runtime.keyboard.target === terminalView && runtime.keyboard.handle(ev)
                    } else {
                        runtime.keyboard.handle(ev)
                    }
                },
            )
        if (decision != RoutingDecision.PASS_THROUGH) return true
        return super.dispatchKeyEvent(event)
    }

    /** Android sends the lift of keys held as the window goes, like Super, elsewhere. */
    override fun onPause() {
        super.onPause()
        runtime.inputRouter.onFocusLost(getWindow().decorView)
        if (runtime.focus.releaseKeyboard(getWindow().decorView)) runtime.keyboard.releaseHeld()
        if (runtime.keyboard.imagePicker === imagePicker) runtime.keyboard.imagePicker = null
        asks.paused(runtime)
    }

    private companion object {
        const val TAG = "linux-window"
    }
}

/** Android gives a window opened over a shown keyboard that keyboard's insets until it has hidden it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ownKeyboardHeight(sink: KeyboardSink?): Int {
    val density = LocalDensity.current
    val height = WindowInsets.imeAnimationTarget.getBottom(density) - WindowInsets.navigationBars.getBottom(density)
    return if (sink?.wanted == true) height.coerceAtLeast(0) else 0
}

/** Recents shows the manifest label, but it does use the task icon. */
internal fun taskIcon(
    name: String,
    background: Int,
    accent: Int,
): Bitmap {
    val size = 192
    val bmp = createBitmap(size, size)
    val canvas = Canvas(bmp)
    canvas.drawColor(background)
    val words = name.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
    val initials =
        when {
            words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
            words.isNotEmpty() -> words[0].take(2).replaceFirstChar(Char::uppercase)
            else -> "◆"
        }
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = size * 0.42f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    val y = size / 2f - (paint.descent() + paint.ascent()) / 2
    canvas.drawText(initials, size / 2f, y, paint)
    return bmp
}

@Composable
private fun AppWindow(
    runtime: Runtime,
    window: XdgToplevel,
) {
    var sink by remember { mutableStateOf<KeyboardSink?>(null) }
    var surfaceView by remember { mutableStateOf<WindowSurfaceView?>(null) }
    val background = Palette.background.toArgb()
    val density = LocalDensity.current
    val keyboard = ownKeyboardHeight(sink)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var dropHover by remember { mutableStateOf<DropProposal?>(null) }
    var pendingDrop by remember { mutableStateOf<Triple<DropProposal, List<DropItem>, DragGrantHandle?>?>(null) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            .systemBarsPadding()
            .androidDropTarget(
                spec = DropTargetSpec(window.appId, DropTargetKind.LINUX_WINDOW),
                onHover = { dropHover = it },
                onDropAccepted = { proposal, items, grant -> pendingDrop = Triple(proposal, items, grant) },
            )
            .dropTargetHighlight(dropHover),
    ) {
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { v -> sink = v } },
            modifier = Modifier.size(1.dp),
        )
        // A SurfaceView that changes size shows its last frame stretched until the next one.
        AndroidView(
            factory = { context -> WindowSurfaceView(context, runtime, window).also { surfaceView = it } },
            update = { it.background = background },
            modifier = Modifier.fillMaxSize(),
        )
        if (BuildConfig.DEBUG) surfaceView?.let { FrameStatsText(it.frameStats, Modifier.align(Alignment.TopEnd)) }
        val keyboardHeight = with(density) { keyboard.toDp() }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(keyboardHeight).background(Palette.background))
        Column(Modifier.fillMaxSize().padding(bottom = keyboardHeight)) {
            val context = LocalContext.current
            val tileTerm = runtime.terminals.sessionForWindow(window)
            val extDisplay = availableExternalDisplayId(context)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { surfaceView?.visibleHeight = it.height },
            ) {
                // Over the SurfaceView, which Compose's pointer input doesn't reach.
                Box(Modifier.fillMaxSize().guestCursor(runtime.wm).linuxWindowInput(runtime.wm, window) { sink?.takeUnless { it.showing }?.show() })
            }
            TerminalWindowActions(
                modifier = Modifier.background(Palette.background),
                showKeyboard = LauncherStyle.style[Style.KEYBOARD_BUTTON],
                onKeyboard = { sink?.toggle() },
                returnToTile =
                    if (tileTerm != null && !tileTerm.originDetached) {
                        { runtime.terminals.returnToTile(tileTerm) }
                    } else {
                        null
                    },
                returnLabel = R.string.home_terminal_return_to_tile,
                moveDisplayLabel =
                    when {
                        tileTerm == null -> null
                        tileTerm.windowDisplayId != 0 -> R.string.home_terminal_move_to_phone
                        extDisplay != null -> R.string.home_terminal_move_to_display
                        else -> null
                    },
                onMoveDisplay = {
                    if (tileTerm != null) {
                        val target = if (tileTerm.windowDisplayId != 0) 0 else availableExternalDisplayId(context)
                        if (target != null) runtime.terminals.moveToDisplay(tileTerm, target)
                    }
                },
            )
            // Only over a docked keyboard: a hardware keyboard's toolbar takes no height.
            if (keyboard > 0) ExtraKeys(runtime, Modifier.background(Palette.background))
        }
        pendingDrop?.let { (proposal, items, grant) ->
            DropPreviewDialog(
                proposal = proposal,
                onConfirm = {
                    pendingDrop = null
                    val textItems = items.filterIsInstance<DropItem.Text>()
                    val uriItems = items.filterIsInstance<DropItem.UriItem>()
                    when {
                        textItems.isNotEmpty() -> {
                            val text = textItems.joinToString("\n") { it.text }
                            scope.launch {
                                try {
                                    val started =
                                        synchronized(runtime.server) {
                                            runtime.server.drag.beginExternalDrag(
                                                window.surface,
                                                listOf("text/plain;charset=utf-8", "text/plain"),
                                                0f,
                                                0f,
                                            ) { _, out ->
                                                out.write(text.toByteArray())
                                            }
                                        }
                                    if (started) {
                                        runtime.server.drag.awaitExternalAcceptance()
                                    }
                                    val sentOverDnd =
                                        started &&
                                            synchronized(runtime.server) {
                                                runtime.server.drag.dropExternalDrag()
                                            }
                                    if (!sentOverDnd) {
                                        runtime.server.insertText(text.trimEnd('\r', '\n'))
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    synchronized(runtime.server) {
                                        runtime.server.drag.cancelExternalDrag()
                                    }
                                    throw e
                                } finally {
                                    grant?.release()
                                }
                            }
                        }
                        uriItems.isNotEmpty() -> {
                            scope.launch {
                                val imported =
                                    withContext(Dispatchers.IO) {
                                        withDragGrant(grant) {
                                            val dir = runtime.proot.guestFile(Proot.GUEST_DOWNLOADS)?.takeIf { it.isDirectory || it.mkdirs() }
                                                ?: return@withDragGrant emptyList()
                                            val incoming = IncomingSide(uriItems.map { runtime.phoneFolders.incoming(Uri.parse(it.uriString)) })
                                            runtime.transfer.runAndReport(incoming, incoming.picks, LocalSide, dir.path, move = false, conflict = Conflict.RENAME).written
                                        }
                                    }
                                if (imported.isNotEmpty()) {
                                    val guestPaths = imported.map { "${Proot.GUEST_DOWNLOADS}/$it" }
                                    val mime = uriItems.firstOrNull()?.mime
                                    val app = appsForMime(runtime.linuxApps.apps, mime).firstOrNull()
                                    if (app != null) {
                                        runtime.whenLinux(run = { runtime.launch(app, guestPaths) })
                                    } else {
                                        runtime.server.insertText(guestPaths.joinToString(" ") { dev.omalauncher.linux.shellQuote(it) })
                                    }
                                }
                            }
                        }
                        else -> grant?.release()
                    }
                },
                onCancel = {
                    pendingDrop = null
                    grant?.release()
                },
            )
        }
    }
}

/** Android gives a focused button the key that comes before the window has the keyboard, like the Enter that opened it. */
@Composable
private fun FrameStatsText(
    stats: StateFlow<FrameStats>,
    modifier: Modifier,
) {
    val frames by stats.collectAsState()
    BasicText(
        stringResource(R.string.linux_debug_frames, frames.fps, frames.drawMs),
        modifier.background(Palette.background),
        style = Mono.copy(color = Palette.foreground),
    )
}

@Composable
private fun TerminalEndedBar(
    text: String,
    onRepeat: (() -> Unit)?,
    onShell: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Palette.background).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, tone = TextTone.Muted, verbatim = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onRepeat != null) Button(stringResource(R.string.home_terminal_repeat), onRepeat, variant = ButtonVariant.Primary)
            Button(stringResource(R.string.home_terminal_shell), onShell)
            Button(stringResource(R.string.home_terminal_close), onClose)
        }
    }
}

@Composable
private fun TerminalWindowActions(
    modifier: Modifier,
    showKeyboard: Boolean,
    onKeyboard: () -> Unit,
    returnToTile: (() -> Unit)?,
    returnLabel: Int,
    moveDisplayLabel: Int?,
    onMoveDisplay: () -> Unit,
) {
    if (!showKeyboard && returnToTile == null && moveDisplayLabel == null) return
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (moveDisplayLabel != null) {
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .background(Palette.overlay, CircleShape)
                    .focusProperties { canFocus = false }
                    .clickable(onClick = onMoveDisplay)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(stringResource(moveDisplayLabel), style = Mono.copy(color = Palette.foreground))
            }
        }
        if (returnToTile != null) {
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .background(Palette.overlay, CircleShape)
                    .focusProperties { canFocus = false }
                    .clickable(onClick = returnToTile)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(stringResource(returnLabel), style = Mono.copy(color = Palette.accent))
            }
        }
        if (showKeyboard) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(Palette.overlay, CircleShape)
                    .focusProperties { canFocus = false }
                    .clickable(onClick = onKeyboard),
                contentAlignment = Alignment.Center,
            ) {
                Mark("⌨", "keyboard", TextTone.Foreground)
            }
        }
    }
}

private class WindowSurfaceView(
    context: Context,
    private val runtime: Runtime,
    private val window: XdgToplevel,
) : SurfaceView(context),
    SurfaceHolder.Callback {
    private val renderer = WindowRenderer(runtime.server, window, display = ::getDisplay)

    var background by renderer::background

    val frameStats get() = renderer.frameStats

    private var surfaceWidth = 0
    private var surfaceHeight = 0

    var visibleHeight = 0
        set(value) {
            if (value == field) return
            field = value
            layoutWindow()
        }

    private fun layoutWindow() {
        if (surfaceWidth == 0) return
        val h = if (visibleHeight in 1..surfaceHeight) visibleHeight else surfaceHeight
        renderer.visibleHeight = h
        runtime.wm.applyAppLayout(window, surfaceWidth, h, display?.displayId ?: 0)
    }

    init {
        holder.addCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        window.renderer = renderer
        layoutWindow()
    }

    override fun onDetachedFromWindow() {
        if (window.renderer === renderer) window.renderer = null
        renderer.release()
        super.onDetachedFromWindow()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        surfaceWidth = width
        surfaceHeight = height
        renderer.attach(holder.surface, width, height)
        layoutWindow()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.detach()
}
