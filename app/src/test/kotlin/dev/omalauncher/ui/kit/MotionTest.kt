package dev.omalauncher.ui.kit

import dev.omalauncher.theme.Motion
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.UiLook
import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTest {
    @Test fun theSystemAnimationsOffTurnEveryLookMotionOff() {
        assertEquals(Motion.None, motionFor(Motion.Normal, animationsOff = true))
        assertEquals(Motion.None, motionFor(Motion.Subtle, animationsOff = true))
    }

    @Test fun withAnimationsOnTheLookDecides() {
        assertEquals(Motion.None, motionFor(Motion.None, animationsOff = false))
        assertEquals(Motion.Subtle, motionFor(Motion.Subtle, animationsOff = false))
        assertEquals(Motion.Normal, motionFor(Motion.Normal, animationsOff = false))
    }

    @Test fun theDefaultLookMovesNothing() {
        assertEquals(Motion.None, UiLook(Style()).motion)
        assertEquals(Motion.Normal, UiLook(Style().with(Style.MOTION_UI, "normal")).motion)
    }
}
