package dev.omalauncher.ui.home

import dev.omalauncher.widgets.render.EmbeddedTerminal
import androidx.annotation.MainThread
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.system.Owner
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.terminal.TerminalBackend
import dev.omalauncher.terminal.TerminalHost
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.tile
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.R
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.util.Collections
import java.util.WeakHashMap
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.ui.KeyboardSink

/**
 * Each tile runs its own foot with a unique app_id, and the window manager hands that toplevel to the tile. A WebView
 * would take every touch meant for the page swipe or a long press, so a Browser tile is inert until tapped.
 */
@MainThread
class TerminalTiles(
    private val runtime: Runtime,
) {
    private val wm get() = runtime.wm
    private val sessions = mutableStateListOf<EmbeddedTerminal>()
    private var nextId = 1

    var keyboard: KeyboardSink? = null

    var extraKeys: Rect? = null

    var extraKeysHeight by mutableFloatStateOf(0f)

    var lift = 0f
        private set

    var cut by mutableFloatStateOf(0f)
        private set

    var keyboardLeaving by mutableStateOf(false)

    var tile: Rect? = null

    var focusGeneration: Long = 0L
        private set

    var field by mutableStateOf<TileField?>(null)
        private set

    var browser by mutableStateOf<EmbeddedBrowser?>(null)
        private set

    var activeBuiltIn by mutableStateOf<Pair<String, dev.omalauncher.ui.terminal.TerminalWindows.Window>?>(null)
        private set

    private var activeBuiltInView: dev.omalauncher.ui.terminal.NativeTerminalView? = null

    val typing get() = active != null || activeBuiltIn != null || field != null || browser != null

    private val holds = HomeLock()

    var editing by mutableStateOf(false)

    val locked get() = holds.locked || (browser != null && !editing)

    fun holdWidgets(
        showing: Set<Any>,
        holding: Set<Any>,
    ) = holds.widgets(showing, holding)

    fun unlock() {
        deactivate()
        holds.unlockAll()
    }

    fun transferFocus(
        from: Any,
        to: Any,
    ) {
        field?.takeIf { it.widget === from }?.widget = to
    }

    fun typingIn(instance: WidgetInstance) = instance.owns(active) || instance.owns(browser) || field?.widget === instance

    data class PendingBuiltInTileTransfer(
        val tileId: String,
        val window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        val ticket: dev.omalauncher.terminal.TransferTicket,
        val oldEnd: (() -> Unit)?,
    )

    val builtInTiles = mutableStateMapOf<String, dev.omalauncher.ui.terminal.TerminalWindows.Window>()
    private val pendingBuiltInTransfers = HashMap<String, PendingBuiltInTileTransfer>()

    fun stageBuiltInTransfer(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        ticket: dev.omalauncher.terminal.TransferTicket,
        oldEnd: (() -> Unit)?,
    ): Boolean {
        if (!attachBuiltIn(tileId, window)) return false
        pendingBuiltInTransfers[tileId] = PendingBuiltInTileTransfer(tileId, window, ticket, oldEnd)
        return true
    }

    fun pendingBuiltInAttemptId(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ): Long? = pendingBuiltInTransfers[tileId]?.takeIf { it.window === window }?.ticket?.attemptId

    fun takePendingBuiltInTransfer(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): PendingBuiltInTileTransfer? {
        val pending = pendingBuiltInTransfers[tileId] ?: return null
        if (pending.window !== window || pending.ticket.attemptId != attemptId) return null
        return pendingBuiltInTransfers.remove(tileId)
    }

    fun failBuiltInTransfer(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        attemptId: Long,
    ): PendingBuiltInTileTransfer? {
        val pending = takePendingBuiltInTransfer(tileId, window, attemptId)
        if (pending != null) detachBuiltIn(tileId, window)
        return pending
    }

    fun activeBuiltInViewFor(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ): dev.omalauncher.ui.terminal.NativeTerminalView? =
        if (activeBuiltIn?.first == tileId && activeBuiltIn?.second === window) activeBuiltInView else null

    fun attachBuiltIn(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ): Boolean {
        if (window.ended || window.session == null) return false
        val existing = builtInTiles[tileId]
        if (existing != null && existing !== window) return false
        builtInTiles[tileId] = window
        return true
    }

    fun detachBuiltIn(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ) {
        if (builtInTiles[tileId] === window) {
            deactivateIfActive(tileId, window)
            builtInTiles.remove(tileId)
        }
    }

    fun finishBuiltIn(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ) {
        if (builtInTiles[tileId] !== window) return
        deactivateIfActive(tileId, window)
        window.session?.close()
    }

    fun closeBuiltIn(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ) {
        detachBuiltIn(tileId, window)
        runtime.terminalWindows.close(window)
    }

    private fun deactivateIfActive(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
    ) {
        if (activeBuiltIn?.first == tileId && activeBuiltIn?.second === window) deactivateBuiltIn()
    }

    fun activateBuiltIn(
        tileId: String,
        window: dev.omalauncher.ui.terminal.TerminalWindows.Window,
        view: dev.omalauncher.ui.terminal.NativeTerminalView? = null,
    ) {
        if (window.ended) return
        if (activeBuiltIn?.first == tileId && activeBuiltIn?.second === window) {
            view?.let { v ->
                activeBuiltInView = v
                runtime.keyboard.target = v
                v.keyboardFocus = true
            }
            keyboard?.show()
            return
        }
        deactivate()
        val hid = window.handoffId
        if (hid != null && !runtime.terminalHandoff.claimInput(hid, TerminalHost.Tile(tileId))) return
        activeBuiltIn = tileId to window
        activeBuiltInView = view
        view?.let { v ->
            runtime.keyboard.target = v
            v.keyboardFocus = true
        }
        keyboard?.show()
    }

    private fun deactivateBuiltIn() {
        activeBuiltIn?.let { (tileId, window) ->
            window.handoffId?.let { runtime.terminalHandoff.releaseInput(it, TerminalHost.Tile(tileId)) }
        }
        activeBuiltInView?.let { v ->
            if (runtime.keyboard.target === v) runtime.keyboard.target = null
            v.keyboardFocus = false
        }
        activeBuiltIn = null
        activeBuiltInView = null
    }

    init {
        wm.claim = { window -> sessions.firstOrNull { it.appId == window.appId }?.attach(window) != null }
        wm.release = { window -> sessions.firstOrNull { it.window === window }?.detach() }
    }

    fun hasOwnFont(appId: String) = sessions.any { it.appId == appId && it.fontSize != null }

    val active: EmbeddedTerminal?
        get() {
            val focused = wm.focused ?: return null
            return sessions.firstOrNull { it.window === focused }
        }

    fun create(
        command: String?,
        fontSize: Double?,
        owner: Owner,
    ): EmbeddedTerminal {
        val appId = "$APP_ID_PREFIX${nextId++}"
        val name = command?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Terminal"
        val record = runtime.terminalHandoff.register(TerminalBackend.WAYLAND, name, fontSize, TerminalHost.Tile(appId), originTileId = appId)
        return EmbeddedTerminal(
            this,
            appId,
            record.id,
            name,
            command,
            fontSize,
            runtime.resources.open(ResourceKind.TERMINAL, owner),
        ).also { sessions += it }
    }

    internal fun forget(term: EmbeddedTerminal) {
        sessions -= term
        runtime.terminalHandoff.close(term.handoffId)
        term.surface.close()
    }

    internal fun shouldCloseOnTileStop(term: EmbeddedTerminal): Boolean =
        runtime.terminalHandoff.shouldCloseOnTileStop(term.handoffId)

    internal fun detachOrigin(term: EmbeddedTerminal) {
        runtime.terminalHandoff.detachOrigin(term.handoffId)
    }

    internal fun markExited(term: EmbeddedTerminal) {
        runtime.terminalHandoff.markExited(term.handoffId)
        if (term.expanded) {
            term.expanded = false
            term.onCloseWindow?.invoke()
        }
        if (term.originDetached) forget(term)
    }

    fun sessionForWindow(window: XdgToplevel): EmbeddedTerminal? = sessions.firstOrNull { it.window === window }

    fun byHandoffId(handoffId: String): EmbeddedTerminal? = sessions.firstOrNull { it.handoffId == handoffId }

    fun shouldCloseWindowOnDestroy(
        window: XdgToplevel,
        displayId: Int,
        generation: Long,
    ): Boolean {
        val term = sessionForWindow(window) ?: return true
        return runtime.terminalHandoff.shouldCloseOnHostDestroy(
            term.handoffId,
            TerminalHost.Window(term.appId, displayId),
            generation,
        )
    }

    fun expand(
        term: EmbeddedTerminal,
        targetDisplayId: Int = 0,
    ): Boolean {
        val w = term.window ?: return false
        if (!term.running || term.expanded) return false
        val ticket =
            runtime.terminalHandoff.beginTransfer(
                term.handoffId,
                TerminalHost.Window(term.appId, targetDisplayId),
            ) { runtime.isDisplayAvailable(targetDisplayId) } ?: return false
        if (active === term) deactivate()
        val handle = wm.expandEmbedded(w)
        if (handle == null) {
            runtime.terminalHandoff.rollbackTransfer(ticket)
            return false
        }
        val opened =
            runCatching { runtime.openExpandedTerminal(term.name, handle, targetDisplayId) }.isSuccess
        if (!opened) {
            wm.returnToEmbedded(w)
            runtime.terminalHandoff.rollbackTransfer(ticket)
            return false
        }
        val updated = runtime.terminalHandoff.commitTransfer(ticket) ?: return false
        term.expanded = true
        term.windowHandle = handle
        term.windowDisplayId = targetDisplayId
        term.hostGeneration = updated.generation
        return true
    }

    fun returnToTile(term: EmbeddedTerminal): Boolean {
        val w = term.window ?: return false
        if (!term.running || !term.expanded || term.originDetached) return false
        val ticket =
            runtime.terminalHandoff.beginTransfer(
                term.handoffId,
                TerminalHost.Tile(term.appId),
            ) ?: return false
        if (!wm.returnToEmbedded(w)) {
            runtime.terminalHandoff.rollbackTransfer(ticket)
            return false
        }
        val updated = runtime.terminalHandoff.commitTransfer(ticket) ?: return false
        val closeOldWindow = term.onCloseWindow
        term.onCloseWindow = null
        term.expanded = false
        term.windowHandle = null
        term.windowDisplayId = 0
        term.hostGeneration = updated.generation
        closeOldWindow?.invoke()
        return true
    }

    fun moveToDisplay(
        term: EmbeddedTerminal,
        targetDisplayId: Int,
    ): Boolean {
        if (!term.expanded) return expand(term, targetDisplayId)
        val w = term.window ?: return false
        val handle = term.windowHandle ?: return false
        if (!term.running || term.windowDisplayId == targetDisplayId) return false
        val ticket =
            runtime.terminalHandoff.beginTransfer(
                term.handoffId,
                TerminalHost.Window(term.appId, targetDisplayId),
            ) { runtime.isDisplayAvailable(targetDisplayId) } ?: return false
        val oldClose = term.onCloseWindow
        wm.setWindowDisplay(w, targetDisplayId)
        val opened =
            runCatching { runtime.openExpandedTerminal(term.name, handle, targetDisplayId) }.isSuccess
        if (!opened) {
            wm.setWindowDisplay(w, term.windowDisplayId)
            runtime.terminalHandoff.rollbackTransfer(ticket)
            return false
        }
        val updated = runtime.terminalHandoff.commitTransfer(ticket) ?: return false
        term.onCloseWindow = null
        term.windowDisplayId = targetDisplayId
        term.hostGeneration = updated.generation
        oldClose?.invoke()
        return true
    }

    fun closeAll() {
        sessions.toList().forEach { it.close() }
    }

    fun activate(term: EmbeddedTerminal) {
        if (term.expanded) return
        val window = term.window ?: return
        if (active === term) {
            keyboard?.show()
            return
        }
        focusGeneration++
        tile = null
        field?.release()
        field = null
        releaseBrowser()
        runtime.terminalHandoff.claimInput(term.handoffId, TerminalHost.Tile(term.appId))
        wm.focus(window)
        keyboard?.show()
    }

    /** An Android screen that covers home, like the photo picker, takes the keyboard. False if the window is gone. */
    fun refocus(window: XdgToplevel): Boolean {
        sessions.firstOrNull { it.window === window }?.let {
            activate(it)
            return true
        }
        if (window !in wm.appWindows) return false
        if (wm.focused !== window) wm.focus(window)
        return true
    }

    fun deactivate() {
        focusGeneration++
        deactivateBuiltIn()
        active?.let {
            runtime.terminalHandoff.releaseInput(it.handoffId, TerminalHost.Tile(it.appId))
            // Keys still down, like the Super of Super+Esc, would stay held for the terminal.
            runtime.keyboard.releaseHeld()
            wm.focus(null)
        }
        tile = null
        keyboard?.hide()
        field?.release()
        field = null
        releaseBrowser()
    }

    fun focused(f: TileField) {
        if (field === f) return
        focusGeneration++
        if (active != null) wm.focus(null)
        keyboard?.hide()
        tile = null
        releaseBrowser()
        field?.release()
        field = f
    }

    fun unfocused(f: TileField) {
        if (field === f) {
            focusGeneration++
            field = null
        }
    }

    fun focused(b: EmbeddedBrowser) {
        if (browser === b) return
        focusGeneration++
        if (active != null) wm.focus(null)
        keyboard?.hide()
        tile = null
        field?.release()
        field = null
        releaseBrowser()
        browser = b
    }

    fun unfocused(b: EmbeddedBrowser) {
        if (browser === b) {
            focusGeneration++
            browser = null
        }
    }

    private fun releaseBrowser() {
        browser?.clearFocus()
        browser = null
    }

    private val surfaceBounds get() = browser?.bounds ?: active?.bounds

    fun pressAt(p: Offset) {
        val bounds = typingBounds(field != null, tile, surfaceBounds) ?: return
        if (extraKeys?.contains(p) == true) return
        if (!bounds.translate(0f, -lift).contains(p)) deactivate()
    }

    fun liftFor(
        imeHeight: Int,
        imeTarget: Int,
        windowHeight: Int,
        margin: Float,
        top: Float,
        minHeight: Float,
    ): Float {
        val bounds = typingBounds(field != null, tile, surfaceBounds)
        val (l, c) = bounds?.let { liftAndCut(it, imeHeight, imeTarget, windowHeight, margin, top, minHeight) } ?: (0f to 0f)
        lift = l
        cut = c
        return lift
    }

    internal fun launch(
        term: EmbeddedTerminal,
        onExit: () -> Unit,
    ) {
        val font = term.fontSize?.let { " -o " + shellQuote("main.font=${runtime.terminalFont.family}:size=${TerminalFont.format(it)}") }.orEmpty()
        val command = term.command?.let { " -e bash -c " + shellQuote(it) }.orEmpty()
        // foot's alpha applies to its default background, not to cells an app colors.
        runtime.launch("foot --app-id=${term.appId} -o colors-dark.alpha=0$font$command", GuestOwner.AppWindow("foot"), onExit)
    }

    internal fun close(window: XdgToplevel) = wm.close(window)

    internal val server get() = runtime.server
    internal val windowManager get() = wm
    internal val appRuntime get() = runtime

    companion object {
        const val APP_ID_PREFIX = "omarchy.tile-"

        internal fun typingBounds(
            fieldFocused: Boolean,
            tile: Rect?,
            surface: Rect?,
        ): Rect? = if (fieldFocused) tile else surface?.let { tile ?: it }

        internal fun liftAndCut(
            bounds: Rect,
            imeHeight: Int,
            imeTarget: Int,
            windowHeight: Int,
            margin: Float,
            top: Float,
            minHeight: Float,
        ): Pair<Float, Float> {
            fun overlap(ime: Int) = if (ime == 0) 0f else (bounds.bottom + margin - (windowHeight - ime)).coerceAtLeast(0f)
            val room = (bounds.top - top).coerceAtLeast(0f)
            return minOf(overlap(imeHeight), room) to (overlap(imeTarget) - room).coerceIn(0f, (bounds.height - minHeight).coerceAtLeast(0f))
        }
    }
}

