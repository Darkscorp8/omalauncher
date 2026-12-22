package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize

internal class TileMirror(
    val layer: GraphicsLayer,
) {
    var size by mutableStateOf(IntSize.Zero)
}

@Composable
internal fun Modifier.mirroredForLook(
    state: LauncherState,
    key: String,
): Modifier {
    if (state.lookEditing != key) return this
    val layer = rememberGraphicsLayer()
    val mirror = remember(layer) { TileMirror(layer) }
    DisposableEffect(mirror) {
        state.lookTile = mirror
        onDispose { if (state.lookTile === mirror) state.lookTile = null }
    }
    return onSizeChanged { mirror.size = it }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }
}

@Composable
internal fun MirroredTile(
    mirror: TileMirror,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val fit = fitInside(mirror.size, IntSize(constraints.maxWidth, constraints.maxHeight))
        val (width, height) = with(LocalDensity.current) { (mirror.size.width * fit).toDp() to (mirror.size.height * fit).toDp() }
        Box(
            Modifier.size(width, height).drawBehind {
                if (!mirror.layer.isReleased) scale(fit, Offset.Zero) { drawLayer(mirror.layer) }
            },
        )
    }
}

internal fun fitInside(
    tile: IntSize,
    room: IntSize,
): Float = if (tile.width <= 0 || tile.height <= 0) 0f else minOf(room.width / tile.width.toFloat(), room.height / tile.height.toFloat(), 1f)
