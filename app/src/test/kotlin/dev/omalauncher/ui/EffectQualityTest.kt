package dev.omalauncher.ui

import dev.omalauncher.widgets.runtime.PowerChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectQualityTest {
    private val period = 20_000_000L
    private val late = 2 * period
    private val heavySecond = List(25) { late }
    private val calmSecond = List(50) { period }

    private fun EffectGovernor.play(
        intervals: List<Long>,
        refreshPeriod: Long = period,
        cold: Long = period,
    ) {
        beginRun(refreshPeriod)
        var at = 0L
        frame(at)
        at += cold
        frame(at)
        for (interval in intervals) {
            at += interval
            frame(at)
        }
    }

    private fun EffectGovernor.seconds(
        count: Int,
        block: List<Long>,
    ) = repeat(count) { play(block) }

    @Test
    fun steadyFramesKeepFullQuality() {
        val governor = EffectGovernor()
        governor.play(List(600) { period })
        assertEquals(EffectTier.FULL, governor.tier)
        assertEquals(EffectReason.FULL_QUALITY, governor.reason)
    }

    @Test
    fun twoLateWindowsInARowLowerTheTier() {
        val governor = EffectGovernor()
        governor.seconds(2, heavySecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
        assertEquals(EffectReason.FRAME_OVERLOAD, governor.reason)
    }

    @Test
    fun aDwellTimeSeparatesTwoLowerings() {
        val governor = EffectGovernor()
        governor.seconds(4, heavySecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
        governor.seconds(1, heavySecond)
        assertEquals(EffectTier.MINIMAL, governor.tier)
        governor.seconds(20, heavySecond)
        assertEquals(EffectTier.MINIMAL, governor.tier)
    }

    @Test
    fun aCalmRunRestoresOneTierAtATime() {
        val governor = EffectGovernor()
        governor.seconds(5, heavySecond)
        assertEquals(EffectTier.MINIMAL, governor.tier)
        governor.seconds(5, calmSecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
        assertEquals(EffectReason.FRAME_OVERLOAD, governor.reason)
        governor.seconds(5, calmSecond)
        assertEquals(EffectTier.FULL, governor.tier)
        assertEquals(EffectReason.FULL_QUALITY, governor.reason)
    }

    @Test
    fun fourSecondsOfCalmRenderingAreNotEnoughToRestore() {
        val governor = EffectGovernor()
        governor.seconds(2, heavySecond)
        governor.seconds(4, calmSecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
    }

    @Test
    fun isolatedStallsDoNotLowerTheTier() {
        val governor = EffectGovernor()
        val stalled = List(1800) { if (it % 150 == 75) 300_000_000L else period }
        governor.play(stalled)
        assertEquals(EffectTier.FULL, governor.tier)
    }

    @Test
    fun aColdStartIsNotCountedAsOverload() {
        val governor = EffectGovernor()
        governor.play(List(300) { period }, cold = 600_000_000L)
        assertEquals(EffectTier.FULL, governor.tier)
    }

    @Test
    fun aMildLateSeriesBetweenTheThresholdsKeepsTheTier() {
        val governor = EffectGovernor()
        val mild = List(40) { if (it % 10 == 5) 2 * period else period }
        repeat(12) { governor.play(mild) }
        assertEquals(EffectTier.FULL, governor.tier)
    }

    @Test
    fun heavyAndCalmWindowsAlternatingDoNotFlapTheTier() {
        val governor = EffectGovernor()
        repeat(20) {
            governor.play(heavySecond)
            governor.play(calmSecond)
        }
        assertEquals(EffectTier.FULL, governor.tier)
    }

    @Test
    fun aRefreshRateChangeBetweenRunsIsNotOverload() {
        val governor = EffectGovernor()
        governor.play(List(240) { 8_333_333L }, refreshPeriod = 8_333_333L)
        governor.play(List(300) { period }, refreshPeriod = period)
        assertEquals(EffectTier.FULL, governor.tier)
    }

    @Test
    fun aPerformanceProfileNeverLowersTheTier() {
        val governor = EffectGovernor()
        governor.setFloor(EffectFloor.of(PowerChoice.PERFORMANCE, saving = true))
        governor.seconds(10, heavySecond)
        assertEquals(EffectTier.FULL, governor.tier)
        assertEquals(EffectReason.FULL_QUALITY, governor.reason)
    }

    @Test
    fun balancedLowersOnlyWhilePowerIsSaved() {
        val governor = EffectGovernor()
        governor.setFloor(EffectFloor.of(PowerChoice.BALANCED, saving = true))
        assertEquals(EffectTier.REDUCED, governor.tier)
        assertEquals(EffectReason.POWER_SAVING, governor.reason)
        governor.setFloor(EffectFloor.of(PowerChoice.BALANCED, saving = false))
        assertEquals(EffectTier.FULL, governor.tier)
        assertEquals(EffectReason.FULL_QUALITY, governor.reason)
    }

    @Test
    fun economyKeepsReducedAndOverloadAddsToIt() {
        val governor = EffectGovernor()
        governor.setFloor(EffectFloor.of(PowerChoice.ECONOMY, saving = false))
        assertEquals(EffectTier.REDUCED, governor.tier)
        assertEquals(EffectReason.ECONOMY_PROFILE, governor.reason)
        governor.seconds(5, heavySecond)
        assertEquals(EffectTier.MINIMAL, governor.tier)
        assertEquals(EffectReason.FRAME_OVERLOAD, governor.reason)
        governor.seconds(10, calmSecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
        assertEquals(EffectReason.ECONOMY_PROFILE, governor.reason)
    }

    @Test
    fun switchingToPerformanceDropsAnOverloadAtOnce() {
        val governor = EffectGovernor()
        governor.seconds(2, heavySecond)
        assertEquals(EffectTier.REDUCED, governor.tier)
        governor.setFloor(EffectFloor.of(PowerChoice.PERFORMANCE, saving = false))
        assertEquals(EffectTier.FULL, governor.tier)
        assertEquals(EffectReason.FULL_QUALITY, governor.reason)
    }

    @Test
    fun tiersStepOneAtATimeAndStopAtTheEnds() {
        assertEquals(EffectTier.REDUCED, EffectTier.FULL.degraded())
        assertEquals(EffectTier.MINIMAL, EffectTier.REDUCED.degraded())
        assertEquals(EffectTier.MINIMAL, EffectTier.MINIMAL.degraded())
        assertEquals(EffectTier.REDUCED, EffectTier.MINIMAL.restored())
        assertEquals(EffectTier.FULL, EffectTier.FULL.restored())
    }

    @Test
    fun reducedTiersBlurAtAResolutionOneSixteenthOfTheScreen() {
        assertEquals(8, EffectTier.FULL.blurScale)
        assertEquals(16, EffectTier.REDUCED.blurScale)
        assertEquals(16, EffectTier.MINIMAL.blurScale)
    }

    @Test
    fun onlyTheFullTierAndNoReducedMotionAllowsDecorativeMotion() {
        assertTrue(EffectQuality(EffectTier.FULL, reduceMotion = false).decorative)
        assertTrue(EffectQuality(EffectTier.REDUCED, reduceMotion = false).decorative)
        assertFalse(EffectQuality(EffectTier.MINIMAL, reduceMotion = false).decorative)
        assertFalse(EffectQuality(EffectTier.FULL, reduceMotion = true).decorative)
    }

    @Test
    fun glassSkipsLensAndTouchLightingWhenEffectsAreReduced() {
        assertTrue(EffectQuality(EffectTier.FULL, reduceMotion = false).glassEffects)
        assertFalse(EffectQuality(EffectTier.REDUCED, reduceMotion = false).glassEffects)
        assertFalse(EffectQuality(EffectTier.MINIMAL, reduceMotion = false).glassEffects)
        assertFalse(EffectQuality(EffectTier.FULL, reduceMotion = true).glassEffects)
    }

    @Test
    fun frameDurationsFromTheRefreshRate() {
        assertEquals(16_666_666L, nanosPerFrame(60_000))
        assertEquals(8_333_333L, nanosPerFrame(120_000))
    }
}
