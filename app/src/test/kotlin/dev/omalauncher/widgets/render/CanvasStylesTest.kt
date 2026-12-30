package dev.omalauncher.widgets.render

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CanvasStylesTest {
    private val fill = SolidColor(Color(0xff235678))
    private val stroke = SolidColor(Color(0xffeab123))
    private val path = Proxy.newProxyInstance(Path::class.java.classLoader, arrayOf(Path::class.java)) { _, method, _ ->
        error("unexpected Path call: ${method.name}")
    } as Path

    private class LegacyStyles {
        private val pairs = ArrayList<Pair<Brush, DrawStyle>>(2)
        private var stroke: Stroke? = null

        fun prepare(fill: Brush?, brush: Brush?, width: Float, cap: StrokeCap): List<Pair<Brush, DrawStyle>> {
            pairs.clear()
            fill?.let { pairs += it to Fill }
            if (brush != null) {
                val s = stroke?.takeIf { it.width == width && it.cap == cap } ?: Stroke(width, cap = cap).also { stroke = it }
                pairs += brush to s
            }
            return pairs
        }
    }

    private fun recording(result: MutableList<List<Any?>>) =
        Proxy.newProxyInstance(DrawScope::class.java.classLoader, arrayOf(DrawScope::class.java)) { _, method, args ->
            check(method.name.startsWith("draw")) { "unexpected DrawScope call: ${method.name}" }
            result += listOf(method.name) + args.orEmpty().map { value ->
                when {
                    value === fill -> "fill"
                    value === stroke -> "stroke"
                    value === path -> "path"
                    value is Fill -> "Fill"
                    value is Stroke -> listOf(value.width.toRawBits(), value.miter.toRawBits(), value.cap, value.join, value.pathEffect)
                    value is Float -> value.toRawBits()
                    else -> value
                }
            }
            null
        } as DrawScope

    @Test
    fun preservesActualDrawScopeCommandsAndStyleOrder() {
        val old = LegacyStyles()
        val new = CanvasStyles()
        val oldCommands = ArrayList<List<Any?>>()
        val newCommands = ArrayList<List<Any?>>()
        val a = recording(oldCommands)
        val b = recording(newCommands)
        val v = floatArrayOf(-0f, 3.125f, 11.75f, 120.5f, -83.25f)
        val radius = CornerRadius(5.125f)
        for (width in listOf(0f, -0f, 1.25f, 1.25f, -2f, Float.NaN, Float.POSITIVE_INFINITY)) {
            for (cap in listOf(StrokeCap.Butt, StrokeCap.Round, StrokeCap.Square)) {
                for (fillBrush in listOf(null, fill)) for (strokeBrush in listOf(null, stroke)) {
                    for (alpha in listOf(0f, 0.375f, 1f)) {
                        val pairs = old.prepare(fillBrush, strokeBrush, width, cap)
                        val style = new.stroke(strokeBrush, width, cap)
                        for ((brush, s) in pairs) a.drawRoundRect(brush, Offset(v[0], v[1]), Size(v[2], v[3]), radius, alpha = alpha, style = s)
                        b.styledRect(v, radius, fillBrush, strokeBrush, style, alpha)
                        for ((brush, s) in pairs) a.drawCircle(brush, v[2], Offset(v[0], v[1]), alpha = alpha, style = s)
                        b.styledCircle(v, fillBrush, strokeBrush, style, alpha)
                        val r = v[2]
                        for ((brush, s) in pairs) a.drawArc(brush, v[3] - 90f, v[4], s is Fill, Offset(v[0] - r, v[1] - r), Size(2 * r, 2 * r), alpha = alpha, style = s)
                        b.styledArc(v, fillBrush, strokeBrush, style, alpha)
                        for (filled in listOf(false, true)) {
                            for ((brush, s) in pairs) if (s !is Fill || filled) a.drawPath(path, brush, alpha = alpha, style = s)
                            b.styledPath(path, filled, fillBrush, strokeBrush, style, alpha)
                        }
                        if (strokeBrush != null || fillBrush != null) {
                            a.drawLine(strokeBrush ?: fillBrush!!, Offset(v[0], v[1]), Offset(v[2], v[3]), width, cap, alpha = alpha)
                            b.drawLine(strokeBrush ?: fillBrush!!, Offset(v[0], v[1]), Offset(v[2], v[3]), width, cap, alpha = alpha)
                        }
                        if (fillBrush != null) {
                            a.drawRect(fillBrush, Offset(v[0], v[1]), Size(v[2], v[3]), alpha = alpha)
                            b.drawRect(fillBrush, Offset(v[0], v[1]), Size(v[2], v[3]), alpha = alpha)
                        }
                    }
                }
            }
        }
        assertEquals(oldCommands, newCommands)
        assertEquals(1449, oldCommands.size)
    }

    @Test
    fun cachedStrokeIsEagerAndRetainsLastValueAcrossFillOnlyCommands() {
        val cache = CanvasStyles()
        val first = cache.stroke(stroke, 3f, StrokeCap.Round)!!
        assertNull(cache.stroke(null, -1f, StrokeCap.Square))
        assertSame(first, cache.stroke(stroke, 3f, StrokeCap.Round))
        val second = cache.stroke(stroke, 3f, StrokeCap.Butt)!!
        assertNotSame(first, second)
        assertSame(second, cache.stroke(stroke, 3f, StrokeCap.Butt))
        val zero = cache.stroke(stroke, -0f, StrokeCap.Round)!!
        assertSame(zero, cache.stroke(stroke, 0f, StrokeCap.Round))
        val nan = cache.stroke(stroke, Float.NaN, StrokeCap.Round)!!
        assertNotSame(nan, cache.stroke(stroke, Float.NaN, StrokeCap.Round))
    }
}
