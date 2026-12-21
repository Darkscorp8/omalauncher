package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StyleTest {
    @Test fun parsesSectionsAndValues() {
        val t =
            Toml.parse(
                """
                # a comment
                version = 1
                theme = "nord" # trailing
                [home]
                gaps-in = 4.5
                tile-borders = false
                literal = 'literal \n'
                [status-bar]
                background = "#1a1b26"
                navigation-bar.opacity = 1
                """.trimIndent(),
            )
        assertEquals(1.0, t["version"])
        assertEquals("nord", t["theme"])
        assertEquals(4.5, t["home.gaps-in"])
        assertEquals(false, t["home.tile-borders"])
        assertEquals("literal \\n", t["home.literal"])
        assertEquals("#1a1b26", t["status-bar.background"])
        assertEquals(1.0, t["status-bar.navigation-bar.opacity"])
    }

    @Test fun reportsTheLineItCantRead() {
        for ((text, line) in listOf("a = 1\nb = nord" to 2, "[home\n" to 1, "a = [1, 2" to 1, "a = { b = 1" to 1, "a = 1\na = 2" to 2, "a = \"open" to 1, "\"my key\" = 1" to 1, "[\"a.b\"]" to 1)) {
            try {
                Toml.parse(text)
                fail("parsed: $text")
            } catch (e: Toml.Error) {
                assertEquals(text, line, e.line)
            }
        }
    }

    @Test fun writesWhatItReads() {
        val t = linkedMapOf<String, Any>("version" to 1.0, "theme" to "a \"b\"", "widgets.gaps-in" to 6.0, "corners.scale" to 0.5, "home.recent-apps" to false)
        val text = Toml.write(t)
        assertEquals(t, Toml.parse(text))
        assertTrue(text, "gaps-in = 6\n" in text)
        assertEquals(1, Regex("\\[home]").findAll(text).count())
    }

    @Test fun writesControlCharactersReadably() {
        val t = linkedMapOf<String, Any>("terminal.font" to "a\rb\u0001c\td\ne\\f\u007f")
        assertEquals(t, Toml.parse(Toml.write(t)))
        assertEquals("\u00e9", Toml.parse("a = \"\\u00e9\"")["a"])
    }

    @Test fun keepsUnknownKeysReadably() {
        val table = Toml.parse("version = 1\nfuture-thing = 1\n[future]\nnested.key = \"x\"\n")
        val text = Toml.write(StyleFile.encode(table, Style()))
        assertEquals(table, Toml.parse(text))
    }

    @Test fun defaultsFileReadsAsTheDefaults() {
        val decoded = StyleFile.decode(Toml.parse(StyleFile.defaultsText()))
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(Style(), decoded.style)
    }

    @Test fun defaultsFileWritesEachTableHeaderOnce() {
        val headers = Regex("(?m)^\\[(.+)]$").findAll(StyleFile.defaultsText()).map { it.groupValues[1] }.toList()
        assertTrue(headers.size > 1)
        assertEquals(headers.distinct(), headers)
    }

    @Test fun badValuesKeepThePreviousOne() {
        val previous = Style().with(Style.GAPS_IN, 10.0)
        val t = linkedMapOf<String, Any>("widgets.gaps-in" to 99.0, "corners.scale" to "round", "status-bar.background" to "acent", "home.tiles" to true)
        val decoded = StyleFile.decode(t, previous)
        assertEquals(10.0, decoded.style[Style.GAPS_IN], 0.0)
        assertEquals(0.0, decoded.style[Style.CORNER_SCALE], 0.0)
        assertEquals(ColorSpec.THEME, decoded.style[Style.STATUS_BAR.background])
        assertEquals(4, decoded.problems.size)
        assertTrue(decoded.problems[0], decoded.problems[0].startsWith("widgets.gaps-in: takes a number from 0 to 24; keeping 10"))
        assertTrue(decoded.problems.last().startsWith("home.tiles: not a setting"))
    }

    @Test fun outOfPresetValuesAreFine() {
        val t = linkedMapOf<String, Any>("corners.scale" to 0.75, "terminal.text" to 13.0, "navigation-bar.border" to "none", "status-bar.background" to "Accent")
        val decoded = StyleFile.decode(t)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(0.75, decoded.style[Style.CORNER_SCALE], 0.0)
        assertEquals("accent", decoded.style[Style.STATUS_BAR.background])
        assertEquals(ColorSpec.NONE, decoded.style[Style.NAVIGATION_BAR.border])
    }

    @Test fun appsOpenWithoutAnimationUnlessAsked() {
        assertFalse(Style()[Style.APP_ANIMATION])
        val decoded = StyleFile.decode(mapOf("home.app-animation" to true))
        assertEquals(emptyList<String>(), decoded.problems)
        assertTrue(decoded.style[Style.APP_ANIMATION])
        val kept = StyleFile.decode(mapOf("home.app-animation" to "yes"), decoded.style)
        assertEquals(1, kept.problems.size)
        assertTrue(kept.style[Style.APP_ANIMATION])
    }

    @Test fun animationPresetAndParametersRoundTrip() {
        val decoded =
            StyleFile.decode(
                mapOf(
                    "animation.preset" to "scale",
                    "animation.speed" to 1.5,
                    "animation.blur" to 16.0,
                    "animation.radius" to 28.0,
                    "animation.dim" to 0.45,
                ),
            )
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals("scale", decoded.style[Style.ANIMATION_PRESET])
        assertEquals(1.5, decoded.style[Style.ANIMATION_SPEED], 0.0)
        assertEquals(16.0, decoded.style[Style.ANIMATION_BLUR], 0.0)
        assertEquals(28.0, decoded.style[Style.ANIMATION_RADIUS], 0.0)
        assertEquals(0.45, decoded.style[Style.ANIMATION_DIM], 0.0)
    }

    @Test fun terminalIsBuiltInUnlessFootPicked() {
        assertTrue(Style()[Style.TERMINAL_BUILT_IN])
        val decoded = StyleFile.decode(mapOf("terminal.built-in" to false))
        assertEquals(emptyList<String>(), decoded.problems)
        assertFalse(decoded.style[Style.TERMINAL_BUILT_IN])
        assertEquals(mapOf("terminal.built-in" to false), StyleFile.encode(emptyMap(), decoded.style).filterKeys { it != "version" })
        assertEquals(1, StyleFile.decode(mapOf("terminal.built-in" to "yes")).problems.size)
    }

    @Test fun splashPlaysEveryAnimationUntilSomeArePicked() {
        assertEquals(Style.TERMINAL_SPLASH.options, Style()[Style.TERMINAL_SPLASH])
        val picked = StyleFile.decode(mapOf("terminal.splash" to listOf("ripples")))
        assertEquals(emptyList<String>(), picked.problems)
        assertEquals(listOf("ripples"), picked.style[Style.TERMINAL_SPLASH])
        assertEquals(mapOf("terminal.splash" to listOf("ripples")), StyleFile.encode(emptyMap(), picked.style).filterKeys { it != "version" })
        val none = StyleFile.decode(mapOf("terminal.splash" to emptyList<Any>()))
        assertEquals(emptyList<String>(), none.problems)
        assertEquals(emptyList<String>(), none.style[Style.TERMINAL_SPLASH])
        val ordered = StyleFile.decode(mapOf("terminal.splash" to listOf("Ripples", "torus")))
        assertEquals(listOf("torus", "ripples"), ordered.style[Style.TERMINAL_SPLASH])
        val unknown = StyleFile.decode(mapOf("terminal.splash" to listOf("torus", "fireworks")), picked.style)
        assertEquals(1, unknown.problems.size)
        assertEquals(listOf("ripples"), unknown.style[Style.TERMINAL_SPLASH])
        assertEquals(1, StyleFile.decode(mapOf("terminal.splash" to "torus")).problems.size)
    }

    @Test fun doubleTapDoesNothingUntilPicked() {
        assertEquals("none", Style()[Style.DOUBLE_TAP])
        for (choice in listOf("lock", "voice.owl")) {
            val decoded = StyleFile.decode(mapOf("gestures.double-tap" to choice))
            assertEquals(emptyList<String>(), decoded.problems)
            assertEquals(choice, decoded.style[Style.DOUBLE_TAP])
        }
    }

    @Test fun keyboardButtonShowsUnlessHidden() {
        assertTrue(Style()[Style.KEYBOARD_BUTTON])
        val decoded = StyleFile.decode(mapOf("window.keyboard-button" to false))
        assertEquals(emptyList<String>(), decoded.problems)
        assertFalse(decoded.style[Style.KEYBOARD_BUTTON])
    }

    @Test fun iconsStaySmoothUntilPixelIsPicked() {
        assertEquals("smooth", Style()[Style.ICON_STYLE])
        assertEquals("pixel", StyleFile.decode(mapOf("icons.style" to "pixel")).style[Style.ICON_STYLE])
        val unknown = StyleFile.decode(mapOf("icons.style" to "round"))
        assertEquals("smooth", unknown.style[Style.ICON_STYLE])
        assertEquals(1, unknown.problems.size)
    }

    @Test fun eachBarHasItsOwnBorderWidth() {
        val decoded = StyleFile.decode(mapOf("status-bar.border-width" to 0.0, "navigation-bar.border-width" to 9.0))
        assertEquals(0.0, decoded.style[Style.STATUS_BAR.borderWidth], 0.0)
        assertEquals(2.0, decoded.style[Style.NAVIGATION_BAR.borderWidth], 0.0)
        assertEquals(listOf("navigation-bar.border-width"), decoded.problems.map { it.substringBefore(':') })
    }

    @Test fun gapsAndBordersReadApart() {
        val t = linkedMapOf<String, Any>("widgets.gaps-in" to 3.0, "widgets.gaps-out" to 20.0, "widgets.border-focused" to "#ff0000", "widgets.border-width" to 0.0)
        val decoded = StyleFile.decode(t)
        assertEquals(3.0, decoded.style[Style.GAPS_IN], 0.0)
        assertEquals(20.0, decoded.style[Style.GAPS_OUT], 0.0)
        assertEquals("#ff0000", decoded.style[Style.TILE_BORDER_FOCUSED])
        assertEquals(0.0, decoded.style[Style.TILE_BORDER_WIDTH], 0.0)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(2, StyleFile.decode(mapOf("widgets.border" to "none", "widgets.border-focused" to "none")).problems.size)
    }

    @Test fun columnsAreAWholeNumberFromFourToNine() {
        assertEquals(6, Style()[Style.COLUMNS])
        val five = Toml.parse("[home]\ncolumns = 5\n")
        assertEquals(5, StyleFile.decode(five).style[Style.COLUMNS])
        assertEquals("version = 1\n\n[home]\ncolumns = 5\n", Toml.write(StyleFile.encode(five, Style().with(Style.COLUMNS, 5)), ""))
        for (bad in listOf(5.5, 3.0, 10.0)) {
            val decoded = StyleFile.decode(mapOf("home.columns" to bad), Style().with(Style.COLUMNS, 5))
            assertEquals(5, decoded.style[Style.COLUMNS])
            assertEquals(listOf("home.columns: takes a whole number from 4 to 9; keeping 5"), decoded.problems)
        }
    }

    @Test fun landscapeKeepsTheOneHomeUntilItIsAskedForAndTakesFourToTwelveColumns() {
        assertEquals(false, Style()[Style.LANDSCAPE_LAYOUT])
        assertEquals(9, Style()[Style.LANDSCAPE_COLUMNS])
        val on = StyleFile.decode(Toml.parse("[home]\nlandscape-layout = true\nlandscape-columns = 7\n"))
        assertEquals(true, on.style[Style.LANDSCAPE_LAYOUT])
        assertEquals(7, on.style[Style.LANDSCAPE_COLUMNS])
        assertEquals(emptyList<String>(), on.problems)
        val bad = StyleFile.decode(mapOf("home.landscape-columns" to 13.0))
        assertEquals(9, bad.style[Style.LANDSCAPE_COLUMNS])
        assertEquals(listOf("home.landscape-columns: takes a whole number from 4 to 12; keeping 9"), bad.problems)
    }

    @Test fun gamepadKeysAreOffUnlessAskedFor() {
        assertEquals("off", Style()[Style.GAMEPAD])
        val old = Toml.parse("version = 1\n\n[home]\ncolumns = 5\n")
        assertEquals(Style().with(Style.COLUMNS, 5), StyleFile.decode(old).style)
        assertEquals("version = 1\n\n[home]\ncolumns = 5\n", Toml.write(StyleFile.encode(old, Style().with(Style.COLUMNS, 5)), ""))
    }

    @Test fun gamepadKeysTakeOffOrKeyboard() {
        val keys = StyleFile.decode(Toml.parse("[window]\ngamepad = \"keyboard\"\n"))
        assertEquals("keyboard", keys.style[Style.GAMEPAD])
        assertEquals(emptyList<String>(), keys.problems)
        assertEquals("off", StyleFile.decode(Toml.parse("[window]\ngamepad = \"off\"\n")).style[Style.GAMEPAD])
        assertEquals("keyboard", StyleFile.decode(mapOf("window.gamepad" to " Keyboard ")).style[Style.GAMEPAD])
        assertEquals("version = 1\n\n[window]\ngamepad = \"keyboard\"\n", Toml.write(StyleFile.encode(Toml.parse("version = 1\n"), Style().with(Style.GAMEPAD, Style.GAMEPAD_KEYBOARD)), ""))
    }

    @Test fun aGamepadValueOutsideTheChoicesKeepsThePreviousOne() {
        val decoded = StyleFile.decode(mapOf("window.gamepad" to "on"), Style().with(Style.GAMEPAD, Style.GAMEPAD_KEYBOARD))
        assertEquals(Style.GAMEPAD_KEYBOARD, decoded.style[Style.GAMEPAD])
        assertEquals(listOf("window.gamepad: takes one of \"off\", \"keyboard\"; keeping \"keyboard\""), decoded.problems.filter { it.startsWith("window.gamepad") })
        assertEquals(Style.GAMEPAD_OFF, StyleFile.decode(mapOf("window.gamepad" to 1.0)).style[Style.GAMEPAD])
    }

    @Test fun externalDisplayPlacementDefaultsOffAndRoundTripsAuto() {
        assertEquals(Style.EXTERNAL_DISPLAY_OFF, Style()[Style.EXTERNAL_DISPLAY])
        val decoded = StyleFile.decode(Toml.parse("[window]\nexternal-display = \"auto\"\n"))
        assertEquals(Style.EXTERNAL_DISPLAY_AUTO, decoded.style[Style.EXTERNAL_DISPLAY])
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(
            "version = 1\n\n[window]\nexternal-display = \"auto\"\n",
            Toml.write(StyleFile.encode(Toml.parse("version = 1\n"), Style().with(Style.EXTERNAL_DISPLAY, Style.EXTERNAL_DISPLAY_AUTO)), ""),
        )
        val invalid = StyleFile.decode(mapOf("window.external-display" to "mirror"), decoded.style)
        assertEquals(Style.EXTERNAL_DISPLAY_AUTO, invalid.style[Style.EXTERNAL_DISPLAY])
        assertEquals(1, invalid.problems.size)
    }

    @Test fun widgetsOpacityAndFrost() {
        // A file from before them: the glass as it always was, no frost.
        assertEquals(Style.GLASS, StyleFile.decode(Toml.parse("[widgets]\ngaps-in = 3\n")).style[Style.TILE_OPACITY], 0.0)
        assertEquals(false, Style()[Style.TILE_FROST])
        val t = Toml.parse("[widgets]\nopacity = 0.6\nfrost = true\n")
        val decoded = StyleFile.decode(t)
        assertEquals(0.6, decoded.style[Style.TILE_OPACITY], 0.0)
        assertEquals(true, decoded.style[Style.TILE_FROST])
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(1.0, StyleFile.decode(Toml.parse("[widgets]\nopacity = 1\n")).style[Style.TILE_OPACITY], 0.0)
        assertEquals("version = 1\n\n[widgets]\nopacity = 0.6\nfrost = true\n", Toml.write(StyleFile.encode(t, decoded.style), ""))
        val previous = Style().with(Style.TILE_OPACITY, 0.7)
        val bad = StyleFile.decode(mapOf("widgets.opacity" to 1.5, "widgets.frost" to "yes"), previous)
        assertEquals(0.7, bad.style[Style.TILE_OPACITY], 0.0)
        assertEquals(false, bad.style[Style.TILE_FROST])
        assertEquals(listOf("widgets.opacity", "widgets.frost"), bad.problems.map { it.substringBefore(':') })
        assertEquals(Style.GLASS, decoded.style[Style.STATUS_BAR.opacity], 0.0)
    }

    @Test fun terminalOpacityAndPrimarySelectionReadAndDefaultToTheOldLook() {
        assertEquals(1.0, Style()[Style.TERMINAL_OPACITY], 0.0)
        assertFalse(Style()[Style.CLIPBOARD_PRIMARY])
        val decoded = StyleFile.decode(mapOf("terminal.opacity" to 0.5, "clipboard.primary" to true))
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(0.5, decoded.style[Style.TERMINAL_OPACITY], 0.0)
        assertTrue(decoded.style[Style.CLIPBOARD_PRIMARY])
        val bad = StyleFile.decode(mapOf("terminal.opacity" to 1.5), Style().with(Style.TERMINAL_OPACITY, 0.7))
        assertEquals(0.7, bad.style[Style.TERMINAL_OPACITY], 0.0)
        assertEquals(listOf("terminal.opacity"), bad.problems.map { it.substringBefore(':') })
        assertEquals(
            linkedMapOf<String, Any>("version" to 1.0, "terminal.opacity" to 0.5),
            StyleFile.encode(linkedMapOf<String, Any>("version" to 1.0), Style().with(Style.TERMINAL_OPACITY, 0.5)),
        )
    }

    @Test fun absentKeysAreDefaultsNotThePreviousValues() {
        val previous = Style().with(Style.GAPS_IN, 10.0)
        assertEquals(6.0, StyleFile.decode(emptyMap(), previous).style[Style.GAPS_IN], 0.0)
    }

    @Test fun encodesWhatIsSetEvenAtTheDefaultAndKeepsUnknownKeys() {
        val table = linkedMapOf<String, Any>("version" to 1.0, "future.thing" to "x", "widgets.gaps-in" to 8.0)
        val style = Style().with(Style.GAPS_IN, 6.0).with(Style.TILE_BORDER_WIDTH, 0.0).with(Style.THEME, "nord")
        val out = StyleFile.encode(table, style)
        assertEquals(
            linkedMapOf<String, Any>("version" to 1.0, "future.thing" to "x", "theme" to "nord", "widgets.gaps-in" to 6.0, "widgets.border-width" to 0.0),
            out,
        )
    }

    @Test fun encodesNothingForKeysNeverSet() {
        assertEquals(linkedMapOf<String, Any>("version" to 1.0), StyleFile.encode(emptyMap(), Style()))
    }

    @Test fun aKeySetToItsDefaultIsStillExplicitAfterAReload() {
        val out = StyleFile.encode(emptyMap(), Style().with(Style.PANELS_CORNERS, 20.0))
        val decoded = StyleFile.decode(out as Map<String, Any>)
        assertTrue(decoded.style.has(Style.PANELS_CORNERS))
        assertEquals(emptyList<String>(), decoded.problems)
    }

    @Test fun aPresetSetsLookKeysUnderTheUsersOwn() {
        val preset = Style().with(Style.PANELS_CORNERS, 8.0).with(Style.MENUS_STYLE, "sheet")
        val user = Style().with(Style.PANELS_CORNERS, 20.0)
        val effective = user.over(preset)
        assertEquals(20.0, effective[Style.PANELS_CORNERS], 0.0)
        assertEquals("sheet", effective[Style.MENUS_STYLE])
        assertEquals(8.0, Style().over(preset)[Style.PANELS_CORNERS], 0.0)
        assertEquals("list", Style()[Style.MENUS_STYLE])
    }

    @Test fun editingAndResettingKeepThePresetUnderneath() {
        val preset = Style().with(Style.PANELS_CORNERS, 8.0)
        val edited = Style().over(preset).with(Style.GAPS_IN, 3.0)
        assertEquals(8.0, edited[Style.PANELS_CORNERS], 0.0)
        assertEquals(3.0, edited[Style.GAPS_IN], 0.0)
        val reset = Style().with(Style.PANELS_CORNERS, 20.0).over(preset).without(listOf(Style.PANELS_CORNERS))
        assertEquals(8.0, reset[Style.PANELS_CORNERS], 0.0)
        assertFalse(reset.has(Style.PANELS_CORNERS))
    }

    @Test fun aKeyTakenBackToItsDefaultStillBeatsThePreset() {
        val preset = Style().with(Style.PANELS_CORNERS, 8.0)
        val user = Style().over(preset).with(Style.PANELS_CORNERS, 20.0)
        val reloaded = StyleFile.decode(StyleFile.encode(emptyMap(), user) as Map<String, Any>).style.over(preset)
        assertEquals(20.0, reloaded[Style.PANELS_CORNERS], 0.0)
    }

    @Test fun sameSettingsComparesWhatIsSetNotWhatItReads() {
        assertTrue(Style().sameSettings(Style()))
        assertFalse(Style().sameSettings(Style().with(Style.GAPS_IN, 6.0)))
        assertTrue(Style().with(Style.GAPS_IN, 6.0) == Style())
    }

    @Test fun theLookDefaultsAreTodaysLook() {
        val s = Style()
        assertEquals("theme", s[Style.UI_LOOK])
        assertEquals("normal", s[Style.UI_DENSITY])
        assertEquals("same", s[Style.UI_FONT])
        assertEquals(1.0, s[Style.UI_TEXT_SCALE], 0.0)
        assertEquals("as-written", s[Style.UI_CASE])
        assertEquals("outline", s[Style.PANELS_STYLE])
        assertEquals(20.0, s[Style.PANELS_CORNERS], 0.0)
        assertEquals(ColorSpec.THEME, s[Style.PANELS_BACKGROUND])
        assertEquals("accent", s[Style.PANELS_BORDER])
        assertEquals(0.0, s[Style.PANELS_FROST], 0.0)
        assertEquals(0.9, s[Style.PANELS_DIM], 0.0)
        assertEquals(24.0, s[Style.DIALOGS_CORNERS], 0.0)
        assertEquals(ColorSpec.THEME, s[Style.DIALOGS_BACKGROUND])
        assertEquals(12.0, s[Style.DIALOGS_FIELD_CORNERS], 0.0)
        assertEquals(ColorSpec.THEME, s[Style.DIALOGS_FIELD_BACKGROUND])
        assertEquals("bracket", s[Style.BUTTONS_STYLE])
        assertEquals(0.0, s[Style.BUTTONS_CORNERS], 0.0)
        assertFalse(s[Style.BUTTONS_ICONS])
        assertEquals("outline", s[Style.CHIPS_STYLE])
        assertEquals(14.0, s[Style.CHIPS_CORNERS], 0.0)
        assertEquals(12.0, s[Style.CONTROLS_CORNERS], 0.0)
        assertEquals("segments", s[Style.SWITCHES_STYLE])
        assertEquals("filled", s[Style.FIELDS_STYLE])
        assertEquals(24.0, s[Style.FIELDS_CORNERS], 0.0)
        assertEquals("none", s[Style.GROUPS_STYLE])
        assertEquals(12.0, s[Style.GROUPS_CORNERS], 0.0)
        assertEquals(ColorSpec.THEME, s[Style.GROUPS_BACKGROUND])
        assertFalse(s[Style.ROWS_DIVIDERS])
        assertEquals("list", s[Style.MENUS_STYLE])
        assertEquals(16.0, s[Style.MENUS_CORNERS], 0.0)
        assertEquals("accent", s[Style.MENUS_BORDER])
        assertEquals(0.5, s[Style.MENUS_DIM], 0.0)
        assertEquals("none", s[Style.MOTION_UI])
    }

    @Test fun everyLookKeyIsAStyleSettingWithADoc() {
        assertTrue(Style.LOOK.all { it in StyleFile.ALL })
        assertTrue(Style.LOOK.all { it.doc.isNotBlank() })
        assertTrue(Style.UI_LOOK in StyleFile.ALL)
        assertFalse(Style.UI_LOOK in Style.LOOK)
    }

    @Test fun theLookSectionsAreEachOneTableInDefaults() {
        val look = listOf("ui", "panels", "dialogs", "buttons", "chips", "controls", "switches", "fields", "groups", "rows", "menus", "motion")
        val headers = Regex("^\\[(\\w+)]$", RegexOption.MULTILINE).findAll(StyleFile.defaultsText()).map { it.groupValues[1] }.toList()
        assertEquals(look, headers.filter { it in look })
    }

    @Test fun noChangeNoDifference() {
        val a = Style().with(Style.GAPS_IN, 6.0)
        assertEquals(Style(), a)
        assertEquals(setOf("widgets.gaps-in"), Style().with(Style.GAPS_IN, 7.0).changed(Style()))
        assertFalse(Style().with(Style.THEME, "nord") == Style())
    }

    @Test fun newerFilesAreReadAsTheyAre() {
        val t = linkedMapOf<String, Any>("version" to 9.0)
        StyleFile.migrate(t)
        assertEquals(9.0, t["version"])
        val none = linkedMapOf<String, Any>()
        StyleFile.migrate(none)
        assertEquals(StyleFile.VERSION.toDouble(), none["version"])
    }

    @Test fun versionsBelowOneReadAsTheFirst() {
        for (v in listOf(0.0, -3.0)) {
            val t = linkedMapOf<String, Any>("version" to v)
            StyleFile.migrate(t)
            assertEquals(StyleFile.VERSION.toDouble(), t["version"])
        }
    }

    @Test fun aMigrationPerVersion() {
        assertEquals(StyleFile.VERSION - 1, StyleFile.MIGRATIONS.size)
    }

    @Test fun twoFingerAndPinchGesturesReadTheirWordsAndDefaultToNone() {
        val decoded = StyleFile.decode(Toml.parse("version = 1\n[gestures]\ntwo-finger-up = \"launcher:drawer\"\npinch-out = \"lock\"\n"))
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals("launcher:drawer", decoded.style[Style.TWO_FINGER_UP])
        assertEquals("lock", decoded.style[Style.PINCH_OUT])
        assertEquals("none", decoded.style[Style.PINCH_IN])
        assertEquals("none", decoded.style[Style.TWO_FINGER_TAP])
    }

    @Test fun anOldFileKeepsItsGesturesAndGainsTheNewOnesAtNone() {
        val decoded = StyleFile.decode(Toml.parse("version = 1\n[gestures]\nswipe-up = \"none\"\ndouble-tap = \"lock\"\n"))
        assertEquals("none", decoded.style[Style.SWIPE_UP])
        assertEquals("lock", decoded.style[Style.DOUBLE_TAP])
        assertEquals("none", decoded.style[Style.TWO_FINGER_DOWN])
    }

    @Test fun anOldPreferenceOfNoneKeepsSwipeUpOff() {
        assertEquals("none", StyleStore.importGestures(Style(), "none")[Style.SWIPE_UP])
    }

    @Test fun anOldPreferenceThatIsNotNoneLeavesTheDefault() {
        assertEquals(Style(), StyleStore.importGestures(Style(), "drawer.owl"))
        assertEquals(Style(), StyleStore.importGestures(Style(), null))
    }
    @Test fun iconSettingsDefaultToTheirOldBehaviour() {
        val style = Style()
        assertEquals("same", style[Style.MONOCHROME_DRAWER])
        assertEquals("none", style[Style.ICON_SHAPE])
        assertFalse(style[Style.ICON_BACKPLATE])
        assertEquals("auto", style[Style.HOME_LABELS])
        assertEquals("auto", style[Style.DRAWER_LABELS])
    }

    @Test fun readsIconChoicesAndReportsOthers() {
        val decoded = StyleFile.decode(Toml.parse("icons.shape = \"Circle\"\nhome.labels = \"off\"\nicons.monochrome-drawer = \"maybe\"\nicons.backplate = true"))
        assertEquals("circle", decoded.style[Style.ICON_SHAPE])
        assertEquals("off", decoded.style[Style.HOME_LABELS])
        assertTrue(decoded.style[Style.ICON_BACKPLATE])
        assertEquals("same", decoded.style[Style.MONOCHROME_DRAWER])
        assertEquals(1, decoded.problems.size)
        assertTrue(decoded.problems.single().startsWith("icons.monochrome-drawer:"))
    }

    @Test fun homeBackgroundDefaultsToTheThemeAndReadsAndroid() {
        assertEquals("theme", Style()[Style.HOME_BACKGROUND])
        assertEquals(0.2, Style()[Style.HOME_BACKGROUND_DIM], 0.0)
        assertFalse(StyleFile.encode(emptyMap(), Style()).containsKey("home.background"))
        val decoded = StyleFile.decode(Toml.parse("[home]\nbackground = \"Android\"\nbackground-dim = 0.4\n"))
        assertEquals("android", decoded.style[Style.HOME_BACKGROUND])
        assertEquals(0.4, decoded.style[Style.HOME_BACKGROUND_DIM], 0.0)
        assertEquals(emptyList<String>(), decoded.problems)
    }

    @Test fun homeBackgroundKeepsThePreviousValueForAnyOtherChoiceOrDimOutOfRange() {
        val bad = StyleFile.decode(Toml.parse("[home]\nbackground = \"live\"\nbackground-dim = 0.9\n"))
        assertEquals("theme", bad.style[Style.HOME_BACKGROUND])
        assertEquals(0.2, bad.style[Style.HOME_BACKGROUND_DIM], 0.0)
        assertEquals(listOf("home.background", "home.background-dim"), bad.problems.map { it.substringBefore(':') })
    }
}
