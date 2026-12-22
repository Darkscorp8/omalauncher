package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LookPresetsTest {
    private val soft = "name = \"soft\"\ndescription = \"rounder\"\n[panels]\ncorners = 12\n"

    private fun named(
        name: String,
        text: String,
    ) = LookSource("looks/$name.toml", text)

    private fun resolve(
        choice: String,
        theme: String = "tokyo-night",
        user: Map<String, String> = emptyMap(),
        themed: Map<String, String> = emptyMap(),
    ) = LookPresets.resolve(
        choice,
        theme,
        user = { name -> user[name]?.let { named(name, it) } },
        builtIn = { name -> if (name == "soft") named(name, soft) else if (name == LookPresets.OMARCHY) named(name, "") else null },
        themed = { name -> themed[name]?.let { LookSource("looks/$name/omalauncher-look.toml", it) } },
    )

    @Test fun aNamedLookAppliesItsKeysAndIgnoresNameAndDescription() {
        val look = resolve("soft")
        assertEquals(12.0, look.style[Style.PANELS_CORNERS], 0.0)
        assertEquals(emptyList<String>(), look.problems)
        assertFalse(look.style.has(Style.GAPS_IN))
    }

    @Test fun aLookWithBadKeysReportsEachAndLeavesThemOut() {
        val look = resolve("bad", user = mapOf("bad" to "[panels]\ncorners = 99\nnope = 1\ntheme = \"nord\"\n[ui]\ndensity = \"huge\"\n"))
        assertEquals(4, look.problems.size)
        assertTrue(look.problems.all { it.startsWith("looks/bad.toml:") })
        assertTrue(look.problems.any { it.contains("panels.corners") })
        assertTrue(look.problems.any { it.contains("panels.nope isn't a look key") })
        assertTrue(look.problems.any { it.contains("theme isn't a look key") })
        assertTrue(look.problems.any { it.contains("ui.density") })
        assertFalse(look.style.has(Style.PANELS_CORNERS))
        assertFalse(look.style.has(Style.UI_DENSITY))
    }

    @Test fun aMissingLookFallsBackToTheBuiltInWithAProblem() {
        val look = resolve("nowhere")
        assertEquals(1, look.problems.size)
        assertTrue(look.problems.single().startsWith("looks"))
        assertTrue(look.problems.single().contains("nowhere"))
        assertEquals(Style(), look.style)
    }

    @Test fun aNameThatIsNotAFileNameIsRefused() {
        val look = resolve("../secret")
        assertEquals(1, look.problems.size)
        assertTrue(look.problems.single().startsWith("looks"))
        assertEquals(Style(), look.style)
    }

    @Test fun aUsersLookOverridesTheBuiltInOfTheSameName() {
        val look = resolve("soft", user = mapOf("soft" to "[panels]\ncorners = 4\n"))
        assertEquals(4.0, look.style[Style.PANELS_CORNERS], 0.0)
    }

    @Test fun theThemeChoiceTakesTheThemesLook() {
        val look = resolve(LookPresets.THEME, theme = "nord", themed = mapOf("nord" to "[panels]\ncorners = 8\n"))
        assertEquals(8.0, look.style[Style.PANELS_CORNERS], 0.0)
        assertEquals(emptyList<String>(), look.problems)
    }

    @Test fun theThemeChoiceWithoutAThemeLookIsTheBuiltIn() {
        val look = resolve(LookPresets.THEME, theme = "nord")
        assertEquals(Style(), look.style)
        assertEquals(emptyList<String>(), look.problems)
    }

    @Test fun aNamedLookIgnoresTheThemesLook() {
        val look = resolve("soft", theme = "nord", themed = mapOf("nord" to "[panels]\ncorners = 8\n"))
        assertEquals(12.0, look.style[Style.PANELS_CORNERS], 0.0)
    }

    @Test fun aLookThatDoesNotParseChangesNothing() {
        val look = resolve("broken", user = mapOf("broken" to "[panels\n"))
        assertEquals(1, look.problems.size)
        assertTrue(look.problems.single().startsWith("looks/broken.toml:"))
        assertTrue(look.problems.single().contains("nothing in it was applied"))
        assertEquals(Style(), look.style)
    }

    @Test fun theShippedOmarchyLookSetsNothing() {
        val text = File("src/main/assets/looks/omarchy.toml").readText()
        val problems = ArrayList<String>()
        val style = LookPresets.decode(Toml.parse(text), "looks/omarchy.toml", problems)
        assertEquals(emptyList<String>(), problems)
        assertEquals(Style(), style)
        assertFalse(style.has(Style.PANELS_CORNERS))
    }

    @Test fun theListedLooksAreTheThemesLookThenBuiltInThenUserAndUserWinsByName() {
        val listed =
            LookPresets.listed(
                user = listOf("mine" to "[panels]\ncorners = 4\n", "soft" to "name = \"my soft\"\n"),
                builtIn = listOf("omarchy" to "name = \"omarchy\"\n", "soft" to soft),
                themed = "name = \"nord glass\"\n[panels]\nstyle = \"glass\"\n",
                theme = "nord",
            )
        assertEquals(
            listOf(
                LookPresets.THEME to "nord glass",
                "omarchy" to "omarchy",
                "mine" to "mine",
                "soft" to "my soft",
            ),
            listed.map { it.choice to it.name },
        )
    }

    @Test fun aLookWithoutANameIsShownByItsFileNameAndTheThemeLookByTheTheme() {
        val listed = LookPresets.listed(user = listOf("plain" to "[panels]\ncorners = 4\n"), builtIn = emptyList(), themed = "[panels]\ncorners = 8\n", theme = "nord")
        assertEquals(listOf(LookPresets.THEME to "nord", "plain" to "plain"), listed.map { it.choice to it.name })
    }

    @Test fun aLookThatDoesNotParseIsStillListedByItsFileName() {
        val listed = LookPresets.listed(user = listOf("broken" to "[panels\n"), builtIn = emptyList(), themed = null, theme = "nord")
        assertEquals(listOf("broken" to "broken"), listed.map { it.choice to it.name })
    }

    @Test fun aChoiceThatIsNotListedShowsTheOmarchyLook() {
        val listed = LookPresets.listed(user = emptyList(), builtIn = listOf("omarchy" to "", "soft" to soft), themed = null, theme = "nord")
        assertEquals(LookPresets.OMARCHY, LookPresets.selectedChoice(LookPresets.THEME, listed))
        assertEquals(LookPresets.OMARCHY, LookPresets.selectedChoice("nowhere", listed))
        assertEquals("soft", LookPresets.selectedChoice("soft", listed))
    }

    @Test fun theThemeChoiceShowsAsSelectedOnlyWhenTheThemeCarriesALook() {
        val carried = LookPresets.listed(user = emptyList(), builtIn = emptyList(), themed = "[panels]\ncorners = 8\n", theme = "nord")
        assertEquals(LookPresets.THEME, LookPresets.selectedChoice(LookPresets.THEME, carried))
    }

    @Test fun onlyLookProblemsAreRecognisedForDropping() {
        assertTrue(LookPresets.isProblem("looks: no look named \"x\""))
        assertTrue(LookPresets.isProblem("looks/x.toml: panels.corners takes a number"))
        assertFalse(LookPresets.isProblem("panels.corners takes a number"))
    }

    @Test fun aSavedLookReadsBackWithEveryLookValue() {
        val style =
            Style()
                .with(Style.PANELS_CORNERS, 8.0)
                .with(Style.BUTTONS_STYLE, "tonal")
                .with(Style.ROWS_DIVIDERS, true)
                .with(Style.PANELS_BORDER, "#a1b2c3")
                .with(Style.UI_FONT, "JetBrains Mono")
                .with(Style.CORNER_SCALE, 0.5)
        val text = LookPresets.encode("My look", "made in a test", style)
        val problems = ArrayList<String>()
        val back = LookPresets.decode(Toml.parse(text), "looks/my-look.toml", problems)
        assertEquals(emptyList<String>(), problems)
        for (setting in Style.LOOK) {
            assertTrue(setting.key, back.has(setting))
            assertEquals(setting.key, style[setting], back[setting])
        }
        assertFalse(text.contains("ui.look"))
    }

    @Test fun aTypedNameBecomesAFileNameOrNothing() {
        assertEquals("my-look", LookPresets.fileName("  My look "))
        assertEquals("soft.v2", LookPresets.fileName("Soft.v2"))
        assertEquals("x", LookPresets.fileName("_x"))
        assertNull(LookPresets.fileName("тема"))
        assertNull(LookPresets.fileName("theme"))
        assertNull(LookPresets.fileName("..."))
    }

    @Test fun resetToPresetKeepsTheChosenPreset() {
        val chosen = Style().with(Style.UI_LOOK, "soft").with(Style.PANELS_CORNERS, 8.0).with(Style.TILE_OPACITY, 0.5)
        val reset = chosen.without(Style.LOOK)
        assertEquals("soft", reset[Style.UI_LOOK])
        assertFalse(reset.has(Style.PANELS_CORNERS))
        assertFalse(reset.has(Style.TILE_OPACITY))
    }

    private val builtInDir = File("src/main/assets/looks")

    private fun builtInPresets(): List<Pair<String, String>> = LookPresets.builtInLooks(builtInDir.list().orEmpty().toList()) { File(builtInDir, it).readText() }

    private fun resolveBuiltIn(
        presets: List<Pair<String, String>>,
        choice: String,
    ) = LookPresets.resolve(
        choice,
        "nord",
        user = { null },
        builtIn = { name -> presets.firstOrNull { it.first == name }?.let { named(name, it.second) } },
        themed = { null },
    )

    @Test fun theBuiltInLooksIncludeAllShippedLayouts() {
        assertEquals(listOf("glass", "metro", "minimal", "omarchy", "pixel", "soft"), builtInPresets().map { it.first })
    }

    @Test fun eachPresetHasItsOwnNavigation() {
        val presets = builtInPresets()
        val layouts = presets.associate { (name, _) -> name to UiLook(resolveBuiltIn(presets, name).style).navigation }
        assertEquals(NavigationLayout.Classic, layouts["omarchy"])
        assertEquals(NavigationLayout.Glass, layouts["glass"])
        assertEquals(NavigationLayout.Tiles, layouts["soft"])
        assertEquals(NavigationLayout.Pixel, layouts["pixel"])
        assertEquals(NavigationLayout.List, layouts["minimal"])
        assertEquals(NavigationLayout.Metro, layouts["metro"])
        val changed = resolveBuiltIn(presets, "soft").style.with(Style.UI_LAYOUT, "list")
        assertEquals(NavigationLayout.List, UiLook(changed).navigation)
        assertEquals(GroupStyle.Cards, UiLook(changed).groupStyle)
    }

    @Test fun everyBuiltInPresetDecodesCleanAndSetsOnlyLookKeys() {
        val presets = builtInPresets()
        for ((choice, text) in presets) {
            val resolved = resolveBuiltIn(presets, choice)
            assertEquals("$choice: problems", emptyList<String>(), resolved.problems)
            val table = Toml.parse(text)
            val notLookKeys = table.keys.filter { it != "name" && it != "description" && Style.LOOK.none { setting -> setting.key == it } }
            assertEquals("$choice sets keys that aren't look keys", emptyList<String>(), notLookKeys)
            assertFalse("$choice has no name", (table["name"] as? String).isNullOrBlank())
            assertFalse("$choice has no description", (table["description"] as? String).isNullOrBlank())
            if (choice != LookPresets.OMARCHY) assertNotEquals("$choice sets nothing", Style(), resolved.style)
        }
    }

    @Test fun omarchyIsTheOnlyBuiltInPresetThatSetsNothing() {
        val presets = builtInPresets()
        val empty = presets.filter { resolveBuiltIn(presets, it.first).style == Style() }.map { it.first }
        assertEquals(listOf(LookPresets.OMARCHY), empty)
    }

    @Test fun thePixelLookDrawsPixelIconsAndTheGlassLookGlassPanels() {
        val presets = builtInPresets()
        assertEquals("pixel", resolveBuiltIn(presets, "pixel").style[Style.ICON_STYLE])
        assertEquals("glass", resolveBuiltIn(presets, "glass").style[Style.PANELS_STYLE])
        assertEquals("filled", resolveBuiltIn(presets, "soft").style[Style.PANELS_STYLE])
    }

    @Test fun everyBuiltInPresetIsListedAndSelectable() {
        val presets = builtInPresets()
        val listed = LookPresets.listed(user = emptyList(), builtIn = presets, themed = null, theme = "nord")
        assertEquals(presets.map { it.first }, listed.map { it.choice })
        presets.forEach { (name, _) -> assertEquals(name, LookPresets.selectedChoice(name, listed)) }
    }

    @Test fun everyLookFileIsCheckedNotOnlyThePickedOne() {
        val problems = LookPresets.check(listOf("good" to "name = \"Good\"\n", "typo" to "[panels]\ncornrs = 4\n", "My Look" to "name = \"x\"\n", "broken" to "panels = \n"))
        assertEquals(3, problems.size)
        assertTrue(problems.all(LookPresets::isProblem))
        assertTrue(problems[0].startsWith("looks/typo.toml: panels.cornrs"))
        assertTrue(problems[1].startsWith("looks/My Look.toml"))
        assertTrue(problems[2].startsWith("looks/broken.toml"))
    }
}
