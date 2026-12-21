package dev.omalauncher.ui.bubble

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.MainThread
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityOptionsCompat
import dev.omalauncher.Runtime
import dev.omalauncher.ui.Overlay
import dev.omalauncher.ui.voice.PixelBin
import kotlin.math.roundToInt

class OverlayBubbles(
    private val context: Context,
    private val runtime: () -> Runtime?,
) {
    private val main = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val bin = Overlay(context, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
    private var overBin by mutableStateOf(false)
    private val shown = LinkedHashMap<String, Shown>()

    val touched: Boolean
        @MainThread get() = shown.values.any { it.touched }

    @MainThread
    fun show(bubbles: List<ShownBubble>) {
        val ids = bubbles.mapTo(HashSet()) { it.entry.id }
        shown.keys.filter { it !in ids }.forEach { shown.remove(it)?.destroy() }
        for (b in bubbles) {
            if (b.entry.id !in shown) shown[b.entry.id] = Shown(b).also { it.show() }
        }
        if (shown.isEmpty()) {
            bin.hide()
        } else if (!bin.shown) {
            bin.show { Bin() }
            bin.visible(false)
        }
        arrange(animate = true)
    }

    @MainThread
    fun hide() = show(emptyList())

    @MainThread
    fun turned() = arrange(animate = false)

    @MainThread
    fun letThrough(area: RectF): Boolean {
        var any = false
        for (s in shown.values) {
            val at = s.overlay.center() ?: continue
            if (!s.room().under(at, area.left, area.top, area.right, area.bottom)) continue
            s.overlay.touchable(false)
            any = true
        }
        return any
    }

    @MainThread
    fun touchable() = shown.values.forEach { it.overlay.touchable(true) }

    @MainThread
    fun destroy() {
        hide()
        bin.destroy()
    }

    private fun screen(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return context.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        val bounds = context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    private fun arrange(animate: Boolean) {
        val bubbles = runtime()?.bubbles ?: return
        val list = shown.values.toList()
        val (_, height) = screen()
        val tops = stack(list.map { Stacked(it.side, bubbles.place(it.id)) }, height, (BubbleSize.GAP.value * density).roundToInt())
        list.forEachIndexed { i, s ->
            if (s.touched) return@forEachIndexed
            s.slideTo(s.room().edge(bubbles.place(s.id).right).roundToInt(), tops[i].roundToInt(), animate && s.placed)
        }
    }

    private fun nearBin(
        room: BubbleRoom,
        x: Int,
        y: Int,
    ): Boolean {
        val (bx, by) = bin.center() ?: return false
        return room.reaches(x.toFloat(), y.toFloat(), bx, by)
    }

    @Composable
    private fun Bin() {
        PixelBin(overBin, Modifier.padding(bottom = BIN_GAP).size(BubbleSize.BIN))
    }

    private inner class Shown(
        private val bubble: ShownBubble,
    ) {
        val id get() = bubble.entry.id
        val side get() = (bubble.entry.side.value * density).roundToInt()
        val overlay = Overlay(context, movable = true, onTouch = ::touch)
        var touched = false
            private set
        var placed = false
            private set

        private var spec: BubbleSpec? = null
        private var pressed by mutableStateOf(false)
        private val gesture = BubbleTouch(slop)
        private var x = 0
        private var y = 0
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var settling: ValueAnimator? = null

        private val hold =
            Runnable {
                if (!gesture.hold()) return@Runnable
                pressed = false
                overlay.haptic(HapticFeedbackConstants.LONG_PRESS)
                spec?.onHold?.invoke()
            }

        private val openInstead =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry =
                    object : ActivityResultRegistry() {
                        override fun <I, O> onLaunch(
                            requestCode: Int,
                            contract: ActivityResultContract<I, O>,
                            input: I,
                            options: ActivityOptionsCompat?,
                        ) {
                            spec?.onHold?.invoke()
                        }
                    }
            }

        fun room() = screen().let { (w, h) -> BubbleRoom(w, h, side) }

        fun show() = overlay.show { Face() }

        fun destroy() {
            main.removeCallbacks(hold)
            settling?.cancel()
            overlay.destroy()
        }

        fun slideTo(
            toX: Int,
            toY: Int,
            animate: Boolean,
        ) {
            settling?.cancel()
            placed = true
            if (!animate) return moveTo(toX, toY)
            val fromX = x
            val fromY = y
            settling =
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = SNAP_MS
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        moveTo((fromX + (toX - fromX) * f).roundToInt(), (fromY + (toY - fromY) * f).roundToInt())
                    }
                    start()
                }
        }

        private fun moveTo(
            nx: Int,
            ny: Int,
        ) {
            x = nx
            y = ny
            overlay.place(nx, ny)
        }

        @Composable
        private fun Face() {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides openInstead) {
                val made = bubble.source.spec(id, BubbleSurface.OverApps)
                SideEffect { spec = made }
                Box(Modifier.size(bubble.entry.side)) { if (made != null) made.face(pressed) }
            }
        }

        private fun touch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touched = true
                    settling?.cancel()
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    gesture.down(x.toFloat(), y.toFloat())
                    pressed = true
                    main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val started = !gesture.dragging
                    val moved = gesture.move(e.rawX - lastRawX, e.rawY - lastRawY)
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    if (moved != null) {
                        if (started) {
                            main.removeCallbacks(hold)
                            pressed = false
                            bin.visible(true)
                        }
                        val room = room()
                        moveTo(moved.first.coerceIn(room.left, room.right).roundToInt(), moved.second.coerceIn(0f, room.bottom).roundToInt())
                        val over = nearBin(room, x, y)
                        if (over && !overBin) overlay.haptic(HapticFeedbackConstants.CLOCK_TICK)
                        overBin = over
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touched = false
                    main.removeCallbacks(hold)
                    pressed = false
                    when (gesture.up(cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL)) {
                        BubbleRelease.Tapped -> spec?.onTap?.invoke()
                        BubbleRelease.Dragged -> {
                            bin.visible(false)
                            val drop = overBin
                            overBin = false
                            if (drop) spec?.onDrop?.invoke() else runtime()?.bubbles?.settle(id, room().place(x.toFloat(), y.toFloat()))
                            arrange(animate = true)
                        }
                        BubbleRelease.Held, BubbleRelease.Cancelled -> Unit
                    }
                }
            }
            return true
        }
    }

    private companion object {
        const val SNAP_MS = 250L
    }
}
