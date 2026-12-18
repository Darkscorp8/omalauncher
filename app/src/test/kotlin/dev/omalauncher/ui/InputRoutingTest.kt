package dev.omalauncher.ui

import dev.omalauncher.system.FocusRegistry
import dev.omalauncher.system.SurfaceKind
import android.view.KeyEvent
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRoutingTest {
    @Test
    fun enterOpeningWindowCancelsStaleUpAfterTransfer() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME, targetId = "tile-1")

        val down =
            KeyRouteRequest(
                scopeId = "home",
                displayId = 0,
                deviceId = 1,
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_DOWN,
            )
        assertEquals(RoutingDecision.PASS_THROUGH, router.routeKey(down))

        focus.handoff("home", "linux-1", toDisplayId = 0, kind = SurfaceKind.LINUX_WINDOW, targetId = "win-1")
        router.onTransfer("home", "linux-1")

        var guestReceivedUp = false
        val upOnHome = down.copy(action = KeyEvent.ACTION_UP)
        val upOnLinux =
            KeyRouteRequest(
                scopeId = "linux-1",
                displayId = 0,
                deviceId = 1,
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_UP,
            )
        assertEquals(RoutingDecision.CANCELLED, router.routeKey(upOnHome, onGuestKey = {
            guestReceivedUp = true
            true
        }))
        assertEquals(RoutingDecision.PASS_THROUGH, router.routeKey(upOnLinux, onGuestKey = {
            guestReceivedUp = true
            true
        }))
        assertFalse(guestReceivedUp)
    }

    @Test
    fun backDuringDragPassesThroughAndCancelledPointerProducesNoTap() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME, targetId = "grid")

        router.beginPointer(deviceId = 3, pointerId = 0, toolType = MotionEvent.TOOL_TYPE_FINGER, scopeId = "home", displayId = 0, x = 100f, y = 200f)
        assertTrue(router.hasActivePointer("home"))

        val back =
            KeyRouteRequest(
                scopeId = "home",
                displayId = 0,
                deviceId = 0,
                keyCode = KeyEvent.KEYCODE_BACK,
                action = KeyEvent.ACTION_DOWN,
            )
        assertEquals(RoutingDecision.PASS_THROUGH, router.routeKey(back))

        router.cancelAll("home")
        assertFalse(router.hasActivePointer("home"))
        assertEquals(RoutingDecision.CANCELLED, router.endPointer(deviceId = 3, pointerId = 0, cancelled = false))
    }

    @Test
    fun aPanelThatOpensDuringADragKeepsTheDragAlive() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        val home = focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME, targetId = "grid")

        router.beginPointer(deviceId = 3, pointerId = 0, toolType = MotionEvent.TOOL_TYPE_FINGER, scopeId = "home", displayId = 0, x = 100f, y = 900f)
        home.pushOverlay(SurfaceKind.OVERLAY, traps = true, enters = true) { true }
        home.recordTarget("search", SurfaceKind.HOME)

        assertEquals(RoutingDecision.HANDLED, router.updatePointer(deviceId = 3, pointerId = 0, x = 100f, y = 400f))
        assertEquals(RoutingDecision.HANDLED, router.endPointer(deviceId = 3, pointerId = 0))
    }

    @Test
    fun twoPointersTrackIndependently() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME)

        router.beginPointer(deviceId = 2, pointerId = 0, toolType = MotionEvent.TOOL_TYPE_FINGER, scopeId = "home", displayId = 0, x = 10f, y = 20f)
        router.beginPointer(deviceId = 2, pointerId = 1, toolType = MotionEvent.TOOL_TYPE_FINGER, scopeId = "home", displayId = 0, x = 50f, y = 60f)
        assertEquals(2, router.activePointerCount("home"))

        assertEquals(RoutingDecision.HANDLED, router.updatePointer(deviceId = 2, pointerId = 0, x = 15f, y = 25f))
        assertEquals(RoutingDecision.HANDLED, router.endPointer(deviceId = 2, pointerId = 0))
        assertEquals(1, router.activePointerCount("home"))

        assertEquals(RoutingDecision.HANDLED, router.endPointer(deviceId = 2, pointerId = 1))
        assertEquals(0, router.activePointerCount("home"))
    }

    @Test
    fun stylusPreservesToolTypePressureAndModifiers() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("linux", displayId = 0, kind = SurfaceKind.LINUX_WINDOW, targetId = "krita")

        val seq =
            router.beginPointer(
                deviceId = 7,
                pointerId = 0,
                toolType = MotionEvent.TOOL_TYPE_STYLUS,
                scopeId = "linux",
                displayId = 0,
                x = 120f,
                y = 240f,
                pressure = 0.65f,
                metaState = KeyEvent.META_CTRL_ON,
            )
        assertEquals(MotionEvent.TOOL_TYPE_STYLUS, seq.toolType)
        assertEquals(0.65f, seq.pressure, 0.001f)
        assertEquals(KeyEvent.META_CTRL_ON, seq.metaState)

        assertEquals(
            RoutingDecision.HANDLED,
            router.updatePointer(deviceId = 7, pointerId = 0, x = 140f, y = 260f, pressure = 0.9f, metaState = KeyEvent.META_CTRL_ON),
        )
        assertEquals(0.9f, seq.pressure, 0.001f)
        assertEquals(RoutingDecision.HANDLED, router.endPointer(deviceId = 7, pointerId = 0))
    }

    @Test
    fun selectedTextAndImeCompositionStayOnNativePath() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.TEXT_FIELD, targetId = "search")

        var guestCalled = false
        val key =
            KeyRouteRequest(
                scopeId = "home",
                displayId = 0,
                deviceId = 1,
                keyCode = KeyEvent.KEYCODE_A,
                action = KeyEvent.ACTION_DOWN,
                imeComposing = true,
            )
        assertEquals(RoutingDecision.PASS_THROUGH, router.routeKey(key, onGuestKey = {
            guestCalled = true
            true
        }))
        assertFalse(guestCalled)
    }

    @Test
    fun gamepadRepeatRoutesToOwningGuestSurface() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("linux", displayId = 0, kind = SurfaceKind.LINUX_WINDOW, targetId = "foot")

        var delivered = 0
        val down =
            KeyRouteRequest(
                scopeId = "linux",
                displayId = 0,
                deviceId = 9,
                keyCode = KeyEvent.KEYCODE_BUTTON_A,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                isGamepadButton = true,
            )
        val repeat = down.copy(repeatCount = 1)
        val up = down.copy(action = KeyEvent.ACTION_UP, repeatCount = 0)

        assertEquals(RoutingDecision.HANDLED, router.routeKey(down, onGuestKey = {
            delivered++
            true
        }))
        assertEquals(RoutingDecision.HANDLED, router.routeKey(repeat, onGuestKey = {
            delivered++
            true
        }))
        assertEquals(RoutingDecision.HANDLED, router.routeKey(up, onGuestKey = {
            delivered++
            true
        }))
        assertEquals(3, delivered)
    }

    @Test
    fun lostKeyboardCancelsHeldSequenceAndStickyModifierWithoutExtraAction() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("linux", displayId = 0, kind = SurfaceKind.LINUX_WINDOW, targetId = "foot")

        val heldKey =
            KeyRouteRequest(
                scopeId = "linux",
                displayId = 0,
                deviceId = 11,
                keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
                action = KeyEvent.ACTION_DOWN,
            )
        assertEquals(RoutingDecision.HANDLED, router.routeKey(heldKey, onGuestKey = { true }))

        router.onDeviceRemoved(deviceId = 11)

        var upDelivered = false
        val lateUp = heldKey.copy(action = KeyEvent.ACTION_UP)
        assertEquals(RoutingDecision.CANCELLED, router.routeKey(lateUp, onGuestKey = {
            upDelivered = true
            true
        }))
        assertFalse(upDelivered)
    }

    @Test
    fun platformReservedKeysAlwaysPassThrough() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("linux", displayId = 0, kind = SurfaceKind.LINUX_WINDOW, targetId = "foot")

        val vol =
            KeyRouteRequest(
                scopeId = "linux",
                displayId = 0,
                deviceId = 1,
                keyCode = KeyEvent.KEYCODE_VOLUME_UP,
                action = KeyEvent.ACTION_DOWN,
            )
        assertEquals(RoutingDecision.PASS_THROUGH, router.routeKey(vol, onGuestKey = { true }))
    }

    @Test
    fun debugTraceIsBoundedAndExcludesKeyContent() {
        val focus = FocusRegistry()
        val router = InputRouter(focus, maxTraceEntries = 4)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME)

        repeat(6) { i ->
            router.routeKey(
                KeyRouteRequest(
                    scopeId = "home",
                    displayId = 0,
                    deviceId = i,
                    keyCode = KeyEvent.KEYCODE_A + i,
                    action = KeyEvent.ACTION_DOWN,
                ),
            )
        }
        val entries = router.traceSnapshot()
        assertEquals(4, entries.size)
        assertEquals(listOf(2, 3, 4, 5), entries.map { it.deviceId })
        assertTrue(entries.all { it.reason == "ui_pass_through" })
    }

    @Test
    fun altSpaceTriggersAltShortcut() {
        val focus = FocusRegistry()
        val router = InputRouter(focus)
        focus.claimWindowFocus("home", displayId = 0, kind = SurfaceKind.HOME)

        var toggled = false
        val altSpace =
            KeyRouteRequest(
                scopeId = "home",
                displayId = 0,
                deviceId = 1,
                keyCode = KeyEvent.KEYCODE_SPACE,
                action = KeyEvent.ACTION_DOWN,
                isAltPressed = true,
            )
        assertEquals(
            RoutingDecision.HANDLED,
            router.routeKey(altSpace, onAltShortcut = { code ->
                if (code == KeyEvent.KEYCODE_SPACE) {
                    toggled = true
                    true
                } else {
                    false
                }
            }),
        )
        assertTrue(toggled)
    }
}
