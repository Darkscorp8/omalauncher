package dev.omalauncher.theme

import androidx.annotation.StringRes
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

enum class TileShape(
    val id: String,
    @StringRes val label: Int,
    private val corners: List<Dp> = emptyList(),
) {
    Rounded("rounded", R.string.home_look_shape_rounded),
    None("none", R.string.home_look_shape_none),
    Capsule("capsule", R.string.home_look_shape_capsule),
    LeafLeft("leaf-left", R.string.home_look_shape_leaf_left, listOf(SHARP, FULL, SHARP, FULL)),
    LeafRight("leaf-right", R.string.home_look_shape_leaf_right, listOf(FULL, SHARP, FULL, SHARP)),
    DropLeft("drop-left", R.string.home_look_shape_drop_left, listOf(SHARP, FULL, FULL, FULL)),
    DropRight("drop-right", R.string.home_look_shape_drop_right, listOf(FULL, SHARP, FULL, FULL)),
    ;

    fun outline(
        radius: Dp,
        scale: Float,
    ): Shape =
        when {
            this == Capsule -> RoundedCornerShape(50)
            this == None || scale == 0f -> RectangleShape
            this == Rounded -> RoundedCornerShape(radius * scale)
            else -> corners.map { it * scale }.let { (topLeft, topRight, bottomRight, bottomLeft) -> AbsoluteRoundedCornerShape(topLeft, topRight, bottomRight, bottomLeft) }
        }

    fun smallestCorner(
        radius: Dp,
        scale: Float,
        width: Dp,
        height: Dp,
    ): Dp =
        when (this) {
            Capsule -> minOf(width, height) / 2
            None -> radius
            Rounded -> radius * scale
            else -> corners.min() * scale
        }

    companion object {
        fun of(id: String?): TileShape = entries.firstOrNull { it.id == id } ?: Rounded
    }
}

private val SHARP = 12.dp

private val FULL = 32.dp
