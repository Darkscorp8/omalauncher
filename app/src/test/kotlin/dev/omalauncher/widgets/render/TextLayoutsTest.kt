package dev.omalauncher.widgets.render

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class TextLayoutsTest {
    private class Measured(
        val text: CharSequence,
        val style: TextStyle,
        var stale: Boolean = false,
    )

    private val owner = Any()

    private var measured = 0

    private fun TextLayouts<Measured>.layout(
        text: CharSequence,
        size: Double = 14.0,
        weight: FontWeight? = null,
        source: Any = owner,
        density: Float = 1f,
        scale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ): Measured {
        val style = style(FontFamily.Monospace, size, weight, false, TextUnit.Unspecified)
        return measure(source, text, style, density, scale, direction, Measured::stale) {
            measured++
            Measured(text, style)
        }
    }

    @Test fun aFullCacheLetsGoOfTheTextUnusedLongest() {
        val l = TextLayouts<Measured>(3)
        val original = l.layout("12:00")
        l.layout("label")
        l.layout("12:01")
        l.layout("label")
        l.layout("12:02")
        assertEquals(3, l.count)
        measured = 0
        l.layout("label")
        assertEquals(0, measured)
        assertNotSame(original, l.layout("12:00"))
        assertEquals(1, measured)
    }

    @Test fun theSameTextInTheSameStyleIsMeasuredOnce() {
        val l = TextLayouts<Measured>(8)
        val a = l.layout("ｱ")
        assertSame(a, l.layout("ｱ"))
        assertSame(a, l.layout(StringBuilder("ｱ").toString()))
        assertEquals(1, measured)
    }

    @Test fun anotherTextIsMeasuredAgain() {
        val l = TextLayouts<Measured>(8)
        val a = l.layout("ｱ")
        val b = l.layout("ｲ")
        assertNotSame(a, b)
        assertEquals("ｲ", b.text)
        assertSame(a, l.layout("ｱ"))
        assertEquals(2, measured)
    }

    @Test fun alternatingStylesKeepSeparateLayouts() {
        val l = TextLayouts<Measured>(8)
        val a = l.layout("12:30")
        l.layout("ｱ")
        val bigger = l.layout("12:30", size = 20.0)
        assertNotSame(a, bigger)
        assertEquals(20.sp, bigger.style.fontSize)
        assertEquals(3, l.count)
        assertNotSame(bigger, l.layout("12:30", size = 20.0, weight = FontWeight.Bold))
        assertSame(a, l.layout("12:30"))
        assertSame(bigger, l.layout("12:30", size = 20.0))
        assertEquals(4, measured)
    }

    @Test fun theStyleStaysTheSameObjectWhileItsPartsDo() {
        val l = TextLayouts<Measured>(8)
        val style = l.style(FontFamily.Monospace, 20.0, FontWeight.Bold, true, 1.5.sp)
        assertSame(style, l.style(FontFamily.Monospace, 20.0, FontWeight(700), true, 1.5.sp))
        assertEquals(FontFamily.Monospace, style.fontFamily)
        assertEquals(FontWeight.Bold, style.fontWeight)
        assertEquals(FontStyle.Italic, style.fontStyle)
        assertEquals(1.5.sp, style.letterSpacing)
        assertNotSame(style, l.style(FontFamily.Monospace, 20.0, FontWeight.Bold, true, 2.sp))
    }

    @Test fun theStyleHasNoColorSoTheColorCanChangeWithoutMeasuringAgain() {
        assertEquals(Color.Unspecified, TextLayouts<Measured>(8).style(FontFamily.Monospace, 14.0, null, false, TextUnit.Unspecified).color)
    }

    @Test fun spansAreTheirOwnText() {
        val l = TextLayouts<Measured>(8)
        fun ok(color: Color) = buildAnnotatedString { withStyle(SpanStyle(color = color)) { append("ok") } }
        val plain = l.layout("ok")
        val red = l.layout(ok(Color.Red))
        assertNotSame(plain, red)
        assertNotSame(red, l.layout(ok(Color.Blue)))
        assertSame(red, l.layout(ok(Color.Red)))
        assertEquals(3, measured)
    }
    @Test fun aWholeWidgetHasOneBoundedLayoutBudget() {
        val l = TextLayouts<Measured>(256, 64)
        repeat(64) { frame ->
            repeat(256) { node -> l.layout("node:$node frame:$frame", size = (node + 10).toDouble()) }
        }
        assertEquals(256, l.count)
        assertEquals(64, l.styleCount)
        val newest = l.layout("node:255 frame:63", size = 265.0)
        assertSame(newest, l.layout("node:255 frame:63", size = 265.0))
    }

    @Test fun measurerIdentityDensityScaleAndDirectionAreInTheKey() {
        data class EqualOwner(val id: Int)
        val first = EqualOwner(1)
        val second = EqualOwner(1)
        val l = TextLayouts<Measured>(16)
        val base = l.layout("text", source = first)
        assertNotSame(base, l.layout("text", source = second))
        assertNotSame(base, l.layout("text", source = first, density = 2f))
        assertNotSame(base, l.layout("text", source = first, scale = 2f))
        assertNotSame(base, l.layout("text", source = first, direction = LayoutDirection.Rtl))
        assertSame(base, l.layout("text", source = first))
        assertEquals(5, l.count)
        l.forget(first)
        assertEquals(1, l.count)
        l.forget(second)
        assertEquals(0, l.count)
        assertEquals(0, l.styleCount)
    }

    @Test fun staleResolvedFontIsMeasuredAgain() {
        val l = TextLayouts<Measured>(8)
        val first = l.layout("text")
        first.stale = true
        val replacement = l.layout("text")
        assertNotSame(first, replacement)
        assertSame(replacement, l.layout("text"))
        assertEquals(2, measured)
        assertEquals(1, l.count)
    }

}
