package dev.omalauncher.ui.bubble

import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot

internal object BubbleSize {
    val ORB = 109.dp
    val SMALL = 60.dp
    val BIN = 56.dp
    val GAP = 8.dp
    const val START = 0.6f
}

data class BubblePlace(
    val right: Boolean = true,
    val down: Float = BubbleSize.START,
)

internal class BubbleRoom(
    width: Int,
    height: Int,
    private val side: Int,
) {
    val left = -side * OVERHANG
    val right = width - side + side * OVERHANG
    val bottom = (height - side).coerceAtLeast(0).toFloat()

    fun edge(onRight: Boolean) = if (onRight) right else left

    fun onRight(x: Float) = x > (left + right) / 2

    fun under(
        center: Pair<Float, Float>,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) = abs(center.first - center.first.coerceIn(left, right)) <= side / 2f &&
        abs(center.second - center.second.coerceIn(top, bottom)) <= side / 2f

    fun down(y: Float) = if (bottom > 0f) y.coerceIn(0f, bottom) / bottom else BubbleSize.START

    fun place(
        x: Float,
        y: Float,
    ) = BubblePlace(onRight(x), down(y))

    fun reaches(
        x: Float,
        y: Float,
        binX: Float,
        binY: Float,
    ) = hypot(x + side / 2f - binX, y + side / 2f - binY) < side * DROP_REACH

    private companion object {
        const val OVERHANG = 0.2f
        const val DROP_REACH = 0.5f
    }
}

internal class Stacked(
    val side: Int,
    val place: BubblePlace,
)

internal fun stack(
    bubbles: List<Stacked>,
    height: Int,
    gap: Int,
): List<Float> {
    val tops = FloatArray(bubbles.size)
    for (right in listOf(false, true)) {
        val edge = bubbles.indices.filter { bubbles[it].place.right == right }.sortedBy { bubbles[it].place.down }
        var floor = 0f
        for (i in edge) {
            val b = bubbles[i]
            val wanted = b.place.down * (height - b.side).coerceAtLeast(0)
            tops[i] = maxOf(wanted, floor)
            floor = tops[i] + b.side + gap
        }
        var ceiling = height.toFloat()
        for (i in edge.reversed()) {
            tops[i] = minOf(tops[i], ceiling - bubbles[i].side).coerceAtLeast(0f)
            ceiling = tops[i] - gap
        }
    }
    return tops.toList()
}
