package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

internal class TileBarPlace(
    private val around: IntRect,
    private val left: Int,
    private val area: IntRect,
    private val gap: Int,
    private val inset: Int,
    least: Int,
) {
    private val above = around.top - gap - area.top
    private val below = area.bottom - around.bottom - gap
    private val beside = maxOf(above, below).takeIf { it >= least }

    val maxHeight: Int = beside ?: (area.bottom - maxOf(around.top + inset, area.top)).coerceAtLeast(0)

    fun at(size: IntSize): IntOffset {
        val x = left.coerceAtMost(area.right - size.width).coerceAtLeast(area.left)
        return when {
            size.height <= above -> IntOffset(x, around.top - gap - size.height)
            size.height <= below -> IntOffset(x, around.bottom + gap)
            else -> IntOffset(around.center.x - size.width / 2, maxOf(around.top + inset, area.top))
        }
    }
}

@Composable
internal fun TileBar(
    around: IntRect,
    left: Int,
    area: IntRect,
    onBar: (IntRect?) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val place =
        with(LocalDensity.current) {
            TileBarPlace(around, left, area, gap = 8.dp.roundToPx(), inset = 28.dp.roundToPx(), least = 160.dp.roundToPx())
        }
    DisposableEffect(Unit) { onDispose { onBar(null) } }
    Box(
        modifier
            .layout { measurable, constraints ->
                val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = place.maxHeight))
                layout(bar.width, bar.height) { bar.place(place.at(IntSize(bar.width, bar.height))) }
            }.onSizeChanged { onBar(IntRect(place.at(it), it)) }
            .verticalScroll(rememberScrollState()),
    ) { content() }
}
