package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WidgetPowerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun settings(): WidgetPowerSettings = WidgetPowerSettings(File(tmp.root, "widget-power.json"))

    @Test fun anUnknownOrMissingChoiceIsBalanced() {
        assertEquals(PowerChoice.BALANCED, PowerChoice.of(null))
        assertEquals(PowerChoice.BALANCED, PowerChoice.of("turbo"))
        assertEquals(PowerChoice.ECONOMY, PowerChoice.of("economy"))
    }

    @Test fun balancedOnlyLimitsWhileSaving() {
        assertEquals(Ceilings.NONE, Ceilings.of(PowerChoice.BALANCED, saving = false))
        assertEquals(Ceilings.SAVING, Ceilings.of(PowerChoice.BALANCED, saving = true))
    }

    @Test fun economyLimitsAlwaysAndPerformanceNever() {
        assertEquals(Ceilings.SAVING, Ceilings.of(PowerChoice.ECONOMY, saving = false))
        assertEquals(Ceilings.SAVING, Ceilings.of(PowerChoice.ECONOMY, saving = true))
        assertEquals(Ceilings.NONE, Ceilings.of(PowerChoice.PERFORMANCE, saving = false))
        assertEquals(Ceilings.NONE, Ceilings.of(PowerChoice.PERFORMANCE, saving = true))
    }

    @Test fun aMissingFileStartsBalancedWithNothingPaused() {
        val s = settings()
        assertEquals(PowerChoice.BALANCED, s.choice)
        assertFalse(s.paused.contains("a.owl"))
    }

    @Test fun theChoiceAndPausedWidgetsSurviveARestart() {
        val first = settings()
        first.choose(PowerChoice.ECONOMY)
        first.setPaused("clock.owl", true)
        first.setPaused("news.owl", true)

        val again = settings()
        assertEquals(PowerChoice.ECONOMY, again.choice)
        assertEquals(setOf("clock.owl", "news.owl"), again.paused)
    }

    @Test fun forgettingAWidgetClearsItsPauseAndTheClearIsSaved() {
        val s = settings()
        s.setPaused("clock.owl", true)
        s.forget("clock.owl")
        assertFalse(s.paused.contains("clock.owl"))
        assertFalse(settings().paused.contains("clock.owl"))
    }

    @Test fun pausingTwiceKeepsOnePause() {
        val s = settings()
        s.setPaused("clock.owl", true)
        s.setPaused("clock.owl", true)
        assertEquals(setOf("clock.owl"), s.paused)
        s.setPaused("clock.owl", false)
        assertTrue(s.paused.isEmpty())
    }
}
