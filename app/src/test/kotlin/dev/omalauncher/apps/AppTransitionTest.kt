package dev.omalauncher.apps

import dev.omalauncher.theme.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTransitionTest {
    @Test fun disabledByDefaultAndWhenReducedMotionIsOn() {
        val off = AppTransition.resolve(Style(), BoundRect(10, 20, 110, 120), reduceMotion = false)
        assertFalse(off.enabled)
        assertEquals(TransitionPreset.NONE, off.preset)

        val scaleStyle = Style().with(Style.ANIMATION_PRESET, "scale")
        val reduced = AppTransition.resolve(scaleStyle, BoundRect(10, 20, 110, 120), reduceMotion = true)
        assertFalse(reduced.enabled)
        assertEquals(0, reduced.durationMs)
    }

    @Test fun legacyAppAnimationFlagMapsToRevealPreset() {
        val legacy = Style().with(Style.APP_ANIMATION, true)
        val resolved = AppTransition.resolve(legacy)
        assertTrue(resolved.enabled)
        assertEquals(TransitionPreset.REVEAL, resolved.preset)
        assertEquals(TransitionPreset.REVEAL.baseDurationMs, resolved.durationMs)

        val explicitOverride = legacy.with(Style.ANIMATION_PRESET, "scale")
        assertEquals(TransitionPreset.SCALE, AppTransition.resolve(explicitOverride).preset)
    }

    @Test fun speedAndParametersShapeTransition() {
        val style =
            Style()
                .with(Style.ANIMATION_PRESET, "scale")
                .with(Style.ANIMATION_SPEED, 2.0)
                .with(Style.ANIMATION_BLUR, 18.0)
                .with(Style.ANIMATION_RADIUS, 32.0)
                .with(Style.ANIMATION_DIM, 0.5)
        val resolved = AppTransition.resolve(style, BoundRect(0, 0, 100, 100))
        assertTrue(resolved.enabled)
        assertEquals(150, resolved.durationMs)
        assertEquals(18f, resolved.blurRadiusDp, 0.01f)
        assertEquals(32f, resolved.cornerRadiusDp, 0.01f)
        assertEquals(0.5f, resolved.dimAlpha, 0.01f)
    }

    @Test fun boundsRegistryScopesByDisplaySurfaceAndGeneration() {
        val registry = IconBoundsRegistry()
        val rect = BoundRect(10, 20, 110, 120)
        registry.record("a:app", rect, surface = "home", displayId = 0, generation = 0, nowMs = 1_000)

        assertNotNull(registry.lookup("a:app", displayId = 0, nowMs = 1_500))
        assertNull(registry.lookup("a:app", displayId = 1, nowMs = 1_500))
        assertNull(registry.lookup("a:app", displayId = 0, surface = "folder", nowMs = 1_500))

        registry.bumpGeneration(0)
        assertNull(registry.lookup("a:app", displayId = 0, nowMs = 1_500))

        registry.record("a:app", rect, surface = "folder", displayId = 0, generation = 1, nowMs = 2_000)
        assertNotNull(registry.lookup("a:app", displayId = 0, nowMs = 2_500))
        registry.clearSurface("folder", displayId = 0)
        assertNull(registry.lookup("a:app", displayId = 0, nowMs = 2_500))
    }

    @Test fun emptyOrStaleBoundsAreDiscarded() {
        val registry = IconBoundsRegistry()
        registry.record("a:empty", BoundRect(10, 10, 10, 50), surface = "home", displayId = 0, nowMs = 1_000)
        assertNull(registry.lookup("a:empty", displayId = 0, nowMs = 1_100))

        registry.record("a:old", BoundRect(0, 0, 50, 50), surface = "home", displayId = 0, nowMs = 1_000)
        assertNull(registry.lookup("a:old", displayId = 0, nowMs = 1_000 + IconBoundsRegistry.MAX_AGE_MS + 1))
    }
}
