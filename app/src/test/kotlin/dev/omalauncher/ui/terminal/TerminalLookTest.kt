package dev.omalauncher.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalLookTest {
    private val theme = mapOf("background" to "#102030", "foreground" to "#abcdef")

    @Test fun anOpaqueTerminalKeepsTheThemesBackground() {
        val colors = TerminalColors.from(theme)
        assertEquals(0xff102030.toInt(), colors.background)
        assertEquals(0xff102030.toInt(), TerminalColors.from(theme, 1f).background)
    }

    @Test fun opacityLowersOnlyTheBackgroundsAlpha() {
        val colors = TerminalColors.from(theme, 0.5f)
        assertEquals(128, colors.background ushr 24)
        assertEquals(0x102030, colors.background and 0xffffff)
        assertEquals(0xffabcdef.toInt(), colors.foreground)
        assertEquals(0xff102030.toInt(), colors.cursorText)
    }

    @Test fun opacityOutsideZeroToOneIsClamped() {
        assertEquals(0, TerminalColors.from(theme, -1f).background ushr 24)
        assertEquals(255, TerminalColors.from(theme, 3f).background ushr 24)
    }
}
