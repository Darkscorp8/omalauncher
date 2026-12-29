package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeAuthorityTest {
    private val legacy = "columns = 6\n[[page]]\nface = \"a.owl\"\n"

    @Test fun aFreshInstallHasNoFile() {
        assertEquals(HomeAuthority.Start.Fresh, HomeAuthority.decide(null, tookOver = false, writtenHash = null))
    }

    @Test fun aFileThatWasTakenOverAndIsGoneIsMissing() {
        assertEquals(HomeAuthority.Start.Missing, HomeAuthority.decide(null, tookOver = true, writtenHash = "x"))
    }

    @Test fun aFileThatDoesNotParseIsUnreadableBeforeTheTakeover() {
        assertEquals(HomeAuthority.Start.Unreadable, HomeAuthority.decide("key = \"open", tookOver = false, writtenHash = null))
    }

    @Test fun aFileThatDoesNotParseIsDamagedAfterTheTakeover() {
        assertEquals(HomeAuthority.Start.Damaged, HomeAuthority.decide("key = \"open", tookOver = true, writtenHash = null))
    }

    @Test fun aVersionTwoFileIsCurrent() {
        assertEquals(HomeAuthority.Start.Current, HomeAuthority.decide("version = 2\n$legacy", tookOver = false, writtenHash = null))
    }

    @Test fun aBlankFileAfterTheTakeoverIsCurrent() {
        assertEquals(HomeAuthority.Start.Current, HomeAuthority.decide("", tookOver = true, writtenHash = null))
    }

    @Test fun anUnedittedFileFromBeforeTheTakeoverIsLegacyAndNotEdited() {
        val written = "version = 1\n$legacy"
        assertEquals(HomeAuthority.Start.Legacy(edited = false), HomeAuthority.decide(written, tookOver = false, writtenHash = sha256Hex(written.toByteArray())))
    }

    @Test fun aFileTheUserChangedIsLegacyAndEdited() {
        assertEquals(HomeAuthority.Start.Legacy(edited = true), HomeAuthority.decide(legacy, tookOver = false, writtenHash = "other"))
    }

    @Test fun aVersionOneFileAfterTheTakeoverIsReconciledAgain() {
        assertEquals(HomeAuthority.Start.Legacy(edited = true), HomeAuthority.decide(legacy, tookOver = true, writtenHash = null))
    }
    @Test
    fun authoritativeStartsDoNotReadLegacyCopies() {
        val current = HomeSeed.start(HomeAuthority.Start.Current, "version = 2") { error("legacy preferences read") }
        assertEquals(CLASSIC_COLUMNS, current.mainColumns)
        assertTrue(HomeSeed.start(HomeAuthority.Start.Missing, null) { error("legacy preferences read") } === HomeSeed.EMPTY)
        assertTrue(HomeSeed.start(HomeAuthority.Start.Damaged, "bad") { error("legacy preferences read") } === HomeSeed.EMPTY)
    }

    @Test
    fun legacyStartsReadSavedCopiesExactlyOnce() {
        for (start in listOf(HomeAuthority.Start.Fresh, HomeAuthority.Start.Legacy(false), HomeAuthority.Start.Legacy(true), HomeAuthority.Start.Unreadable)) {
            var reads = 0
            val seed = HomeSeed.start(start, null) {
                reads++
                SavedCopies(null, null, null)
            }
            assertEquals(1, reads)
            assertEquals(CLASSIC_COLUMNS, seed.mainColumns)
        }
    }
}
