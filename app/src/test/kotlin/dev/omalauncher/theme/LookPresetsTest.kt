package dev.omalauncher.theme

import org.junit.Assert.assertEquals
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

    @Test fun onlyLookProblemsAreRecognisedForDropping() {
        assertTrue(LookPresets.isProblem("looks: no look named \"x\""))
        assertTrue(LookPresets.isProblem("looks/x.toml: panels.corners takes a number"))
        assertFalse(LookPresets.isProblem("panels.corners takes a number"))
    }
}
