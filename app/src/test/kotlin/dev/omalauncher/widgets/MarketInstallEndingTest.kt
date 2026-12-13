package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class MarketInstallEndingTest {
    @Test
    fun aCancelBeforeTheCommitRestoresThePlacements() {
        assertEquals(InstallEnding.CANCELLED, installEnding(committed = false, cancelled = true))
    }

    @Test
    fun aCancelAfterTheCommitKeepsThePlacementsAndReportsTheInstall() {
        assertEquals(InstallEnding.PUBLISHED, installEnding(committed = true, cancelled = true))
    }

    @Test
    fun aFailedCommitRestoresThePlacements() {
        assertEquals(InstallEnding.FAILED, installEnding(committed = false, cancelled = false))
    }

    @Test
    fun aCommittedInstallWithoutACancelKeepsThePlacements() {
        assertEquals(InstallEnding.PUBLISHED, installEnding(committed = true, cancelled = false))
    }
}
