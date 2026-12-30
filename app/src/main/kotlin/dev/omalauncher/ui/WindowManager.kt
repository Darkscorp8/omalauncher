package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.search.AppWindows
import dev.omalauncher.wayland.GuestCursor
import dev.omalauncher.wayland.Keys
import dev.omalauncher.wayland.Surface
import dev.omalauncher.wayland.SurfaceHit
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowManagerHooks
import dev.omalauncher.wayland.XdgToplevel
import kotlin.math.abs

class WindowManager : WindowManagerHooks, AppWindows {
    lateinit var server: WaylandServer
    private val main = Handler(Looper.getMainLooper())

    var focused by mutableStateOf<XdgToplevel?>(null)
        private set

    override val appWindows = mutableStateListOf<XdgToplevel>()

    var cursor by mutableStateOf(GuestCursor.DEFAULT)
        private set

    private val sizes = HashMap<XdgToplevel, Pair<Int, Int>>()

    override var openAppWindow: (handle: String) -> Unit = {}

    var claim: (XdgToplevel) -> Boolean = { false }

    var release: (XdgToplevel) -> Unit = {}

    var created: (XdgToplevel) -> Unit = {}

    var focusGained: (XdgToplevel) -> Unit = {}

    var windowLost: () -> Unit = {}

    private val embedded = HashSet<XdgToplevel>()

    /**
     * Handles tie Recents cards to windows. Cards outlive this process, so handles
     * carry a per-process session prefix: a stale card must never resolve to a
     * different window that happens to reuse its number after a restart.
     */
    private val handles = HashMap<String, XdgToplevel>()
    private val session = System.currentTimeMillis().toString(36)
    private var nextHandle = 1

    @MainThread
    fun windowByHandle(handle: String?) = handle?.let(handles::get)

    @MainThread
    override fun handleOf(window: XdgToplevel): String? = handles.entries.firstOrNull { it.value === window }?.key

    fun scaleFor(window: XdgToplevel): Int = server.outputFor(window.displayId).scale

    val scale get() = server.output.scale

    override fun toplevelCreated(toplevel: XdgToplevel) {
        main.post {
            created(toplevel)
            if (claim(toplevel)) {
                embedded += toplevel
                return@post
            }
            appWindows += toplevel
            val handle = "$session-${nextHandle++}"
            handles[handle] = toplevel
            openAppWindow(handle)
        }
    }

    override fun cursorChanged(cursor: GuestCursor) {
        main.post { this.cursor = cursor }
    }

    override fun toplevelDestroyed(toplevel: XdgToplevel) {
        main.post {
            val wasEmbedded = embedded.remove(toplevel)
            appWindows -= toplevel
            val handled = handles.values.remove(toplevel)
            if (wasEmbedded || handled) release(toplevel)
            sizes -= toplevel
            if (focused === toplevel) focus(null)
            if (handled) windowLost()
        }
    }

    @MainThread
    fun expandEmbedded(window: XdgToplevel): String? {
        if (!embedded.remove(window) && window !in appWindows) return null
        if (window !in appWindows) appWindows += window
        if (focused === window) focus(null)
        return handleOf(window) ?: "$session-${nextHandle++}".also { handles[it] = window }
    }

    @MainThread
    fun returnToEmbedded(window: XdgToplevel): Boolean {
        if (window !in appWindows && window !in embedded) return false
        appWindows -= window
        handles.values.remove(window)
        embedded += window
        if (focused === window) focus(null)
        return true
    }

    @MainThread
    fun applyAppLayout(
        window: XdgToplevel,
        width: Int,
        height: Int,
        displayId: Int = window.displayId,
    ) {
        sizes[window] = width to height
        synchronized(server) {
            val moved = window.displayId != displayId
            if (moved) {
                window.displayId = displayId
                server.syncWindowOutputs(window)
            }
            configure(window, force = moved)
        }
    }

