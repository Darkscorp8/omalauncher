package dev.omalauncher.wayland

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Choreographer
import android.view.Display
import androidx.annotation.AnyThread
import dev.omalauncher.system.traced
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

data class Layer(
    val surface: Surface,
    val store: PixelStore?,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val scale: Float,
    val inPopup: Boolean,
)

data class SurfaceHit(
    val surface: Surface,
    val x: Float,
    val y: Float,
    val inPopup: Boolean = false,
    val scale: Float = 1f,
)

data class FrameStats(
    val fps: Int,
    val drawMs: Double,
)

internal class FrameCounter(
    private val publish: (FrameStats) -> Unit,
) {
    private var since: Long? = null
    private var frames = 0
    private var busyNs = 0L

    fun frame(
        nanos: Long,
        busy: Long,
    ) {
        val start = since ?: nanos.also { since = it }
        frames++
        busyNs += busy
        val span = nanos - start
        if (span < PERIOD_NS) return
        publish(FrameStats((frames * 1e9 / span).roundToInt(), busyNs / frames / 1e6))
        since = nanos
        frames = 0
        busyNs = 0
    }

    private companion object {
        const val PERIOD_NS = 1_000_000_000L
    }
}

/** Some Linux apps can't get as small as a phone screen: a minimum size wider than a phone, a big dialog. */
internal fun fitScale(
    w: Int,
    h: Int,
    viewW: Int,
    viewH: Int,
): Float = if (w <= 0 || h <= 0 || viewW <= 0 || viewH <= 0) 1f else minOf(1f, viewW.toFloat() / w, viewH.toFloat() / h)

private fun whole(
    rect: IntArray,
    out: IntArray,
    rectAt: Int = 0,
    outAt: Int = 0,
): Int {
    rect.copyInto(out, outAt * 4, rectAt * 4, rectAt * 4 + 4)
    return 1
}

internal fun uncovered(
    rect: IntArray,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    out: IntArray,
    rectAt: Int = 0,
    outAt: Int = 0,
): Int {
    val l = rect[rectAt * 4]
    val t = rect[rectAt * 4 + 1]
    val r = rect[rectAt * 4 + 2]
    val b = rect[rectAt * 4 + 3]
    val cl = maxOf(left, l)
    val ct = maxOf(top, t)
    val cr = minOf(right, r)
    val cb = minOf(bottom, b)
    if (cl >= cr || ct >= cb) return whole(rect, out, rectAt, outAt)
    var n = put(out, outAt, l, t, r, ct)
    n = put(out, n, l, ct, cl, cb)
    n = put(out, n, cr, ct, r, cb)
    return put(out, n, l, cb, r, b) - outAt
}

private fun put(
    out: IntArray,
    n: Int,
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
): Int {
    if (x0 >= x1 || y0 >= y1) return n
    out[n * 4] = x0
    out[n * 4 + 1] = y0
    out[n * 4 + 2] = x1
    out[n * 4 + 3] = y1
    return n + 1
}

