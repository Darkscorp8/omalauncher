package dev.omalauncher.recovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StartupGuardTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "recovery.json") }

    private fun process() = StartupGuard(file)

    @Test
    fun aFreshInstallStartsNormally() {
        assertEquals(StartupGuard.Mode.NORMAL, process().begin())
    }

    @Test
    fun repeatedUnattributedCrashesStartSafeMode() {
        process().apply { crashed(); crashed() }
        assertEquals(StartupGuard.Mode.SAFE, process().begin())
    }

    @Test
    fun crashesAttributedToOneWidgetQuarantineIt() {
        process().apply { faulted("clock.owl"); crashed() }
        process().apply { faulted("clock.owl"); crashed() }

        val next = process()
        assertEquals(StartupGuard.Mode.NORMAL, next.begin())
        assertTrue(next.isQuarantined("clock.owl"))
        assertEquals(0, next.snapshot().failures)
    }

    @Test
    fun crashesAttributedToDifferentWidgetsStartSafeModeWithoutBlame() {
        process().apply { faulted("clock.owl"); crashed() }
        process().apply { faulted("weather.owl"); crashed() }

        val next = process()
        assertEquals(StartupGuard.Mode.SAFE, next.begin())
        assertFalse(next.isQuarantined("clock.owl"))
        assertFalse(next.isQuarantined("weather.owl"))
    }

    @Test
    fun clearingAfterASettledStartResetsTheCounter() {
        process().apply { crashed(); crashed() }
        process().clear()
        assertEquals(StartupGuard.Mode.NORMAL, process().begin())
    }

    @Test
    fun safeModeHoldsUntilItIsLeft() {
        process().apply { crashed(); crashed() }
        assertEquals(StartupGuard.Mode.SAFE, process().begin())
        assertEquals(StartupGuard.Mode.SAFE, process().begin())
    }

    @Test
    fun aTrialThatCrashesReturnsTheWidgetToQuarantine() {
        process().quarantine("clock.owl")
        process().trial("clock.owl")
        process().crashed()

        val next = process()
        assertEquals(StartupGuard.Mode.NORMAL, next.begin())
        assertTrue(next.isQuarantined("clock.owl"))
        assertNull(next.snapshot().trial)
    }

    @Test
    fun aTrialThatSettlesStaysEnabled() {
        process().quarantine("clock.owl")
        process().trial("clock.owl")
        process().clear()

        val next = process()
        assertEquals(StartupGuard.Mode.NORMAL, next.begin())
        assertFalse(next.isQuarantined("clock.owl"))
        assertNull(next.snapshot().trial)
    }

    @Test
    fun quarantineSurvivesARestartAndReleaseUndoesIt() {
        process().quarantine("clock.owl")
        assertTrue(process().isQuarantined("clock.owl"))

        process().release("clock.owl")
        assertFalse(process().isQuarantined("clock.owl"))
    }

    @Test
    fun aRenamedWidgetKeepsItsQuarantineAndALeftOverNameDoesNot() {
        process().quarantine("clock.owl")
        process().renamed("clock.owl", "timer.owl")
        assertFalse(process().isQuarantined("clock.owl"))
        assertTrue(process().isQuarantined("timer.owl"))
    }

    @Test
    fun retainDropsTheQuarantineOfAFileThatIsGone() {
        process().quarantine("clock.owl")
        process().quarantine("timer.owl")
        process().retain(setOf("timer.owl"))
        assertFalse(process().isQuarantined("clock.owl"))
        assertTrue(process().isQuarantined("timer.owl"))
    }
}
