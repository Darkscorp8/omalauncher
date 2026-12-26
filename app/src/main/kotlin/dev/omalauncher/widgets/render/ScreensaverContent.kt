package dev.omalauncher.widgets.render

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import dev.omalauncher.App
import dev.omalauncher.Runtime
import dev.omalauncher.theme.WallpaperPick
import dev.omalauncher.theme.WallpaperPlace
import dev.omalauncher.theme.screensaver
import dev.omalauncher.ui.home.QuietTile
import dev.omalauncher.ui.kit.FileImage
import dev.omalauncher.widgets.TilePixels
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.delay

private const val DRIFT_EVERY_MS = 60_000L
private const val DRIFT_MS = 4_000
private const val WIDEST = 0.8f
private const val TALLEST = 0.7f

@Composable
internal fun ScreensaverContent(app: App) {
    val runtime by produceState<Runtime?>(null, app) {
        app.awaitStarted()
        value = app.runtime
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) { runtime?.let { Picked(it) } }
}

@Composable
private fun Picked(runtime: Runtime) {
    val widgets = runtime.widgets
    val file = (runtime.style.style.screensaver as? WallpaperPick.Animated)?.file
    val spec = widgets.specs.firstOrNull { it.file.name == file }?.takeIf { it.kind in WidgetEngine.SCREENSAVER_KINDS }
    val instance = spec?.let(widgets::instance)
    if (spec == null || instance == null) {
        runtime.themes.imageOn(WallpaperPlace.Home)?.let { FileImage(it, Modifier.fillMaxSize()) }
        return
    }
    val name = spec.file.name
    DisposableEffect(name) {
        widgets.windowShown(name)
        onDispose { widgets.windowHidden(name) }
    }
    key(instance) {
        when (spec.kind) {
            OwlKind.Wallpaper -> WallpaperContent(instance)
            OwlKind.Face -> WidgetContent(instance, Modifier.fillMaxSize())
            else -> DriftingTile(spec, instance, remember(spec) { widgets.tileShape(spec) })
        }
    }
}

@Composable
private fun DriftingTile(
    spec: WidgetSpec,
    instance: WidgetInstance,
    shape: TilePixels,
) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(DRIFT_EVERY_MS)
            step++
        }
    }
    val (toX, toY) = screensaverDrift(step)
    val x by animateFloatAsState(toX, tween(DRIFT_MS), label = "screensaver x")
    val y by animateFloatAsState(toY, tween(DRIFT_MS), label = "screensaver y")
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = BiasAlignment(x, y)) {
        val scale = screensaverScale(shape.widthPx, shape.heightPx, constraints.maxWidth, constraints.maxHeight)
        val density = LocalDensity.current
        val width = with(density) { shape.widthPx.toDp() }
        val height = with(density) { shape.heightPx.toDp() }
        Box(Modifier.size(width * scale, height * scale), contentAlignment = Alignment.Center) {
            QuietTile(
                spec,
                instance,
                shape.cells,
                Modifier.requiredSize(width, height).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
        }
    }
}

internal fun screensaverScale(
    width: Int,
    height: Int,
    screenWidth: Int,
    screenHeight: Int,
): Float = minOf(screenWidth * WIDEST / width, screenHeight * TALLEST / height)

internal fun screensaverDrift(step: Int): Pair<Float, Float> = spread(step, 0.618034) to spread(step, 0.754878)

private fun spread(
    step: Int,
    by: Double,
): Float = ((0.5 + step * by) % 1 * 2 - 1).toFloat()
