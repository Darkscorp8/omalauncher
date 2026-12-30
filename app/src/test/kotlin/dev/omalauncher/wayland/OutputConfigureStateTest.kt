package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OutputConfigureStateTest {
    private val phone = OutputInfo(1080, 2400, 3, 68, 151, 120_000, displayId = 0, name = "Phone", fractionalScale = 360)
    private val hdmi = OutputInfo(1920, 1080, 1, 520, 290, 60_000, displayId = 2, name = "HDMI", fractionalScale = 120)

    @Test fun firstSameChangedOrderAndEmptyAreConservative() {
        val state = OutputConfigureState()
        val forced = ArrayList<Boolean>()
        fun apply(vararg outputs: OutputInfo) = state.apply(outputs.toList()) { forced += it }

        apply(phone)
        apply(phone.copy())
        apply(phone, hdmi)
        apply(phone, hdmi.copy())
        apply(hdmi, phone)
        apply(hdmi.copy(), phone.copy())
        apply(phone)
        apply(phone.copy(refreshMilliHz = 60_000))
        apply(phone.copy(refreshMilliHz = 60_000))
        apply()
        apply()
        apply(phone.copy(refreshMilliHz = 60_000))

        assertEquals(listOf(true, false, true, false, true, false, true, true, false, true, false, true), forced)
    }

    @Test fun failureNeverCommitsAndForcesTheNextAttempt() {
        val state = OutputConfigureState()
        state.apply(listOf(phone)) { assertTrue(it) }
        try {
            state.apply(listOf(phone.copy())) { force ->
                assertFalse(force)
                error("failure in server or window configure")
            }
            fail("callback should fail")
        } catch (e: IllegalStateException) {
            assertEquals("failure in server or window configure", e.message)
        }
        state.apply(listOf(phone.copy())) { assertTrue(it) }
        state.apply(listOf(phone.copy())) { assertFalse(it) }
        try {
            state.apply(listOf(phone, hdmi)) { force ->
                assertTrue(force)
                error("failure in changed output")
            }
            fail("callback should fail")
        } catch (e: IllegalStateException) {
            assertEquals("failure in changed output", e.message)
        }
        state.apply(listOf(phone)) { assertTrue(it) }
        state.apply(listOf(phone)) { assertFalse(it) }
    }
}