/** Never saved, so a restart comes up unlocked. */
@MainThread
internal class HomeLock {
    // Compose has no mutableStateSetOf.
    private val widgets = mutableStateMapOf<Any, Unit>()

    private val released: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())

    val locked get() = widgets.isNotEmpty()

    fun widgets(
        showing: Set<Any>,
        holding: Set<Any>,
    ) {
        released.removeAll { it in showing && it !in holding }
        val now = holding - released
        widgets.keys.retainAll(now)
        now.forEach { widgets[it] = Unit }
    }

    fun unlockAll() {
        released.addAll(widgets.keys)
        widgets.clear()
    }
}

class TileField(
    var widget: Any,
    val release: () -> Unit,
)

@Composable
fun BuiltInTerminalTiles(
    runtime: Runtime,
    tiles: TerminalTiles,
    modifier: Modifier = Modifier,
) {
    val entries = tiles.builtInTiles.entries.toList()
    if (entries.isEmpty()) return
    val font = runtime.terminalFont
    val theme = runtime.themes.current
    val opacity = LauncherStyle.style[dev.omalauncher.theme.Style.TERMINAL_OPACITY].toFloat()
    var faces by remember(font.family) { mutableStateOf<dev.omalauncher.ui.terminal.TerminalFaces?>(null) }
    var closing by remember { mutableStateOf<Pair<String, dev.omalauncher.ui.terminal.TerminalWindows.Window>?>(null) }
    LaunchedEffect(font.family) { faces = runtime.terminalWindows.faces(font.family) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((tileId, window) in entries) {
            androidx.compose.runtime.key(tileId) {
                val active = tiles.activeBuiltIn?.let { it.first == tileId && it.second === window } == true
                val pendingAttemptId = remember(tileId, window, window.hostGeneration) { tiles.pendingBuiltInAttemptId(tileId, window) }
                DisposableEffect(tileId, window, pendingAttemptId) {
                    onDispose {
                        if (pendingAttemptId != null) {
                            runtime.failBuiltInTileTransfer(tileId, window, pendingAttemptId)
                        }
                        if (tiles.activeBuiltIn?.first == tileId && tiles.activeBuiltIn?.second === window) {
                            tiles.deactivate()
                        }
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .tile(active),
                ) {
                    ActionsRow(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        actions = {
                            if (!window.ended) {
                                TileAction(stringResource(R.string.home_terminal_expand), Palette.accent, Modifier.padding(start = 6.dp)) {
                                    runtime.expandBuiltInTile(window)
                                }
                            }
                            window.runId?.let { runId ->
                                TileAction(stringResource(R.string.home_terminal_show_run), Palette.accent, Modifier.padding(start = 6.dp)) {
                                    runtime.openRun(null, runId)
                                }
                            }
                            TileAction(stringResource(R.string.home_terminal_close), Palette.red, Modifier.padding(start = 6.dp)) {
                                if (window.ended) tiles.closeBuiltIn(tileId, window) else closing = tileId to window
                            }
                        },
                    ) {
                        BasicText(
                            window.name,
                            style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small),
                        )
                    }
                    if (window.ended) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            BasicText(
                                stringResource(R.string.home_terminal_finished, window.agent?.name ?: window.name),
                                style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body, textAlign = TextAlign.Center),
                            )
                        }
                    } else {
                        AndroidView(
                            factory = { context ->
                                dev.omalauncher.ui.terminal.NativeTerminalView(context).also { v ->
                                    v.emPx = font.emPx(window.ownSize ?: font.size)
                                    v.padPx = font.padPx
                                    v.colors = dev.omalauncher.ui.terminal.TerminalColors.from(theme?.colors.orEmpty(), opacity)
                                    v.onTap = { tiles.activateBuiltIn(tileId, window, v) }
                                    window.session?.let {
                                        v.session = it
                                        if (pendingAttemptId != null) {
                                            v.whenAttached { runtime.acknowledgeBuiltInTileAttached(tileId, window, pendingAttemptId) }
                                        }
                                    }
                                }
                            },
                            update = { v ->
                                v.emPx = font.emPx(window.ownSize ?: font.size)
                                v.padPx = font.padPx
                                v.colors = dev.omalauncher.ui.terminal.TerminalColors.from(theme?.colors.orEmpty(), opacity)
                                faces?.let { v.faces = it }
                                if (v.session !== window.session) v.session = window.session
                                if (v.session != null && pendingAttemptId != null) {
                                    v.whenAttached { runtime.acknowledgeBuiltInTileAttached(tileId, window, pendingAttemptId) }
                                }
                                v.onTap = { tiles.activateBuiltIn(tileId, window, v) }
                            },
                            onRelease = { v ->
                                if (pendingAttemptId != null) {
                                    runtime.failBuiltInTileTransfer(tileId, window, pendingAttemptId)
                                }
                                if (runtime.keyboard.target === v) runtime.keyboard.target = null
                                v.session = null
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
    closing?.let { (tileId, window) ->
        ConfirmDialog(
            stringResource(R.string.home_terminal_close_title, window.name),
            stringResource(R.string.home_terminal_close_message),
            stringResource(R.string.home_terminal_close),
            onDismiss = { closing = null },
        ) {
            closing = null
            tiles.closeBuiltIn(tileId, window)
        }
    }
}

@Composable
private fun TileAction(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .background(Palette.overlay, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        BasicText(label, style = Mono.copy(color = color, fontSize = TextSize.Small))
    }
}
