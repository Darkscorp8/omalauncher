package dev.omalauncher.widgets.render

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

internal class TextLayouts<L : Any>(
    private val max: Int,
    maxStyles: Int = 64,
) {
    private data class StyleKey(
        val family: FontFamily,
        val size: Double,
        val weight: FontWeight?,
        val italic: Boolean,
        val spacing: TextUnit,
    )

    private class Owner(val value: Any) {
        override fun equals(other: Any?) = other is Owner && value === other.value
        override fun hashCode() = System.identityHashCode(value)
    }

    private data class LayoutKey(
        val owner: Owner,
        val text: CharSequence,
        val style: TextStyle,
        val density: Float,
        val fontScale: Float,
        val direction: LayoutDirection,
    )

    private val styles = object : LinkedHashMap<StyleKey, TextStyle>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<StyleKey, TextStyle>) = size > maxStyles
    }

    private val layouts = object : LinkedHashMap<LayoutKey, L>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LayoutKey, L>) = size > max
    }

    init {
        require(max >= 0 && maxStyles >= 0)
    }

    val count get() = layouts.size
    val styleCount get() = styles.size

    fun style(
        family: FontFamily,
        size: Double,
        weight: FontWeight?,
        italic: Boolean,
        spacing: TextUnit,
    ): TextStyle = styles.getOrPut(StyleKey(family, size, weight, italic, spacing)) {
        TextStyle(
            fontFamily = family,
            fontSize = size.sp,
            fontWeight = weight,
            fontStyle = if (italic) FontStyle.Italic else null,
            letterSpacing = spacing,
        )
    }

    fun measure(
        owner: Any,
        text: CharSequence,
        style: TextStyle,
        density: Float,
        fontScale: Float,
        direction: LayoutDirection,
        stale: (L) -> Boolean,
        make: () -> L,
    ): L {
        val key = LayoutKey(Owner(owner), text, style, density, fontScale, direction)
        val old = layouts[key]
        if (old != null && !stale(old)) return old
        layouts.remove(key)
        return make().also { layouts[key] = it }
    }

    fun forget(owner: Any) {
        layouts.keys.removeAll { it.owner.value === owner }
        if (layouts.isEmpty()) styles.clear()
    }
}
