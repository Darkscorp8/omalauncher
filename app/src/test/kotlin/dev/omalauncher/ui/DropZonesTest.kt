package dev.omalauncher.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropTargetKind
import dev.omalauncher.system.DropTargetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DropZonesTest {
    private val app = DropItem.AppIcon("org.example", "Example", "org.example/.Main", 0, null)
    private val events = mutableListOf<String>()

    private fun zone(
        name: String,
        at: Rect?,
        kind: DropTargetKind = DropTargetKind.WIDGET,
    ) = DropZone(DropTargetSpec(name, kind, acceptedMimes = listOf(app.mime)), { at }, { events += "$name ${if (it == null) "left" else "over"}" }, { _, items -> events += "$name got ${items.size}" })

    @Test fun anIconMovesFreelyUntilItIsOverAWidgetThatTakesIt() {
        val zones = DropZones()
        zones.add(zone("a", Rect(0f, 0f, 10f, 10f)))
        zones.add(zone("bar", Rect(20f, 0f, 30f, 10f), DropTargetKind.SEARCH))
        zones.add(zone("gone", null))
        assertFalse(zones.hover(app, Offset(50f, 50f)))
        assertFalse(zones.hover(app, Offset(25f, 5f)))
        assertFalse(zones.drop(app))
        assertTrue(zones.hover(app, Offset(5f, 5f)))
        assertTrue(zones.hover(app, Offset(6f, 5f)))
        assertFalse(zones.hover(app, Offset(50f, 50f)))
        assertFalse(zones.drop(app))
        assertEquals(listOf("a over", "a left"), events)
    }

    @Test fun aDropGoesToTheZoneUnderTheIconOnce() {
        val zones = DropZones()
        val a = zone("a", Rect(0f, 0f, 10f, 10f))
        zones.add(a)
        zones.hover(app, Offset(5f, 5f))
        assertTrue(zones.drop(app))
        assertFalse(zones.drop(app))
        zones.hover(app, Offset(5f, 5f))
        zones.remove(a)
        assertFalse(zones.drop(app))
        assertEquals(listOf("a over", "a left", "a got 1", "a over"), events)
    }
}
