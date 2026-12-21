package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LookImportTest {
    private val good =
        """
        name = "Calm Night"
        description = "dark and rounded"

        [panels]
        corners = 12

        [buttons]
        style = "filled"
        """.trimIndent()

    private fun review(
        fileName: String = "calm.omalook.toml",
        text: String = good,
    ) = LookImports.review(fileName, text.toByteArray())

    private fun keysOf(style: Style) = Style.LOOK.filter { style.has(it) }.map { it.key }.toSet()

    @Test fun aGoodFileIsSavedUnderItsNameWithItsKeys() {
        val review = review()
        assertEquals("calm-night", review.file)
        assertEquals("Calm Night", review.name)
        assertEquals("dark and rounded", review.description)
        assertEquals(emptyList<String>(), review.problems)
        assertEquals(12.0, review.style[Style.PANELS_CORNERS], 0.0)
        assertEquals(setOf(Style.PANELS_CORNERS.key, Style.BUTTONS_STYLE.key), keysOf(review.style))
    }

    @Test fun aFileWithoutANameTakesItsOwnName() {
        val review = review(text = "[panels]\ncorners = 8\n")
        assertEquals("calm", review.name)
        assertEquals("calm", review.file)
    }

    @Test fun anUnknownKeyIsReportedAndLeftOut() {
        val review = review(text = "name = \"Calm\"\n[panels]\nnope = 1\ncorners = 8\n")
        assertEquals("calm", review.file)
        assertEquals(1, review.problems.size)
        assertTrue(review.problems.single().contains("panels.nope isn't a look key"))
        assertEquals(setOf(Style.PANELS_CORNERS.key), keysOf(review.style))
    }

    @Test fun aNonLookKeyIsReportedAndLeftOut() {
        val review = review(text = "name = \"Calm\"\ntheme = \"nord\"\n[ui]\nlook = \"soft\"\n")
        assertEquals("calm", review.file)
        assertEquals(2, review.problems.size)
        assertTrue(review.problems.any { it.contains("theme isn't a look key") })
        assertTrue(review.problems.any { it.contains("ui.look isn't a look key") })
        assertEquals(emptySet<String>(), keysOf(review.style))
    }

    @Test fun aValueOutOfRangeIsReportedAndLeftOut() {
        val review = review(text = "name = \"Calm\"\n[panels]\ncorners = 99\n")
        assertEquals("calm", review.file)
        assertTrue(review.problems.single().contains("panels.corners"))
        assertFalse(review.style.has(Style.PANELS_CORNERS))
    }

    @Test fun aHugeFileIsRefusedWithoutBeingParsed() {
        val huge = ByteArray(LookImports.MAX_BYTES + 1) { '#'.code.toByte() }
        val review = LookImports.review("big.omalook.toml", huge)
        assertNull(review.file)
        assertTrue(review.problems.single().contains("bigger than 64 KiB"))
    }

    @Test fun aFileExactlyAtTheLimitIsNotRefusedForItsSize() {
        val padding = "# " + "x".repeat(LookImports.MAX_BYTES - good.length - 4) + "\n"
        val bytes = (good + "\n" + padding).toByteArray()
        assertEquals(LookImports.MAX_BYTES, bytes.size)
        assertEquals("calm-night", LookImports.review("calm.omalook.toml", bytes).file)
    }

    @Test fun aNameWithoutLatinLettersIsRefused() {
        val review = review(text = "name = \"日本語\"\n[panels]\ncorners = 8\n")
        assertNull(review.file)
        assertTrue(review.problems.single().contains("doesn't make a file name"))
    }

    @Test fun aNameThatIsNotTextIsReportedAndTheStemUsed() {
        val review = review(text = "name = 3\n")
        assertEquals("calm", review.file)
        assertTrue(review.problems.single().contains("name must be text"))
    }

    @Test fun aFileThatIsNotALookIsRefused() {
        for (fileName in listOf("calm.toml", "calm.omalook.toml.txt", "omalook.toml")) {
            val review = review(fileName = fileName)
            assertNull(fileName, review.file)
            assertTrue(fileName, review.problems.single().contains("must end in .omalook.toml"))
        }
    }

    @Test fun aFileThatDoesNotParseIsRefusedAndNothingIsApplied() {
        val review = review(text = "name = \"Calm\n[panels\n")
        assertNull(review.file)
        assertTrue(review.problems.single().contains("nothing in it was applied"))
        assertEquals(emptySet<String>(), keysOf(review.style))
    }

    @Test fun aSavedLookReadsBackWithItsKeysOnly() {
        val first = review()
        val text = LookPresets.encode(first.name, first.description, first.style, onlySet = true)
        val again = LookImports.review("calm-night.omalook.toml", text.toByteArray())
        assertEquals(emptyList<String>(), again.problems)
        assertEquals(keysOf(first.style), keysOf(again.style))
        assertEquals(first.style[Style.PANELS_CORNERS], again.style[Style.PANELS_CORNERS], 0.0)
    }

    @Test fun theShareNameIsTheSanitizedNameWithTheSuffix() {
        assertEquals("calm-night.omalook.toml", LookPresets.shareFileName("Calm Night"))
        assertEquals("soft.omalook.toml", LookPresets.shareFileName("soft"))
        assertEquals("look.omalook.toml", LookPresets.shareFileName("日本語"))
    }

    @Test fun aSharedNameIsAFileNameThatImportsBackUnderTheSameLook() {
        val shared = LookPresets.shareFileName("Calm Night")
        val review = LookImports.review(shared, LookPresets.encode("Calm Night", "d", Style(), onlySet = true).toByteArray())
        assertEquals(LookPresets.fileName("Calm Night"), review.file)
    }
}
