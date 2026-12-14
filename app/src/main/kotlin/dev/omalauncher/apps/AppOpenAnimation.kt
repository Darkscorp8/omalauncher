package dev.omalauncher.apps

import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.MotionEvent
import android.view.View
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.theme.Style
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

internal fun launchFlags(
    animated: Boolean,
    extra: Int = 0,
) = Intent.FLAG_ACTIVITY_NEW_TASK or extra or (if (animated) 0 else Intent.FLAG_ACTIVITY_NO_ANIMATION)

internal fun tapStillFresh(
    tappedAt: Long,
    now: Long,
) = tappedAt != 0L && now - tappedAt in 0..AppOpenAnimation.TAP_FRESH_MS

enum class HomeTransitionPhase { IDLE, LAUNCHING, RETURNING }

class AppOpenAnimation {
    val bounds = IconBoundsRegistry()

    var activeTransition by mutableStateOf<AppTransition?>(null)
        private set
    var phase by mutableStateOf(HomeTransitionPhase.IDLE)
        private set

    private var view = WeakReference<View>(null)
    private var x = 0f
    private var y = 0f
    private var tappedAt = 0L
    @Volatile var lastDisplayId: Int = Display.DEFAULT_DISPLAY
        private set

    @MainThread
    fun touched(
        view: View,
        event: MotionEvent,
    ) {
        if (event.actionMasked != MotionEvent.ACTION_UP) return
        this.view = WeakReference(view)
        x = event.x
        y = event.y
        tappedAt = event.eventTime
        lastDisplayId = view.display?.displayId ?: Display.DEFAULT_DISPLAY
    }

    fun transitionFor(
        style: Style,
        key: String?,
        reduceMotion: Boolean,
        displayId: Int = lastDisplayId,
    ): AppTransition {
        val rect = key?.let { bounds.lookup(it, displayId) }
        return AppTransition.resolve(style, rect, reduceMotion).also {
            if (it.enabled) {
                activeTransition = it
                phase = HomeTransitionPhase.LAUNCHING
            }
        }
    }

    @MainThread
    fun onHomeStopped() {
        if (phase == HomeTransitionPhase.LAUNCHING) phase = HomeTransitionPhase.IDLE
    }

    @MainThread
    fun onHomeResumed() {
        if (activeTransition != null) phase = HomeTransitionPhase.RETURNING
    }

    @MainThread
    fun clearTransition() {
        activeTransition = null
        phase = HomeTransitionPhase.IDLE
    }

    @MainThread
    fun options(animated: Boolean): Bundle? =
        if (animated) {
            options(
                AppTransition(
                    preset = TransitionPreset.REVEAL,
                    sourceBounds = null,
                    cornerRadiusDp = 0f,
                    initialScale = TransitionPreset.REVEAL.initialScale,
                    durationMs = TransitionPreset.REVEAL.baseDurationMs,
                    dimAlpha = 0f,
                    blurRadiusDp = 0f,
                    interpolator = TransitionPreset.REVEAL.interpolator,
                ),
            )
        } else {
            null
        }

    @MainThread
    fun options(transition: AppTransition): Bundle? {
        if (!transition.enabled) return null
        val source = view.get()?.takeIf { it.isAttachedToWindow } ?: return null
        val rect =
            transition.sourceBounds ?: run {
                if (!tapStillFresh(tappedAt, SystemClock.uptimeMillis())) return null
                val size = (ICON_DP * source.resources.displayMetrics.density).roundToInt()
                val left = x.roundToInt() - size / 2
                val top = y.roundToInt() - size / 2
                BoundRect(left, top, left + size, top + size)
            }
        return when (transition.preset) {
            TransitionPreset.NONE -> null
            TransitionPreset.REVEAL ->
                ActivityOptions.makeClipRevealAnimation(source, rect.left, rect.top, rect.width, rect.height).toBundle()
            TransitionPreset.SCALE, TransitionPreset.FADE ->
                ActivityOptions.makeScaleUpAnimation(source, rect.left, rect.top, rect.width, rect.height).toBundle()
        }
    }

    fun sourceBoundsRect(transition: AppTransition): Rect? =
        if (transition.enabled) transition.sourceBounds?.toAndroidRect() else null

    companion object {
        const val TAP_FRESH_MS = 1000L
        private const val ICON_DP = 56
    }
}
