package dev.omalauncher.widgets.render

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke

internal class CanvasStyles {
    private var cachedStroke: Stroke? = null

    fun stroke(
        brush: Brush?,
        width: Float,
        cap: StrokeCap,
    ): Stroke? {
        if (brush == null) return null
        return cachedStroke?.takeIf { it.width == width && it.cap == cap } ?: Stroke(width, cap = cap).also { cachedStroke = it }
    }
}

private inline fun paintStyles(
    fill: Brush?,
    stroke: Brush?,
    style: Stroke?,
    draw: (Brush, DrawStyle) -> Unit,
) {
    if (fill != null) draw(fill, Fill)
    if (stroke != null) draw(stroke, checkNotNull(style))
}

internal fun DrawScope.styledRect(
    v: FloatArray,
    radius: CornerRadius,
    fill: Brush?,
    stroke: Brush?,
    style: Stroke?,
    alpha: Float,
) = paintStyles(fill, stroke, style) { b, s ->
    drawRoundRect(b, Offset(v[0], v[1]), Size(v[2], v[3]), radius, alpha = alpha, style = s)
}

internal fun DrawScope.styledCircle(
    v: FloatArray,
    fill: Brush?,
    stroke: Brush?,
    style: Stroke?,
    alpha: Float,
) = paintStyles(fill, stroke, style) { b, s ->
    drawCircle(b, v[2], Offset(v[0], v[1]), alpha = alpha, style = s)
}

internal fun DrawScope.styledArc(
    v: FloatArray,
    fill: Brush?,
    stroke: Brush?,
    style: Stroke?,
    alpha: Float,
) {
    val r = v[2]
    val topLeft = Offset(v[0] - r, v[1] - r)
    paintStyles(fill, stroke, style) { b, s ->
        drawArc(b, v[3] - 90f, v[4], s is Fill, topLeft, Size(2 * r, 2 * r), alpha = alpha, style = s)
    }
}

internal fun DrawScope.styledPath(
    path: Path,
    filled: Boolean,
    fill: Brush?,
    stroke: Brush?,
    style: Stroke?,
    alpha: Float,
) = paintStyles(if (filled) fill else null, stroke, style) { b, s ->
    drawPath(path, b, alpha = alpha, style = s)
}
