package dev.omalauncher.widgets

import dev.omalauncher.apps.ShortcutRef
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSeedTest {
    private val mail = AppItem("app:com.mail/.Main", "Mail", component = "com.mail/.Main")
    private val slack = AppItem("app:com.slack/.Main@10", "Slack", component = "com.slack/.Main", profile = 10)
    private val foot = AppItem("linux:foot", "Foot", linux = LinuxApp("Foot", "foot", false, "foot", null, null))
    private val folder = "folder:app:com.slack/.Main@10"

    private val text =
        """
        columns = 6
        [[page]]
        face = "terminal.owl"
        [[page]]
        tiles = [ { widget = "50-memory.owl", x = 0, y = 0, w = 3, h = 4 }, { app = "com.mail", x = 3, y = 0 }, { folder = "Work", apps = [ "app:com.slack/.Main@10", "linux:foot", "ghost" ], x = 4, y = 0 }, { app = "linux:gone", x = 5, y = 0 } ]
        [cover]
        columns = 6
        [[cover.page]]
        tiles = [ { widget = "50-memory.owl", x = 0, y = 0, w = 6, h = 3 }, { app = "com.mail", x = 0, y = 3 }, { app = "linux:foot", x = 1, y = 3 } ]
        [[item]]
        key = "app:com.mail/.Main"
        label = "Mail"
        component = "com.mail/.Main"
        [[item]]
        key = "app:com.slack/.Main@10"
        label = "Slack"
        component = "com.slack/.Main"
        profile = 10
        [[item]]
        key = "linux:foot"
        label = "Foot"
        linux = { name = "Foot", exec = "foot", terminal = false, id = "foot" }
        """.trimIndent()

    @Test fun seedsHomeFromTheFile() {
        val seed = HomeSeed.fromFile(HomeFile.decode(Toml.parse(text), CLASSIC_COLUMNS))
        assertEquals(6, seed.mainColumns)
        assertEquals(
            mapOf("terminal.owl" to 0, "50-memory.owl" to 1, mail.key to 1, folder to 1),
            seed.pages.getValue(Screen.MAIN),
        )
        assertEquals(
            mapOf("50-memory.owl" to Cell(0, 0, 3, 4), mail.key to Cell(3, 0, 1, 1), folder to Cell(4, 0, 1, 1)),
            seed.cells.getValue(Screen.MAIN),
        )
        assertEquals(
            listOf(SeedItem(mail, 1), SeedItem(slack, 1, folder), SeedItem(foot, 1, folder)),
            seed.items,
        )
        assertEquals(listOf(FolderEntry(folder, 1, "Work")), seed.folders)
    }

    @Test fun otherScreensKeepOnlyWhatIsOnMain() {
        val seed = HomeSeed.fromFile(HomeFile.decode(Toml.parse(text), CLASSIC_COLUMNS))
        assertEquals(mapOf("50-memory.owl" to 1, mail.key to 1, "linux:foot" to 1), seed.pages.getValue(Screen.COVER))
        assertEquals(
            mapOf("50-memory.owl" to Cell(0, 0, 6, 3), mail.key to Cell(0, 3, 1, 1), "linux:foot" to Cell(1, 3, 1, 1)),
            seed.cells.getValue(Screen.COVER),
        )
    }

    @Test fun anAppWithoutARecordIsLeftOut() {
        val seed = HomeSeed.fromFile(HomeFile.decode(Toml.parse("[[page]]\ntiles = [ { app = \"com.nobody\" }, { app = \"app:a/.B\" } ]\n"), CLASSIC_COLUMNS))
        assertEquals(emptyList<SeedItem>(), seed.items)
        assertEquals(emptyMap<String, Int>(), seed.pages.getValue(Screen.MAIN))
    }

    @Test fun shortcutRecordsKeepTheirReference() {
        val shortcut = AppItem("shortcut:abc", "Call", shortcut = ShortcutRef("com.phone", "call-1"))
        val file = "[[page]]\ntiles = [ { app = \"shortcut:abc\", x = 2, y = 0 } ]\n[[item]]\nkey = \"shortcut:abc\"\nlabel = \"Call\"\nshortcut = { package = \"com.phone\", id = \"call-1\" }\n"
        val seed = HomeSeed.fromFile(HomeFile.decode(Toml.parse(file), CLASSIC_COLUMNS))
        assertEquals(listOf(SeedItem(shortcut, 1)), seed.items)
        assertEquals(Cell(2, 0, 1, 1), seed.cells.getValue(Screen.MAIN)[shortcut.key])
    }
}
