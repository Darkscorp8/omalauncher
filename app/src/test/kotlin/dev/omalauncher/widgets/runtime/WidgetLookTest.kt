package dev.omalauncher.widgets.runtime

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.UiLook
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetLookTest {
    @Test
    fun theDefaultLookReadsAsTodaysLook() {
        val look = UiLook(Style())
        assertEquals(Str("bracket"), lookValue("buttonStyle", look))
        assertEquals(Str("outline"), lookValue("chipStyle", look))
        assertEquals(Str("segments"), lookValue("switchStyle", look))
        assertEquals(Str("none"), lookValue("groupStyle", look))
        assertEquals(Str("outline"), lookValue("panelStyle", look))
        assertEquals(Str("normal"), lookValue("density", look))
        assertEquals(Str("same"), lookValue("uiFont", look))
        assertEquals(Num(1.0), lookValue("textScale", look))
        assertEquals(Num(0.0), lookValue("controlCorners", look))
    }

    @Test
    fun theValuesFollowTheSettingsOfTheLook() {
        val look =
            UiLook(
                Style()
                    .with(Style.BUTTONS_STYLE, "filled")
                    .with(Style.CHIPS_STYLE, "tonal")
                    .with(Style.SWITCHES_STYLE, "track")
                    .with(Style.GROUPS_STYLE, "outlined")
                    .with(Style.PANELS_STYLE, "glass")
                    .with(Style.UI_DENSITY, "roomy")
                    .with(Style.UI_FONT, "Inter")
                    .with(Style.UI_TEXT_SCALE, 1.3)
                    .with(Style.CORNER_SCALE, 1.0)
                    .with(Style.CONTROLS_CORNERS, 20.0),
            )
        assertEquals(Str("filled"), lookValue("buttonStyle", look))
        assertEquals(Str("tonal"), lookValue("chipStyle", look))
        assertEquals(Str("track"), lookValue("switchStyle", look))
        assertEquals(Str("outlined"), lookValue("groupStyle", look))
        assertEquals(Str("glass"), lookValue("panelStyle", look))
        assertEquals(Str("roomy"), lookValue("density", look))
        assertEquals(Str("Inter"), lookValue("uiFont", look))
        assertEquals(1.3, (lookValue("textScale", look) as Num).v, 1e-6)
    }

    @Test
    fun uiFontNamesAnAndroidFamilyAsItIs() {
        val look = UiLook(Style().with(Style.UI_FONT, "sans-serif"))
        assertEquals(Str("sans-serif"), lookValue("uiFont", look))
    }

    @Test
    fun controlCornersIsTheDpTheKitDrawsWithCornersApplied() {
        val look = UiLook(Style().with(Style.CONTROLS_CORNERS, 20.0).with(Style.CORNER_SCALE, 0.5))
        assertEquals(Num(10.0), lookValue("controlCorners", look))
    }

    @Test
    fun aNameThatIsNotALookValueHasNone() {
        assertNull(lookValue("tileOpacity", UiLook(Style())))
    }

    @Test
    fun theDocExampleForTheLookCompilesAtMix3() {
        val docs = File("src/main/assets/widgets/docs/nodes.md").readText()
        val start = docs.indexOf("widget {\n  meta { mix: 3 }")
        assertTrue("nodes.md has no mix 3 example", start >= 0)
        val example = docs.substring(start, docs.indexOf("\n```", start))
        val program = Compiler.compile(example)
        assertEquals(3, program.mix)
    }
}
