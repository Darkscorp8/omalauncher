package dev.omalauncher.ui

import dev.omalauncher.system.FocusRegistry
import dev.omalauncher.system.SurfaceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusOwnershipTest {
    @Test
    fun delayedCallbackFromOldViewIsIgnoredAfterSecondSurfaceOpens() {
        val registry = FocusRegistry()
        val scope = registry.scope("home", displayId = 0)
        scope.rootFocused = true

        var tileFocused = false
        scope.recordTarget("tile-1", SurfaceKind.HOME, isEligible = { true }, requestFocus = {
            tileFocused = true
            true
        })

        val firstOverlay = scope.pushOverlay(SurfaceKind.OVERLAY, traps = true, enters = true) { false }
        val restore = scope.popOverlay(firstOverlay, restoreNow = true)!!

        scope.pushOverlay(SurfaceKind.PANEL, traps = true, enters = true) { false }

        assertFalse(scope.restoreOverlay(restore))
        assertFalse(tileFocused)
    }

    @Test
    fun closingOverlayRestoresPreviousEligibleTargetOrFallsBack() {
        val registry = FocusRegistry()
        val scope = registry.scope("home", displayId = 0)
        scope.rootFocused = true

        var eligible = true
        var restored = 0
        scope.recordTarget("tile-1", SurfaceKind.HOME, isEligible = { eligible }, requestFocus = {
            restored++
            true
        })

        val overlay = scope.pushOverlay(SurfaceKind.OVERLAY, traps = true, enters = true) { false }
        val restore = scope.popOverlay(overlay, restoreNow = true)!!
        assertTrue(scope.restoreOverlay(restore))
        assertEquals(1, restored)

        var underEntered = 0
        scope.pushOverlay(SurfaceKind.DRAWER, traps = true, enters = true) {
            underEntered++
            true
        }
        val nested = scope.pushOverlay(SurfaceKind.OVERLAY, traps = true, enters = true) { false }
        eligible = false
        val nestedRestore = scope.popOverlay(nested, restoreNow = true)!!
        assertTrue(scope.restoreOverlay(nestedRestore))
        assertEquals(1, restored)
        assertEquals(1, underEntered)
    }

    @Test
    fun survivingTargetKeepsGeneration() {
        val registry = FocusRegistry()
        val scope = registry.scope("home", displayId = 0)
        val target = Any()

        val firstGen = scope.recordTarget(target, SurfaceKind.TEXT_FIELD)
        val secondGen = scope.recordTarget(target, SurfaceKind.TEXT_FIELD)

        assertEquals(firstGen, secondGen)
        assertEquals(SurfaceKind.TEXT_FIELD, scope.activeTarget?.kind)
    }

    @Test
    fun stalePassCallbackIsIgnoredAfterGenerationAdvances() {
        val registry = FocusRegistry()
        val scope = registry.scope("home", displayId = 0)
        val passGen = scope.beginPass(100L)
        scope.droppedAt = 100L

        scope.pushOverlay(SurfaceKind.OVERLAY, traps = true, enters = true) { false }

        var fallbackRequested = false
        scope.finishPass(100L, passGen, isKeyboard = true) {
            fallbackRequested = true
            true
        }
        assertFalse(fallbackRequested)
        assertFalse(scope.waitingPass)

        val waitGen = scope.nextGeneration()
        scope.waitingPass = true
        scope.nextGeneration()
        var took = false
        assertFalse(scope.consumeWaitingPass(waitGen) {
            took = true
            true
        })
        assertFalse(took)
    }

    @Test
    fun staleActivityCannotClearAnotherWindowsOwner() {
        val registry = FocusRegistry()
        val home = Any()
        val linux = Any()

        registry.claimWindowFocus(linux, displayId = 1, kind = SurfaceKind.LINUX_WINDOW, targetId = "win-1")
        registry.claimWaylandFocus(linux, displayId = 1, targetId = "win-1")
        registry.claimKeyboard(linux)

        registry.releaseWindowFocus(home)
        assertEquals(linux, registry.platformOwner)
        assertFalse(registry.canClearWaylandFocus(home))
        assertFalse(registry.releaseWaylandFocus(home))
        assertFalse(registry.releaseKeyboard(home))
        assertEquals(linux, registry.waylandOwner)
        assertEquals(linux, registry.keyboardOwner)

        registry.releaseWindowFocus(linux)
        assertTrue(registry.releaseWaylandFocus(home))
        assertTrue(registry.releaseKeyboard(home))
        assertNull(registry.waylandOwner)
        assertNull(registry.keyboardOwner)
    }

    @Test
    fun detachDisplayAndHandoffPreserveOtherDisplays() {
        val registry = FocusRegistry()
        val main = Any()
        val ext = Any()

        registry.claimWindowFocus(main, displayId = 0, kind = SurfaceKind.HOME, targetId = "home")
        registry.claimWindowFocus(ext, displayId = 1, kind = SurfaceKind.TERMINAL_WINDOW, targetId = "term-1")

        assertEquals(SurfaceKind.HOME, registry.activeSurface(0)?.kind)
        assertEquals(SurfaceKind.TERMINAL_WINDOW, registry.activeSurface(1)?.kind)
        assertEquals(2, registry.captureState().size)

        registry.handoff(main, ext, toDisplayId = 1, kind = SurfaceKind.TERMINAL_WINDOW, targetId = "term-1")
        registry.detachDisplay(1)

        assertNull(registry.activeSurface(1))
        assertEquals(SurfaceKind.HOME, registry.activeSurface(0)?.kind)
    }
}
