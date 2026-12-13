package dev.omalauncher.system

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerStateTest {
    private class FakePower(var reading: PowerReading) : PowerSource {
        var onChange: (() -> Unit)? = null

        override fun read() = reading

        override fun watch(onChange: () -> Unit): AutoCloseable {
            this.onChange = onChange
            return AutoCloseable { this.onChange = null }
        }

        fun change(next: PowerReading) {
            reading = next
            onChange?.invoke()
        }
    }

    private val idle = PowerReading(powerSave = false, thermal = PowerManager.THERMAL_STATUS_NONE, charging = false, batteryLow = false)

    @Test
    fun theFlowStartsWithTheSourceAndFollowsItsChanges() {
        val source = FakePower(idle)
        val power = PowerState(source)
        assertEquals(idle, power.state.value)

        source.change(idle.copy(powerSave = true))
        assertEquals(true, power.state.value.powerSave)

        source.change(idle.copy(charging = true, batteryLow = true))
        assertEquals(PowerReading(false, PowerManager.THERMAL_STATUS_NONE, charging = true, batteryLow = true), power.state.value)
    }

    @Test
    fun linuxWindowsSaveFramesInPowerSaveOrSevereHeat() {
        assertFalse(idle.savingFrames)
        assertTrue(idle.copy(powerSave = true).savingFrames)
        assertFalse(idle.copy(thermal = PowerManager.THERMAL_STATUS_MODERATE).savingFrames)
        assertTrue(idle.copy(thermal = PowerManager.THERMAL_STATUS_SEVERE).savingFrames)
        assertTrue(idle.copy(thermal = PowerManager.THERMAL_STATUS_EMERGENCY).savingFrames)
        assertFalse(idle.copy(charging = true, batteryLow = true).savingFrames)
    }
}
