package dev.omalauncher.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ThemeContrastTest {
    private class Check(
        val label: String,
        val text: (ThemePalette) -> Color,
        val fill: (ThemePalette) -> Color,
        val excluded: String? = null,
    )

    private val checks =
        listOf(
            Check("foreground on background", { it.foreground }, { it.background }),
            Check("foreground on surface", { it.foreground }, { it.surface }),
            Check("foreground on surface2", { it.foreground }, { it.surface2 }),
            Check(
                "accent on outline chip tint",
                { it.accent },
                { lerp(it.background, it.accent, 0.15f) },
                excluded = "selected chips draw accent text on a tint of it, as the store and sort chips do today; several bundled themes fall below 4.5:1, so the owner decides, as for accent on background",
            ),
            Check(
                "accent on tonal chip tint",
                { it.accent },
                { lerp(it.background, it.accent, 0.18f) },
                excluded = "selected tonal chips draw accent text on a tint of it; several bundled themes fall below 4.5:1, so the owner decides, as for accent on background",
            ),
            Check("onAccent on accent", { it.onAccent }, { it.accent }),
            Check("onFill(red) on red (danger)", { it.onFill(it.red) }, { it.red }),
            Check(
                "red on background (danger text)",
                { it.red },
                { it.background },
                excluded = "red is the theme's own color, drawn as the text of danger actions (outline buttons, the sheet's danger row); flexoki-light, lumon, rose-pine, miasma, kanagawa, nord and solitude fall below 4.5:1, so the owner decides, as for accent on background",
            ),
            Check(
                "red on surface (danger text)",
                { it.red },
                { it.surface },
                excluded = "red is the theme's own color, drawn as the text of danger actions on a filled panel; flexoki-light, gruvbox, lumon, everforest, catppuccin-latte, rose-pine, miasma, kanagawa, matte-black, nord and solitude fall below 4.5:1, so the owner decides, as for accent on background",
            ),
            Check("onFill(warning) on warning", { it.onFill(it.warning) }, { it.warning }),
            Check("onFill(success) on success", { it.onFill(it.success) }, { it.success }),
            Check(
                "muted on background",
                { it.muted },
                { it.background },
                excluded = "muted is the theme's dark_foreground, below 4.5:1 on the background in many bundled themes; changing it restyles every screen, so the owner decides",
            ),
            Check(
                "muted on surface",
                { it.muted },
                { it.surface },
                excluded = "muted is the theme's dark_foreground, below 4.5:1 on the surface in many bundled themes; changing it restyles every screen, so the owner decides",
            ),
            Check(
                "accent on background",
                { it.accent },
                { it.background },
                excluded = "accent is the theme's own color, used as text by outline buttons; catppuccin-latte, miasma and rose-pine draw it below 4.5:1 on the background, so the owner decides",
            ),
        )

    private val themes: Map<String, ThemePalette> by lazy {
        File("src/main/assets/themes")
            .listFiles { file -> file.extension == "toml" }
            .orEmpty()
            .associate { file -> file.nameWithoutExtension to ThemePalette(ThemeColors.resolve(ThemeColors.parse(file.readText()))) }
    }

    private fun ratio(
        a: Color,
        b: Color,
    ): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun everyBundledThemeIsFound() {
        assertTrue("no bundled themes found", themes.size >= 20)
    }

    @Test fun textReadsOnItsFillOnEveryBundledTheme() {
        val failures =
            themes.flatMap { (name, palette) ->
                checks.filter { it.excluded == null }.mapNotNull { check ->
                    val r = ratio(check.text(palette), check.fill(palette))
                    if (r >= MIN_TEXT_CONTRAST) null else "$name: ${check.label} is ${"%.2f".format(r)}:1"
                }
            }
        assertTrue("below $MIN_TEXT_CONTRAST:1\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    private val presets: List<Pair<String, String>> by lazy {
        val dir = File("src/main/assets/looks")
        LookPresets.builtInLooks(dir.list().orEmpty().toList()) { File(dir, it).readText() }
    }

    private fun presetPairs(look: UiLook): List<Pair<String, Pair<Color, Color>>> {
        val foreground = Palette.foreground
        return buildList {
            add("foreground on panel" to (foreground to if (look.panelStyle == PanelStyle.Filled) Palette.surface else look.panelBackground))
            add("foreground on dialog" to (foreground to look.dialogBackground))
            if (look.groupStyle == GroupStyle.Cards) add("foreground on card" to (foreground to look.groupBackground))
            if (look.buttonStyle == ButtonStyle.Filled) add("onAccent on accent" to (Palette.onAccent to Palette.accent))
            if (look.chipStyle == ChipStyle.Filled) add("onAccent on accent" to (Palette.onAccent to Palette.accent))
        }
    }

    @Test fun everyBuiltInPresetKeepsItsTextReadableOnItsFillsOnEveryBundledTheme() {
        val saved = Palette.current
        val failures = ArrayList<String>()
        try {
            for ((theme, palette) in themes) {
                Palette.restore(palette)
                for ((preset, _) in presets) {
                    val style =
                        LookPresets.resolve(
                            preset,
                            theme,
                            user = { null },
                            builtIn = { name -> presets.firstOrNull { it.first == name }?.let { LookSource("looks/$name.toml", it.second) } },
                            themed = { null },
                        ).style
                    for ((label, pair) in presetPairs(UiLook(style))) {
                        val r = ratio(pair.first, pair.second)
                        if (r < MIN_TEXT_CONTRAST) failures += "$preset on $theme: $label is ${"%.2f".format(r)}:1"
                    }
                }
            }
        } finally {
            Palette.restore(saved)
        }
        assertTrue("below $MIN_TEXT_CONTRAST:1\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun thePresetPairsAreTheFilledOnesOnly() {
        val saved = Palette.current
        try {
            Palette.restore(themes.getValue("tokyo-night"))
            val soft = UiLook(LookPresets.resolve("soft", "nord", user = { null }, builtIn = { presets.firstOrNull { p -> p.first == it }?.let { p -> LookSource("looks/$it.toml", p.second) } }, themed = { null }).style)
            assertEquals(listOf("foreground on panel", "foreground on dialog", "foreground on card", "onAccent on accent"), presetPairs(soft).map { it.first })
        } finally {
            Palette.restore(saved)
        }
    }

    @Test fun readableOnPicksTheThemeTextThatContrastsMore() {
        val palette = ThemePalette(mapOf("background" to "#000000", "foreground" to "#ffffff"))
        assertEquals(Color.White, palette.onFill(Color.Black))
        assertEquals(Color.Black, palette.onFill(Color.White))
    }

    @Test fun readableOnFallsBackToBlackOrWhiteWhenTheThemeTextCannotRead() {
        val palette = ThemePalette(mapOf("background" to "#777777", "foreground" to "#787878"))
        assertEquals(Color.Black, palette.onFill(Color(0xFF777777)))
    }
}