class WindowRenderer(
    private val server: WaylandServer,
    private val window: XdgToplevel,
    private val translucent: Boolean = false,
    private val display: () -> Display? = { null },
) {
    private val fullPacer = FramePacer(LINUX_APP_FPS)
    private val savingPacer = FramePacer(SAVING_APP_FPS)
    private var vsyncPeriod = 1_000_000_000L / 60
    private var periodRead = Long.MIN_VALUE / 2

    private val stats = MutableStateFlow(FrameStats(0, 0.0))
    val frameStats: StateFlow<FrameStats> = stats.asStateFlow()
    private val counter = FrameCounter { stats.value = it }

    private var frameTarget: android.view.Surface? = null
    private var hinted = 0f
    private val settle = Runnable { lock.withLock { hint(IDLE_RATE) } }

    private val thread = HandlerThread("wl-render").apply { start() }
    private val handler = Handler(thread.looper)
    private var choreographer: Choreographer? = null
    private val frameRequested = AtomicBoolean(false)

    private val lock = ReentrantLock()
    private var native = 0L
    private var width = 0
    private var height = 0

    @Volatile
    var background = 0xFF1A1B26.toInt()
        set(value) {
            if (value == field) return
            field = value
            redrawAll = true
            requestFrame()
        }

    @Volatile
    var visibleHeight = 0

    private var drawn: List<Layer> = emptyList()

    @Volatile
    private var redrawAll = true
    private val dirty = DamageRegion()
    private val fills = IntArray(DamageRegion.CAPACITY * 16)

    private var buffers = BufferDamage()
    private val callback = Choreographer.FrameCallback(::frame)

    @Volatile
    var scene: List<Layer> = emptyList()
        private set

    fun attach(
        surface: android.view.Surface,
        w: Int,
        h: Int,
    ) {
        lock.withLock {
            if (native != 0L) Native.windowRelease(native)
            native = Native.windowCreate(surface, w, h, translucent)
            width = w
            height = h
            buffers = BufferDamage()
            redrawAll = true
            frameTarget = surface
            hinted = 0f
        }
        requestFrame()
    }

    /** SurfaceHolder requires that no frame uses the surface once this returns. */
    fun detach() =
        lock.withLock {
            if (native != 0L) Native.windowRelease(native)
            native = 0L
            frameTarget = null
        }

    fun release() {
        detach()
        thread.quitSafely()
    }

    @AnyThread
    fun requestFrame() {
        if (!frameRequested.compareAndSet(false, true)) return
        handler.post {
            val c = choreographer ?: Choreographer.getInstance().also { choreographer = it }
            c.postFrameCallback(callback)
        }
    }

    private fun frame(nanos: Long) {
        if (nanos - periodRead > 1_000_000_000L) {
            periodRead = nanos
            display()?.refreshRate?.takeIf { it >= 1f }?.let { vsyncPeriod = (1_000_000_000L / it).toLong() }
        }
        if (!pacer().draws(nanos, vsyncPeriod)) {
            choreographer?.postFrameCallback(callback)
            return
        }
        frameRequested.set(false)
        traced("wl.frame") {
            lock.withLock {
                if (native == 0L) return
                val started = System.nanoTime()
                active()
                val layers = synchronized(server) { traced("wl.scene") { buildScene() } }
                val changed = collectDirty(layers)
                redrawAll = changed && !draw(layers)
                drawn = layers
                scene = layers
                val busy = System.nanoTime() - started
                counter.frame(nanos, busy)
                server.recordWindowFrame(busy)
            }
        }
        synchronized(server) {
            val time = (nanos / 1_000_000).toInt()
            for (l in scene) l.surface.flushFrames(time)
        }
    }

    private fun pacer() = if (server.framesSaving) savingPacer else fullPacer

    private fun active() {
        hint(ACTIVE_RATE)
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, IDLE_AFTER_MS)
    }

    private fun hint(rate: Float) {
        val target = frameTarget ?: return
        if (rate == hinted) return
        hinted = rate
        if (Build.VERSION.SDK_INT >= 30) target.setFrameRate(rate, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
    }

    private fun collectDirty(layers: List<Layer>): Boolean {
        dirty.clear()
        for (layer in layers) {
            val store = layer.store ?: continue
            val d = synchronized(store) { store.takeDamage() } ?: continue
            dirty.addScaled(d, store.width, store.height, layer.x, layer.y, layer.width, layer.height, width, height)
        }
        if (redrawAll || layers != drawn) dirty.reset(0, 0, width, height)
        return dirty.count > 0
    }

    private fun draw(layers: List<Layer>): Boolean {
        val buffer = traced("wl.begin") { Native.windowBegin(native) }
        if (buffer == 0L) return false
        buffers.repaint(buffer, Native.windowCanary(native), dirty, width, height)
        var cleared = false
        for (layer in layers) {
            val store = layer.store ?: continue
            synchronized(store) {
                val live = store.ptr != 0L
                var replaceZero = false
                if (!cleared) {
                    val bg = background
                    val opaque = live && (store.opaque || Native.storeOpaque(store.ptr))
                    replaceZero = live && !opaque && translucent && bg == 0
                    val covers = opaque || replaceZero
                    var n = 0
                    for (i in 0 until dirty.count) {
                        n +=
                            if (covers) {
                                uncovered(dirty.rects, layer.x, layer.y, layer.x + layer.width, layer.y + layer.height, fills, i, n)
                            } else {
                                whole(dirty.rects, fills, i, n)
                            }
                    }
                    Native.windowClear(native, dirty.rects, dirty.count, fills, n, bg)
                    cleared = true
                }
                if (live) {
                    traced("wl.blit") {
                        if (replaceZero) {
                            Native.windowReplaceTransparent(native, store.ptr, layer.x, layer.y, layer.width, layer.height)
                        } else {
                            Native.windowBlit(native, store.ptr, layer.x, layer.y, layer.width, layer.height, store.opaque)
                        }
                    }
                }
            }
        }
        if (!cleared) Native.windowClear(native, dirty.rects, dirty.count, dirty.rects, dirty.count, background)
        buffers.drawn(buffer, Native.windowCanary(native))
        traced("wl.end") { Native.windowEnd(native) }
        return true
    }

    private fun buildScene(): List<Layer> {
        val g = window.xdg.effectiveGeometry
        val output = server.outputFor(window.displayId).scale
        val scale = output * fitScale(g.width * output, g.height * output, width, visibleBottom())
        val layers = ArrayList<Layer>()
        addTree(layers, window.surface, -g.x * scale, -g.y * scale, scale, inPopup = false)
        for (popup in server.popups) {
            if (server.toplevelOf(popup.surface) !== window) continue
            val origin = geometryOrigin(popup.xdg, scale) ?: continue
            val pg = popup.xdg.effectiveGeometry
            addTree(layers, popup.surface, origin.first - pg.x * scale, origin.second - pg.y * scale, scale, inPopup = true)
        }
        return layers
    }

    private fun addTree(
        layers: MutableList<Layer>,
        surface: Surface,
        x: Float,
        y: Float,
        scale: Float,
        inPopup: Boolean,
    ) {
        for (sub in surface.children) if (sub.below) addTree(layers, sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
        val store = surface.store
        val w = ((store?.width ?: surface.bufferWidth) * scale / surface.bufferScale).roundToInt()
        val h = ((store?.height ?: surface.bufferHeight) * scale / surface.bufferScale).roundToInt()
        layers += Layer(surface, store, x.roundToInt(), y.roundToInt(), w, h, scale, inPopup)
        for (sub in surface.children) if (!sub.below) addTree(layers, sub.surface, x + sub.x * scale, y + sub.y * scale, scale, inPopup)
    }

    private fun geometryOrigin(
        xdg: XdgSurface,
        scale: Float,
        depth: Int = 0,
    ): Pair<Float, Float>? {
        if (xdg.toplevel === window) return 0f to 0f
        val popup = xdg.popup ?: return null
        if (depth >= MAX_NESTING) return null
        val parent = geometryOrigin(popup.parent ?: return null, scale, depth + 1) ?: return null
        val p = popup.position
        val x = (parent.first + p.x * scale).coerceIn(0f, (width - p.width * scale).coerceAtLeast(0f))
        val y = (parent.second + p.y * scale).coerceIn(0f, (visibleBottom() - p.height * scale).coerceAtLeast(0f))
        return x to y
    }

    private fun visibleBottom() = visibleHeight.takeIf { it in 1..height } ?: height

    fun hitTest(
        x: Float,
        y: Float,
    ): SurfaceHit? {
        val layers = scene
        for (l in layers.asReversed()) {
            if (l.store == null || l.surface.destroyed || x < l.x || y < l.y || x >= l.x + l.width || y >= l.y + l.height) continue
            val lx = (x - l.x) / l.scale
            val ly = (y - l.y) / l.scale
            if (!l.surface.takesInput(lx, ly)) continue
            return SurfaceHit(l.surface, lx, ly, l.inPopup, l.scale)
        }
        val base = layers.firstOrNull { it.surface === window.surface } ?: return null
        return SurfaceHit(base.surface, (x - base.x) / base.scale, (y - base.y) / base.scale, scale = base.scale)
    }

    val hasPopups get() = scene.any { it.inPopup }

    private companion object {
        /** Linux apps draw in software under proot: following a 120 Hz screen took twice the CPU and battery. */
        const val LINUX_APP_FPS = 60

        const val SAVING_APP_FPS = 30

        const val ACTIVE_RATE = 60f

        const val IDLE_RATE = 30f

        const val IDLE_AFTER_MS = 2_000L
    }
}
