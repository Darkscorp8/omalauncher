package dev.omalauncher.ui

import android.content.ContentResolver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import dev.omalauncher.system.changeObserver
import dev.omalauncher.system.defaultRefreshMilliHz
import dev.omalauncher.widgets.runtime.PowerChoice

enum class EffectTier(
    val blurScale: Int,
    val decorative: Boolean,
) {
    FULL(8, decorative = true),
    REDUCED(16, decorative = true),
    MINIMAL(16, decorative = false),
    ;

    fun degraded() = entries[minOf(ordinal + 1, entries.lastIndex)]

    fun restored() = entries[maxOf(ordinal - 1, 0)]
}

enum class EffectReason { FULL_QUALITY, ECONOMY_PROFILE, POWER_SAVING, FRAME_OVERLOAD }

data class EffectFloor(
    val tier: EffectTier,
    val reason: EffectReason,
    val adaptive: Boolean,
) {
    companion object {
        fun of(
            choice: PowerChoice,
            saving: Boolean,
        ): EffectFloor =
            when (choice) {
                PowerChoice.PERFORMANCE -> EffectFloor(EffectTier.FULL, EffectReason.FULL_QUALITY, adaptive = false)
                PowerChoice.BALANCED ->
                    if (saving) {
                        EffectFloor(EffectTier.REDUCED, EffectReason.POWER_SAVING, adaptive = true)
                    } else {
                        EffectFloor(EffectTier.FULL, EffectReason.FULL_QUALITY, adaptive = true)
                    }
                PowerChoice.ECONOMY -> EffectFloor(EffectTier.REDUCED, EffectReason.ECONOMY_PROFILE, adaptive = true)
            }
    }
}

class EffectGovernor(
    initial: EffectFloor = EffectFloor.of(PowerChoice.BALANCED, saving = false),
) {
    var tier by mutableStateOf(EffectTier.FULL)
        private set

    var reason by mutableStateOf(EffectReason.FULL_QUALITY)
        private set

    private var floor = initial
    private var transient = EffectTier.FULL
    private var periodNanos = 0L
    private var runFrames = 0
    private var last = 0L
    private var rendered = 0L
    private var windowRendered = 0L
    private var windowLost = 0L
    private var overloaded = 0
    private var calm = 0
    private var stepAt = -DWELL_NANOS

    init {
        publish()
    }

    fun setFloor(next: EffectFloor) {
        floor = next
        publish()
    }

    fun beginRun(periodNanos: Long) {
        this.periodNanos = periodNanos
        runFrames = 0
    }

    fun frame(nowNanos: Long) {
        runFrames++
        val interval = nowNanos - last
        last = nowNanos
        if (runFrames <= COLD_FRAMES) return
        rendered += interval
        windowRendered += interval
        if (interval > periodNanos * 3 / 2) windowLost += interval - periodNanos
        if (windowRendered >= WINDOW_NANOS) closeWindow()
    }

    private fun closeWindow() {
        val ratio = windowLost.toDouble() / windowRendered
        windowRendered = 0
        windowLost = 0
        when {
            ratio >= OVERLOAD_RATIO -> {
                overloaded++
                calm = 0
            }
            ratio <= CALM_RATIO -> {
                calm++
                overloaded = 0
            }
            else -> {
                overloaded = 0
                calm = 0
            }
        }
        if (floor.adaptive && rendered - stepAt >= DWELL_NANOS) {
            if (overloaded >= SUSTAINED_WINDOWS && transient != EffectTier.MINIMAL) {
                step(transient.degraded())
            } else if (calm >= CALM_WINDOWS && transient != EffectTier.FULL) {
                step(transient.restored())
            }
        }
        publish()
    }

    private fun step(next: EffectTier) {
        transient = next
        stepAt = rendered
        overloaded = 0
        calm = 0
    }

    private fun publish() {
        if (!floor.adaptive) transient = EffectTier.FULL
        val overloadTier = transient > floor.tier
        tier = if (overloadTier) transient else floor.tier
        reason = if (overloadTier) EffectReason.FRAME_OVERLOAD else floor.reason
    }

    private companion object {
        const val COLD_FRAMES = 2
        const val WINDOW_NANOS = 1_000_000_000L
        const val DWELL_NANOS = 3_000_000_000L
        const val OVERLOAD_RATIO = 0.25
        const val CALM_RATIO = 0.05
        const val SUSTAINED_WINDOWS = 2
        const val CALM_WINDOWS = 5
    }
}

data class EffectQuality(
    val tier: EffectTier,
    val reduceMotion: Boolean,
) {
    val blurScale: Int get() = tier.blurScale

    val decorative: Boolean get() = tier.decorative && !reduceMotion
}

val LocalEffectQuality = compositionLocalOf { EffectQuality(EffectTier.FULL, reduceMotion = false) }

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    var reduce by remember { mutableStateOf(animatorsOff(context.contentResolver)) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = changeObserver(Handler(Looper.getMainLooper())) { reduce = animatorsOff(resolver) }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduce
}

internal fun animatorsOff(resolver: ContentResolver) = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

@Composable
fun EffectFrames(
    governor: EffectGovernor,
    active: Boolean,
) {
    val context = LocalContext.current
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        governor.beginRun(nanosPerFrame(defaultRefreshMilliHz(context)))
        while (true) governor.frame(withFrameNanos { it })
    }
}

internal fun nanosPerFrame(refreshMilliHz: Int): Long = 1_000_000_000_000L / refreshMilliHz
