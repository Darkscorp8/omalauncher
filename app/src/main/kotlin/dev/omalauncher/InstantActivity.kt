package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.window.SplashScreen
import dev.omalauncher.apps.AppTransition
import dev.omalauncher.apps.BoundRect
import dev.omalauncher.apps.TransitionInterpolator
import dev.omalauncher.apps.TransitionPreset
import dev.omalauncher.ui.InputRouter
import dev.omalauncher.ui.KeyRouteRequest
import dev.omalauncher.ui.RoutingDecision
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.doOnPreDraw
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.SystemBarsEffect
import dev.omalauncher.system.animatorsOff
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.keyPressed
import dev.omalauncher.ui.keysRoot
import dev.omalauncher.ui.keysFocused
import dev.omalauncher.ui.keysStartAgain
import dev.omalauncher.ui.movesFocus
import java.util.Collections
import java.util.WeakHashMap
import dev.omalauncher.system.AppLanguage

abstract class InstantActivity : ComponentActivity() {
    private var hidden by mutableStateOf(false)
    private var leaving by mutableStateOf(false)
    private var pendingLeave: (() -> Unit)? = null
    private var background: Drawable? = null
    private var transitionSpec: AppTransition = AppTransition.DISABLED
    protected var predictiveBackProgress by mutableFloatStateOf(0f)