    @MainThread
    fun setWindowDisplay(
        window: XdgToplevel,
        displayId: Int,
    ) {
        synchronized(server) {
            if (window.displayId == displayId) return
            window.displayId = displayId
            server.syncWindowOutputs(window)
            configure(window, force = true)
        }
    }

    @MainThread
    fun outputsChanged(displayIds: Set<Int>, forceConfigure: Boolean = true) {
        synchronized(server) {
            for (window in appWindows) {
                if (window.displayId in displayIds) {
                    server.syncWindowOutputs(window)
                    configure(window, force = forceConfigure)
                }
            }
        }
    }

    fun close(window: XdgToplevel) = synchronized(server) { window.close() }

    @MainThread
    fun focus(toplevel: XdgToplevel?) {
        val previous = focused
        focused = toplevel
        synchronized(server) {
            server.input.setKeyboardFocus(toplevel?.surface)
            listOfNotNull(previous, toplevel).distinct().forEach { configure(it) }
        }
        toplevel?.let(focusGained)
    }

    /** Ctrl+= and Ctrl+- are foot's font-increase and font-decrease. */
    @MainThread
    fun zoom(
        window: XdgToplevel,
        steps: Int,
    ) {
        if (window !== focused || steps == 0) return
        val code = if (steps > 0) Keys.KEY_EQUAL else Keys.KEY_MINUS
        server.postInput {
            key(Keys.KEY_LEFTCTRL, true)
            repeat(abs(steps)) {
                key(code, true)
                key(code, false)
            }
            key(Keys.KEY_LEFTCTRL, false)
        }
    }

    private fun configure(
        window: XdgToplevel,
        force: Boolean = false,
    ) {
        val (w, h) = sizes[window] ?: return
        val s = scaleFor(window)
        window.configure(w / s, h / s, window === focused, force = force)
    }

    fun pointerMove(hit: SurfaceHit?) = server.postInput { pointerMotion(hit?.surface, hit?.x ?: 0f, hit?.y ?: 0f) }

    fun pointerButton(
        button: Int,
        pressed: Boolean,
    ) = server.postInput { pointerButton(button, pressed) }

    fun click(
        hit: SurfaceHit,
        button: Int,
    ) = server.postInput {
        pointerMotion(hit.surface, hit.x, hit.y)
        pointerButton(button, true)
        pointerButton(button, false)
    }

    fun scroll(
        dx: Float,
        dy: Float,
        source: Int,
        steps: Int = 0,
    ) = server.postInput { pointerAxis(dx, dy, source, steps) }

    fun wantsTouch(surface: Surface) = synchronized(server) { server.input.wantsTouch(surface) }

    fun touchDown(
        hit: SurfaceHit,
        id: Int,
    ) = server.postInput { touchDown(hit.surface, id, hit.x, hit.y) }

    fun touchMotion(
        id: Int,
        x: Float,
        y: Float,
    ) = server.postInput { touchMotion(id, x, y) }

    fun touchUp(id: Int) = server.postInput { touchUp(id) }

    fun touchCancel() = server.postInput { touchCancel() }

    fun onTextCursorRow(hit: SurfaceHit) =
        synchronized(server) {
            val (_, y, _, height) = server.input.textCursor(hit.surface) ?: return@synchronized false
            hit.y >= y && hit.y < y + height
        }

    fun scrollStop() = server.postInput { pointerAxisStop() }

    private fun dismissPopups(window: XdgToplevel) =
        synchronized(server) {
            server.popups.filter { server.toplevelOf(it.surface) === window }.asReversed().forEach { it.dismiss() }
        }

    @MainThread
    fun onPress(
        window: XdgToplevel,
        hit: SurfaceHit?,
    ): Boolean {
        if (window.renderer?.hasPopups == true && hit?.inPopup != true) {
            dismissPopups(window)
            return false
        }
        if (window !== focused) focus(window)
        return hit != null
    }
}
