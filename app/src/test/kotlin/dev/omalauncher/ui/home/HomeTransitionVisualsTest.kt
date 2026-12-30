package dev.omalauncher.ui.home

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class HomeTransitionVisualsTest {
    @Test
    fun exactVisualThresholdAndFloatOrder() {
        val rand = Random(0x5452414e)
        repeat(20000) {
            val density = Density(0.5f + rand.nextFloat() * 4f)
            val active = rand.nextBoolean()
            val full = rand.nextBoolean()
            val decorative = rand.nextBoolean()
            val blur = rand.nextFloat() * 32f
            val dim = rand.nextFloat() * 0.8f
            val progress = rand.nextFloat()
            val oldBlur = with(density) { (if (active && full && decorative) blur * progress else 0f).dp.toPx() }
            val oldDim = if (active && decorative) dim * progress else 0f
            val visuals = HomeTransitionVisuals(
                density,
                blur.takeIf { active && full && decorative },
                dim.takeIf { active && decorative },
            ) { progress }
            assertEquals(oldBlur.toRawBits(), visuals.blurPx().toRawBits())
            assertEquals(oldDim.toRawBits(), visuals.dimAlpha().toRawBits())
            assertEquals(oldBlur > 0.5f, visuals.blurVisible.value)
            assertEquals(oldDim > 0.005f, visuals.dimVisible.value)
        }
    }

    @Test
    fun desktopSnapshotScopeOnlyInvalidatedAtEffectThresholds() {
        val progress = mutableFloatStateOf(0f)
        val visuals = HomeTransitionVisuals(Density(2.75f), 18f, 0.2f) { progress.floatValue }
        val rawScope = Any()
        val visualScope = Any()
        var rawInvalidations = 0
        var visualInvalidations = 0
        val rawChanged: (Any) -> Unit = { rawInvalidations++ }
        val visualChanged: (Any) -> Unit = { visualInvalidations++ }
        val observer = SnapshotStateObserver { it() }
        fun observe() {
            observer.observeReads(rawScope, rawChanged) { progress.floatValue }
            observer.observeReads(visualScope, visualChanged) {
                visuals.blurVisible.value
                visuals.dimVisible.value
            }
        }
        observer.start()
        try {
            observe()
            var expected = false to false
            var changes = 0
            val frames = (1..120).toList() + (119 downTo 0).toList()
            for (frame in frames) {
                val p = frame / 120f
                progress.floatValue = p
                Snapshot.sendApplyNotifications()
                val next = (18f * p * 2.75f > 0.5f) to (0.2f * p > 0.005f)
                if (next != expected) changes++
                expected = next
                observe()
            }
            assertEquals(frames.size, rawInvalidations)
            assertEquals(changes, visualInvalidations)
            assertTrue(visualInvalidations <= 4)
        } finally {
            observer.stop()
            observer.clear()
        }
    }
}
