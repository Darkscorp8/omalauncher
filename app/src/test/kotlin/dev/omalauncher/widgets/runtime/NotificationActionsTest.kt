package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationActionsTest {
    private val open = ShownButton("Open", false)
    private val reply = ShownButton("Reply", true)
    private val mute = ShownButton("Mute", false)

    @Test fun aButtonStillWhereTheSnapshotShowedItIsPressable() {
        val shown = ShownButtons()
        shown.show(mapOf("n" to listOf(open, reply)))
        assertTrue(shown.stillAt("n", 0, listOf(open, reply)))
        assertTrue(shown.stillAt("n", 1, listOf(open, reply)))
    }

    @Test fun aChangedOrderPressesNothing() {
        val shown = ShownButtons()
        shown.show(mapOf("n" to listOf(open, reply)))
        assertFalse(shown.stillAt("n", 0, listOf(reply, open)))
        assertFalse(shown.stillAt("n", 1, listOf(reply, open)))
    }

    @Test fun aRemovedButtonPressesNothingPastTheEnd() {
        val shown = ShownButtons()
        shown.show(mapOf("n" to listOf(open, reply)))
        assertFalse(shown.stillAt("n", 1, listOf(open)))
        assertTrue(shown.stillAt("n", 0, listOf(open)))
        assertFalse(shown.stillAt("n", -1, listOf(open)))
    }

    @Test fun aButtonThatChangedKindIsNotPressed() {
        val shown = ShownButtons()
        shown.show(mapOf("n" to listOf(open)))
        assertFalse(shown.stillAt("n", 0, listOf(ShownButton("Open", true))))
    }

    @Test fun aNotificationTheWidgetNeverSawPressesNothing() {
        assertFalse(ShownButtons().stillAt("n", 0, listOf(open)))
    }

    @Test fun aNewerSnapshotReplacesTheOlderOne() {
        val shown = ShownButtons()
        shown.show(mapOf("n" to listOf(open)))
        shown.show(mapOf("n" to listOf(mute)))
        assertFalse(shown.stillAt("n", 0, listOf(open)))
        assertTrue(shown.stillAt("n", 0, listOf(mute)))
    }
}
