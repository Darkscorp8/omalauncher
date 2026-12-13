package dev.omalauncher.wayland

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeysTest {
    @Test fun theGamepadTypesAEnterBEscapeAndTheShouldersPageKeys() {
        assertEquals(28, Keys.gamepad(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(1, Keys.gamepad(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(104, Keys.gamepad(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(109, Keys.gamepad(KeyEvent.KEYCODE_BUTTON_R1))
    }

    @Test fun theDpadIsNotRemappedAndOtherButtonsTypeNothing() {
        assertNull(Keys.gamepad(KeyEvent.KEYCODE_DPAD_UP))
        assertNull(Keys.gamepad(KeyEvent.KEYCODE_BUTTON_X))
        assertNull(Keys.gamepad(KeyEvent.KEYCODE_BUTTON_START))
    }
}