    protected val runtime get() = (application as App).runtime

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    /** While a backup or device transfer runs, Android gives the process a plain Application, and a Recents card can still start the screen in it. */
    final override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application !is App) {
            finish()
            return
        }
        transitionSpec = readTransition(intent)
        create(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        transitionSpec = readTransition(intent)
    }

    protected abstract fun create(savedInstanceState: Bundle?)

    protected fun setInstantContent(content: @Composable () -> Unit) {
        applySystemBars(this, Palette.isLight)
        setContent {
            SystemBarsEffect(this)
            val spec = transitionSpec
            val animated = spec.enabled && !animatorsOff(contentResolver)
            val progress = remember(spec) { Animatable(if (animated) 0f else 1f) }
            var containerSize by remember { mutableStateOf(IntSize.Zero) }
            val density = LocalDensity.current

            LaunchedEffect(spec, animated) {
                if (animated) {
                    progress.animateTo(1f, tween(spec.durationMs, easing = easingFor(spec.interpolator)))
                } else {
                    progress.snapTo(1f)
                }
            }

            LaunchedEffect(leaving) {
                if (!leaving) return@LaunchedEffect
                val then = pendingLeave ?: return@LaunchedEffect
                if (animated && Build.VERSION.SDK_INT >= 30) {
                    progress.animateTo(0f, tween(spec.durationMs, easing = easingFor(spec.interpolator)))
                    finishLeave(then)
                }
            }

            if (!hidden) {
                val p = (progress.value * (1f - predictiveBackProgress * 0.14f)).coerceIn(0f, 1f)
                val radiusPx = with(density) { (spec.cornerRadiusDp * (1f - p) + 24f * predictiveBackProgress).dp.toPx() }
                val transformModifier =
                    if (animated || predictiveBackProgress > 0f) {
                        Modifier.graphicsLayer {
                            val w = containerSize.width.toFloat()
                            val h = containerSize.height.toFloat()
                            val bounds = spec.sourceBounds
                            val (scale, tx, ty) =
                                if (bounds != null && w > 0f && h > 0f) {
                                    val sx = (bounds.width / w).coerceIn(0.08f, 1f)
                                    val sy = (bounds.height / h).coerceIn(0.08f, 1f)
                                    val startScale =
                                        when (spec.preset) {
                                            TransitionPreset.SCALE -> minOf(sx, sy)
                                            TransitionPreset.REVEAL -> maxOf(minOf(sx, sy), 0.72f)
                                            else -> spec.initialScale
                                        }
                                    val dx = (bounds.left + bounds.width / 2f) - w / 2f
                                    val dy = (bounds.top + bounds.height / 2f) - h / 2f
                                    Triple(lerp(startScale, 1f, p), lerp(dx, 0f, p), lerp(dy, 0f, p))
                                } else {
                                    Triple(lerp(spec.initialScale, 1f, p), 0f, 0f)
                                }
                            scaleX = scale
                            scaleY = scale
                            translationX = tx
                            translationY = ty
                            alpha = if (animated) (p * 2f).coerceIn(0f, 1f) else 1f
                            if (radiusPx > 0.5f) {
                                shape = RoundedCornerShape(radiusPx)
                                clip = true
                            }
                        }
                    } else {
                        Modifier
                    }
                KeyIndicated {
                    LauncherDirection {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .onSizeChanged { containerSize = it }
                                .then(transformModifier)
                                .keysRoot(),
                        ) {
                            content()
                        }
                    }
                }
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (application is App) {
            val decor = window.decorView
            val displayId = decor.display?.displayId ?: 0
            if (InputRouter.trackMotion(runtime.inputRouter, decor, displayId, event) == RoutingDecision.CANCELLED &&
                (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP)
            ) {
                return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    // Lint flags super.dispatchKeyEvent: ComponentActivity marks its override @RestrictTo, but Activity's is public API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val decor = window.decorView
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down) keyPressed(decor)
        if (application is App) {
            val displayId = decor.display?.displayId ?: 0
            val decision =
                runtime.inputRouter.routeKey(
                    request = KeyRouteRequest.from(decor, displayId, event),
                    onFocusRecovery = {
                        (movesFocus(event.keyCode) && keysStartAgain(decor)) ||
                            (event.isPrintingKey && !keysFocused(decor) && keysStartAgain(decor).let { false })
                    },
                )
            if (decision != RoutingDecision.PASS_THROUGH) return true
        } else {
            if (down && movesFocus(event.keyCode) && keysStartAgain(decor)) return true
            if (down && event.isPrintingKey && !keysFocused(decor)) keysStartAgain(decor)
        }
        return super.dispatchKeyEvent(event) || escapeAsBack(event)
    }

    override fun onPause() {
        super.onPause()
        if (application is App) runtime.inputRouter.onFocusLost(window.decorView)
    }

    /** Android shows no starting window, in a color fixed in the theme, for a translucent activity. */
    protected fun openOverPrevious(onShown: () -> Unit) {
        window.setBackgroundDrawable(Palette.background.toArgb().toDrawable())
        val decor = window.decorView
        decor.doOnPreDraw {
            decor.viewTreeObserver.registerFrameCommitCallback {
                decor.post {
                    if (Build.VERSION.SDK_INT >= 30 && !leaving) setTranslucent(false)
                    onShown()
                }
            }
        }
    }

    fun closeInstantly() = leave { finishAndRemoveTask() }

    fun backInstantly() = leave { moveTaskToBack(true) }

    @Composable
    protected fun PredictiveLeaveBack(
        enabled: Boolean = true,
        onBack: () -> Unit,
    ) {
        PredictiveBackHandler(enabled = enabled) { progress ->
            try {
                progress.collect { event ->
                    predictiveBackProgress = if (animatorsOff(contentResolver)) 0f else event.progress.coerceIn(0f, 1f)
                }
                onBack()
            } catch (_: CancellationException) {
                predictiveBackProgress = 0f
            }
        }
    }

    /** Android animates a task closing or going to the back whatever the app asks. */
    private fun leave(then: () -> Unit) {
        if (leaving) return
        pendingLeave = then
        leaving = true
        if (Build.VERSION.SDK_INT < 30) return then()
        setTranslucent(true)
        if (transitionSpec.enabled && !animatorsOff(contentResolver)) {
            background = window.decorView.background
            window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            return
        }
        // Until the system has made it see-through, an empty window shows black.
        window.decorView.postDelayed({
            finishLeave(then)
        }, SEE_THROUGH_MS)
    }

    private fun finishLeave(then: () -> Unit) {
        hidden = true
        if (background == null) background = window.decorView.background
        window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        if (Build.VERSION.SDK_INT >= 34 && transitionSpec.enabled) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        window.decorView.postOnAnimation(then)
    }

    protected fun describeTask(
        label: String,
        appIcon: Bitmap?,
    ) {
        val icon = appIcon ?: taskIcon(label, Palette.background.toArgb(), Palette.accent.toArgb())
        val description =
            if (Build.VERSION.SDK_INT >= 37) {
                ActivityManager.TaskDescription
                    .Builder()
                    .setLabel(label)
                    .setIcon(Icon.createWithBitmap(icon))
                    .setPrimaryColor(Palette.background.toArgb())
                    .build()
            } else {
                // Builder.setIcon(Icon) is API 37+; the bitmap constructor still works before that.
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, icon, Palette.background.toArgb())
            }
        setTaskDescription(description)
    }

    override fun onRestart() {
        super.onRestart()
        if (!leaving || isFinishing) return
        leaving = false
        pendingLeave = null
        predictiveBackProgress = 0f
        background?.let(window::setBackgroundDrawable)
        hidden = false
        if (Build.VERSION.SDK_INT >= 30) setTranslucent(false)
    }

    companion object {
        private const val SEE_THROUGH_MS = 80L
        private const val EXTRA_TRANSITION_PRESET = "omalauncher.transition.preset"
        private const val EXTRA_TRANSITION_DURATION = "omalauncher.transition.duration"
        private const val EXTRA_TRANSITION_RADIUS = "omalauncher.transition.radius"
        private const val EXTRA_TRANSITION_SCALE = "omalauncher.transition.scale"
        private const val EXTRA_SOURCE_BOUNDS = "omalauncher.transition.bounds"

        fun startInstantly(
            context: Context,
            intent: Intent,
            transition: AppTransition? = null,
            launchDisplayId: Int? = null,
        ) {
            if (transition != null && transition.enabled) {
                intent.putExtra(EXTRA_TRANSITION_PRESET, transition.preset.id)
                intent.putExtra(EXTRA_TRANSITION_DURATION, transition.durationMs)
                intent.putExtra(EXTRA_TRANSITION_RADIUS, transition.cornerRadiusDp)
                intent.putExtra(EXTRA_TRANSITION_SCALE, transition.initialScale)
                transition.sourceBounds?.toAndroidRect()?.let { intent.putExtra(EXTRA_SOURCE_BOUNDS, it) }
            }
            val options =
                when {
                    Build.VERSION.SDK_INT >= 33 -> ActivityOptions.makeBasic().setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)
                    launchDisplayId != null -> ActivityOptions.makeBasic()
                    else -> null
                }
            if (launchDisplayId != null) options?.setLaunchDisplayId(launchDisplayId)
            val launchIntent = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            try {
                context.startActivity(launchIntent, options?.toBundle())
            } catch (e: RuntimeException) {
                if (launchDisplayId == null || (e !is SecurityException && e !is IllegalArgumentException)) throw e
                val fallback =
                    if (Build.VERSION.SDK_INT >= 33) {
                        ActivityOptions.makeBasic().setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR).toBundle()
                    } else {
                        null
                    }
                context.startActivity(launchIntent, fallback)
            }
        }

        internal fun readTransition(intent: Intent?): AppTransition {
            val presetId = intent?.getStringExtra(EXTRA_TRANSITION_PRESET) ?: return AppTransition.DISABLED
            val preset = TransitionPreset.fromId(presetId)
            if (preset == TransitionPreset.NONE) return AppTransition.DISABLED
            val duration = intent.getIntExtra(EXTRA_TRANSITION_DURATION, preset.baseDurationMs).coerceIn(0, 1200)
            if (duration <= 0) return AppTransition.DISABLED
            val rect =
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_SOURCE_BOUNDS, Rect::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_SOURCE_BOUNDS)
                }
            return AppTransition(
                preset = preset,
                sourceBounds = rect?.let { BoundRect(it.left, it.top, it.right, it.bottom) }?.takeIf { !it.isEmpty },
                cornerRadiusDp = intent.getFloatExtra(EXTRA_TRANSITION_RADIUS, 24f),
                initialScale = intent.getFloatExtra(EXTRA_TRANSITION_SCALE, preset.initialScale),
                durationMs = duration,
                dimAlpha = 0f,
                blurRadiusDp = 0f,
                interpolator = preset.interpolator,
            )
        }
    }
}

private fun lerp(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + (stop - start) * fraction

private fun easingFor(interpolator: TransitionInterpolator) =
    when (interpolator) {
        TransitionInterpolator.FAST_OUT_SLOW_IN -> CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
        TransitionInterpolator.EMPHASIZED -> CubicBezierEasing(0.2f, 0f, 0f, 1f)
        TransitionInterpolator.LINEAR -> LinearEasing
    }

/** Android leaves Esc unhandled. The emulator's keyboard can report Shift held. */
internal fun ComponentActivity.escapeAsBack(event: KeyEvent): Boolean {
    if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) return false
    // Only a press seen here: the Esc of Super+Esc, which left another window, lifts in this one.
    if (event.action == KeyEvent.ACTION_DOWN) {
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        escapesDown += this
        return true
    }
    if (!escapesDown.remove(this)) return false
    if (!event.isCanceled) onBackPressedDispatcher.onBackPressed()
    return true
}

private val escapesDown = Collections.newSetFromMap(WeakHashMap<ComponentActivity, Boolean>())
