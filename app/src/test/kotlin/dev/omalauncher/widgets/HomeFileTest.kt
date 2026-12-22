package dev.omalauncher.widgets

import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.theme.TileLook
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFileTest {
    private val layout =
        HomeLayout(
            6,
            listOf(
                FacePage("terminal.owl"),
                TilePage(
                    listOf(
                        WidgetTile("50-memory.owl", Cell(0, 0, 3, 4)),
                        AppTile("org.mozilla.firefox", Cell(3, 0, 1, 1)),
                        FolderTile("Work", listOf("com.slack", "linux:foot"), Cell(4, 0, 1, 1)),
                        FolderTile(null, listOf("a", "b"), Cell(5, 0, 1, 1), together = true),
                    ),
                ),
                TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 6, 3)))),
            ),
        )

    @Test fun readsWhatItWrites() {
        val text = Toml.write(HomeFile.encode(emptyMap(), layout), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(layout.copy(pages = layout.pages.map { p -> if (p is TilePage) TilePage(p.tiles.map(::unsized)) else p }), decoded.layout)
    }

    private fun unsized(t: Tile): Tile =
        when (t) {
            is WidgetTile -> t
            is AppTile -> t.copy(cell = t.cell?.copy(w = 0, h = 0))
            is FolderTile -> t.copy(cell = t.cell?.copy(w = 0, h = 0))
            is AndroidWidgetTile -> t
            is StackTile -> t.copy(tiles = t.tiles.map(::unsized))
        }

    @Test fun aFolderSaysWhetherItsTwoAppsOpenTogether() {
        fun decoded(extra: String) = HomeFile.decode(Toml.parse("version = 3\ncolumns = 6\n[[page]]\ntiles = [ { folder = \"pair\", apps = [\"a\", \"b\"]$extra } ]\n"), 6)

        fun together(extra: String) = ((decoded(extra).layout.pages.single() as TilePage).tiles.single() as FolderTile).together
        assertTrue(together(", together = true"))
        assertFalse(together(""))
        assertFalse(together(", together = 1"))
        assertEquals(listOf(true, false), listOf(", together = 1", ", together = true").map { e -> decoded(e).problems.any { "together takes true or false" in it } })
    }

    @Test fun aWidgetLeftOutStaysOnlyInFilesBeforeVersion3() {
        val page = "[[page]]\ntiles = [ { widget = \"a.owl\" } ]\n"
        assertTrue(HomeFile.decode(Toml.parse("version = 2\ncolumns = 6\n$page"), 6).leftOutWidgetsStay)
        assertTrue(HomeFile.decode(Toml.parse("columns = 6\n$page"), 6).leftOutWidgetsStay)
        assertFalse(HomeFile.decode(Toml.parse(Toml.write(HomeFile.encode(emptyMap(), layout), HomeFile.HEADER)), 6).leftOutWidgetsStay)
    }

    @Test fun aTilesLookIsWrittenOnTheTileAndReadBack() {
        val look = TileLook(glass = true, background = "#112233", opacity = 0.4, frost = true, border = "accent", borderWidth = 1.0, shape = "leaf-left", corners = 0.5, padding = 8.0)
        val withLook =
            HomeLayout(
                6,
                listOf(
                    TilePage(
                        listOf(
                            WidgetTile("a.owl", Cell(0, 0, 3, 2), look),
                            AndroidWidgetTile("aw-1", "com.example/.Clock", cell = Cell(3, 0, 2, 2), look = TileLook(glass = true)),
                            StackTile("st-1", listOf(WidgetTile("b.owl")), cell = Cell(0, 2, 4, 2), look = TileLook(opacity = 1.0)),
                            WidgetTile("c.owl", Cell(4, 2, 2, 2)),
                        ),
                    ),
                ),
            )
        val decoded = HomeFile.decode(Toml.parse(Toml.write(HomeFile.encode(emptyMap(), withLook), HomeFile.HEADER)), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(withLook, decoded.layout)
        assertEquals(mapOf("a.owl" to look, androidWidgetKey("aw-1") to TileLook(glass = true), stackKey("st-1") to TileLook(opacity = 1.0)), decoded.looks)
    }

    @Test fun aLookValueItCantReadFollowsTheStyleAndSaysWhy() {
        val text =
            "version = 3\ncolumns = 6\n[[page]]\ntiles = [ { widget = \"a.owl\", look = { opacity = 3, border = \"pink\", glow = true, corners = 1 } }, " +
                "{ stack = \"s\", tiles = [ { widget = \"b.owl\", look = { opacity = 0.5 } } ] } ]\n"
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(mapOf("a.owl" to TileLook(corners = 1.0)), decoded.looks)
        val problems = decoded.problems.joinToString("\n")
        assertTrue(problems, problems.contains("look.opacity takes a number"))
        assertTrue(problems, problems.contains("look.border takes"))
        assertTrue(problems, problems.contains("look.glow isn't a look's"))
        assertTrue(problems, problems.contains("a tile in a stack takes the stack's look"))
    }

    @Test fun keepsKeysItDoesntKnow() {
        val table = Toml.parse("version = 1\nfuture = \"x\"\n[[page]]\nface = \"a.owl\"\n")
        assertEquals("x", HomeFile.encode(table, layout)["future"])
    }

    @Test fun writesAndReadsACoverSection() {
        val cover = HomeLayout(4, listOf(TilePage(listOf(WidgetTile("50-memory.owl", Cell(0, 0, 4, 3)), AppTile("org.mozilla.firefox", Cell(0, 3, 1, 1)))), TilePage(listOf(WidgetTile("60-owl.owl", null)))))
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to cover)), HomeFile.HEADER)
        val mainPages = text.lastIndexOf("[[page]]")
        val section = text.indexOf("[cover]\ncolumns = 4\n")
        assertTrue(text, section > mainPages && text.indexOf("[[cover.page]]", section) > section)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(setOf(Screen.MAIN, Screen.COVER), decoded.screens.keys)
        assertEquals(decoded.layout, decoded.screens[Screen.MAIN])
        assertEquals(cover.copy(pages = cover.pages.map { p -> if (p is TilePage) TilePage(p.tiles.map(::unsized)) else p }), decoded.screens[Screen.COVER])
    }

    @Test fun writesAndReadsAnUnfoldedSectionOnItsOwnGrid() {
        val unfolded = HomeLayout(12, listOf(TilePage(listOf(WidgetTile("50-memory.owl", Cell(0, 0, 6, 4)), WidgetTile("60-owl.owl", Cell(6, 0, 6, 3))))))
        val cover = HomeLayout(6, listOf(TilePage(listOf(WidgetTile("60-owl.owl", Cell(0, 0, 6, 3))))))
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to cover, Screen.UNFOLDED to unfolded)), HomeFile.HEADER)
        assertTrue(text, text.contains("[unfolded]\ncolumns = 12\n") && text.contains("[[unfolded.page]]"))
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(unfolded, decoded.screens[Screen.UNFOLDED])
        assertEquals(cover, decoded.screens[Screen.COVER])
        val bare = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n[[unfolded.page]]\ntiles = [ { widget = \"b.owl\", x = 6, y = 0, w = 6, h = 2 } ]\n"), 6) { if (it == Screen.UNFOLDED) 12 else 6 }
        assertEquals(12, bare.screens.getValue(Screen.UNFOLDED).columns)
        assertEquals(6, bare.layout.columns)
    }

    @Test fun writesAndReadsALandscapeSectionOnItsOwnGrid() {
        val landscape = HomeLayout(9, listOf(TilePage(listOf(WidgetTile("50-memory.owl", Cell(0, 0, 4, 4)), WidgetTile("60-owl.owl", Cell(4, 0, 5, 3))))))
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.LANDSCAPE to landscape)), HomeFile.HEADER)
        assertTrue(text, text.contains("[landscape]\ncolumns = 9\n") && text.contains("[[landscape.page]]"))
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(landscape, decoded.screens[Screen.LANDSCAPE])
        assertEquals(6, decoded.layout.columns)
        assertEquals(null, HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n"), 6).screens[Screen.LANDSCAPE])
    }

    @Test fun aFileWithoutACoverSectionHasNoCoverLayout() {
        val decoded = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n"), 6)
        assertEquals(setOf(Screen.MAIN), decoded.screens.keys)
        val bad = HomeFile.decode(Toml.parse("[[page]]\nface = \"a.owl\"\n[cover]\ncolumns = 0\n[[cover.page]]\nother = 1\n"), 6)
        assertEquals(setOf(Screen.MAIN, Screen.COVER), bad.screens.keys)
        assertEquals(6, bad.screens.getValue(Screen.COVER).columns)
        val problems = bad.problems.joinToString("\n")
        assertTrue(problems, "cover.columns:" in problems && "cover.page 1: other isn't a page's" in problems)
    }

    @Test fun numbersPagesFromTheFirstOfTiles() {
        assertEquals(listOf(-1, 0, 1, 2, 3), HomeFile.numbers(listOf(FacePage("a"), FacePage("b"), TilePage(emptyList()), FacePage("c"), TilePage(emptyList()))))
        assertEquals(listOf(1), HomeFile.numbers(listOf(TilePage(emptyList()))))
        assertEquals(listOf(-1, 0), HomeFile.numbers(listOf(FacePage("a"), FacePage("b"))))
    }

    @Test fun readsAndWritesAndroidWidgetTiles() {
        val withAndroid =
            HomeLayout(
                6,
                listOf(
                    TilePage(
                        listOf(
                            AndroidWidgetTile("aw-1", "com.example/.ClockWidget", profile = 10L, label = "Clock", cell = Cell(0, 0, 3, 2)),
                            AndroidWidgetTile("aw-2", "com.example/.WeatherWidget", cell = null),
                        ),
                    ),
                ),
            )
        val text = Toml.write(HomeFile.encode(emptyMap(), withAndroid), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(withAndroid, decoded.layout)
    }

    @Test fun rejectsAndroidWidgetWithoutProvider() {
        val decoded = HomeFile.decode(Toml.parse("[[page]]\ntiles = [ { androidwidget = \"aw-1\" } ]\n"), 6)
        assertTrue(decoded.problems.joinToString("\n"), decoded.problems.any { "provider" in it })
        assertTrue(decoded.layout.pages.isEmpty())
    }

    @Test fun readsAndWritesHeterogeneousAndOwlOnlyStacks() {
        val stacked =
            HomeLayout(
                6,
                listOf(
                    TilePage(
                        listOf(
                            StackTile(
                                id = "st-owl",
                                tiles = listOf(WidgetTile("10-today.owl"), WidgetTile("20-fetch.owl"), WidgetTile("terminal.owl")),
                                active = 2,
                                cell = Cell(0, 0, 3, 3),
                            ),
                            StackTile(
                                id = "st-mixed",
                                tiles =
                                    listOf(
                                        AndroidWidgetTile("aw-1", "com.example/.ClockWidget", label = "Clock 1"),
                                        AndroidWidgetTile("aw-2", "com.example/.ClockWidget", label = "Clock 2"),
                                        WidgetTile("50-memory.owl"),
                                    ),
                                active = 0,
                                cell = Cell(3, 0, 3, 3),
                            ),
                        ),
                    ),
                ),
            )
        val text = Toml.write(HomeFile.encode(emptyMap(), stacked), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(stacked, decoded.layout)
    }

    @Test fun rejectsNestedStacksAndClampsActiveIndex() {
        val text =
            """
            [[page]]
            tiles = [
              { stack = "st-1", active = 9, tiles = [ { widget = "a.owl" }, { stack = "st-inner", tiles = [ { widget = "b.owl" } ] } ] }
            ]
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertTrue(decoded.problems.joinToString("\n"), decoded.problems.any { "another stack" in it })
        val tile = (decoded.layout.pages.single() as TilePage).tiles.single() as StackTile
        assertEquals(1, tile.tiles.size)
        assertEquals(0, tile.active)
    }

    @Test fun tilesWithoutAPlaceTakeTheFirstFreeSpot() {
        val decoded = HomeFile.decode(Toml.parse("[[page]]\ntiles = [ { widget = \"a.owl\" }, { app = \"b\", x = 2, y = 1 } ]\n"), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(TilePage(listOf(WidgetTile("a.owl", null), AppTile("b", Cell(2, 1, 0, 0)))), decoded.layout.pages.single())
    }

    @Test fun saysWhatItCouldntRead() {
        val text =
            """
            columns = 2.5
            [[page]]
            face = "a.owl"
            tiles = [ { widget = "b.owl", x = 1 }, { app = "c", widget = "d" }, { app = "" }, { widget = "e.owl", x = 0, y = 0, w = 0, h = 2 }, "f" ]
            other = 1
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(6, decoded.layout.columns)
        assertEquals(listOf(FacePage("a.owl"), TilePage(listOf(WidgetTile("b.owl", null), WidgetTile("e.owl", Cell(0, 0, 0, 0))))), decoded.layout.pages)
        val problems = decoded.problems.joinToString("\n")
        for (part in listOf("columns:", "other isn't a page's", "its tiles went on the next", "tile 1: x and y", "tile 2: a tile is one of", "tile 3: app takes", "tile 4: w takes", "tile 5: write a tile")) {
            assertTrue(problems, part in problems)
        }
    }

    @Test fun appRecordsRoundTrip() {
        val items =
            listOf(
                AppItem("app:com.mail/.Main@10", "Mail", component = "com.mail/.Main", profile = 10),
                AppItem("linux:foot", "Foot", linux = LinuxApp("Foot", "foot --server", true, "foot", "foot", "foot-icon")),
                AppItem("shortcut:abc", "Call", shortcut = ShortcutRef("com.phone", "call-1")),
            )
        val text = Toml.write(HomeFile.encode(emptyMap(), layout, items = items), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(items, decoded.items)
        assertEquals(layout.pages.map { p -> if (p is TilePage) TilePage(p.tiles.map(::unsized)) else p }, decoded.layout.pages)
    }

    @Test fun aRecordThatCannotBeReadIsSaidSo() {
        val text =
            """
            [[item]]
            label = "no key"
            [[item]]
            key = "linux:foot"
            linux = { name = "Foot", exec = "foot", id = "foot" }
            [[item]]
            key = "app:a/.B"
            profile = "ten"
            [[item]]
            key = "app:a/.B"
            label = "again"
            [[item]]
            key = "app:a/.B"
            label = "third"
            """.trimIndent()
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(listOf(AppItem("app:a/.B", "again")), decoded.items)
        val problems = decoded.problems.joinToString("\n")
        for (part in listOf("item 1: key takes", "item 2: linux takes", "item 3: profile takes", "item 5: app:a/.B is recorded already")) {
            assertTrue(problems, part in problems)
        }
    }

    @Test fun aFileWithoutRecordsReadsAsItDid() {
        val decoded = HomeFile.decode(Toml.parse("version = 1\ncolumns = 6\n[[page]]\ntiles = [ { app = \"com.mail\", x = 0, y = 0 } ]\n"), 6)
        assertEquals(emptyList<AppItem>(), decoded.items)
        assertEquals(emptyList<String>(), decoded.problems)
    }
}
