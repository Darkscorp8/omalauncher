package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertEquals
import org.junit.Test

class PreparedHomeAuthorityTest {
    @Test
    fun preparationMatchesSeparateAuthorityAndSeedForEveryStartupMode() {
        val layout = """
            columns = 5
            [[page]]
            face = "face.owl"
            [[page]]
            tiles = [ { widget = "thing.owl", x = 1, y = 2, w = 2, h = 3 }, { app = "p/.Main" } ]
            [[item]]
            key = "app:p/.Main"
            label = "Test"
            component = "p/.Main"
            [cover]
            columns = 4
            [[cover.page]]
            tiles = [ { app = "p" }, { widget = "thing.owl" } ]
        """.trimIndent()
        val texts = listOf(null, "", " \n\t", "broken = ", "version = 1\n$layout", layout, "version = 2\n$layout", "version = 3\n$layout", "version = 42\n$layout")
        val copies = SavedCopies(null, null, null)
        for (text in texts) {
            for (tookOver in listOf(false, true)) {
                for (hash in listOf(null, "stale", text?.let { sha256Hex(it.toByteArray()) })) {
                    val expectedMode = HomeAuthority.decide(text, tookOver, hash)
                    var oldReads = 0
                    var newReads = 0
                    val expected = HomeSeed.start(expectedMode, text) { oldReads++; copies }
                    val (actualMode, actual) = HomeAuthority.prepareSeed(text, tookOver, hash) { newReads++; copies }
                    assertEquals(expectedMode, actualMode)
                    assertEquals(oldReads, newReads)
                    assertEquals(expected.mainColumns, actual.mainColumns)
                    assertEquals(expected.ownColumns, actual.ownColumns)
                    assertEquals(expected.cells, actual.cells)
                    assertEquals(expected.pages, actual.pages)
                    assertEquals(expected.items, actual.items)
                    assertEquals(expected.folders, actual.folders)
                }
            }
        }
    }
}
