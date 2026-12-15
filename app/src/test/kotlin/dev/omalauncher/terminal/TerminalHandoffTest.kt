package dev.omalauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalHandoffTest {
    @Test
    fun keepsBackendsDistinctWithOpaqueIds() {
        val handoff = TerminalHandoff(processToken = "proc42")
        val w = handoff.register(TerminalBackend.WAYLAND, "btop", 10.0, TerminalHost.Tile("omarchy.tile-1"))
        val b = handoff.register(TerminalBackend.BUILT_IN, "Terminal", null, TerminalHost.Window("win-1", 0))

        assertTrue(w.id.startsWith("th-proc42-"))
        assertTrue(b.id.startsWith("th-proc42-"))
        assertNotEquals(w.id, b.id)
        assertEquals(listOf(w), handoff.sessions(TerminalBackend.WAYLAND))
        assertEquals(listOf(b), handoff.sessions(TerminalBackend.BUILT_IN))
    }

    @Test
    fun enforcesOneActiveInputOwnerAcrossSessions() {
        val handoff = TerminalHandoff("p1")
        val s1 = handoff.register(TerminalBackend.WAYLAND, "sh1", null, TerminalHost.Tile("t1"))
        val s2 = handoff.register(TerminalBackend.BUILT_IN, "sh2", null, TerminalHost.Window("w2", 0))

        assertTrue(handoff.claimInput(s1.id, TerminalHost.Tile("t1")))
        assertEquals(s1.id to TerminalHost.Tile("t1"), handoff.activeInput())

        assertTrue(handoff.claimInput(s2.id, TerminalHost.Window("w2", 0)))
        assertEquals(s2.id to TerminalHost.Window("w2", 0), handoff.activeInput())
        assertNull(handoff[s1.id]?.inputOwner)

        assertFalse(handoff.claimInput(s1.id, TerminalHost.Window("wrong", 0)))
        handoff.releaseInput(s2.id, TerminalHost.Window("w2", 0))
        assertNull(handoff.activeInput())
    }

    @Test
    fun expandReturnAndRapidDoubleMove() {
        val handoff = TerminalHandoff("p2")
        val tile = TerminalHost.Tile("omarchy.tile-1")
        val win = TerminalHost.Window("omarchy.tile-1", displayId = 0)
        val s = handoff.register(TerminalBackend.WAYLAND, "htop", 9.0, tile)

        assertTrue(handoff.shouldCloseOnTileStop(s.id))
        assertTrue(handoff.claimInput(s.id, tile))

        val ticket = handoff.beginTransfer(s.id, win)
        assertNotNull(ticket)
        assertNull(handoff.beginTransfer(s.id, TerminalHost.Window("omarchy.tile-1", displayId = 2)))
        assertFalse(handoff.claimInput(s.id, tile))
        assertFalse(handoff.shouldCloseOnTileStop(s.id))

        val expanded = handoff.commitTransfer(ticket!!)
        assertNotNull(expanded)
        assertEquals(win, expanded!!.host)
        assertEquals(2L, expanded.generation)
        assertNull(expanded.inputOwner)
        assertNull(handoff.activeInput())
        assertFalse(handoff.shouldCloseOnTileStop(s.id))
        assertFalse(handoff.shouldCloseOnHostDestroy(s.id, tile, 1L))
        assertTrue(handoff.shouldCloseOnHostDestroy(s.id, win, 2L))

        val backTicket = handoff.beginTransfer(s.id, tile)!!
        val returned = handoff.commitTransfer(backTicket)!!
        assertEquals(tile, returned.host)
        assertEquals(3L, returned.generation)
        assertFalse(handoff.shouldCloseOnHostDestroy(s.id, win, 2L))
        assertTrue(handoff.shouldCloseOnTileStop(s.id))
    }

    @Test
    fun rollbackAndUnavailableDisplayPreserveOriginalHost() {
        val handoff = TerminalHandoff("p3")
        val tile = TerminalHost.Tile("t1")
        val s = handoff.register(TerminalBackend.WAYLAND, "zsh", null, tile)

        assertNull(handoff.beginTransfer(s.id, TerminalHost.Window("t1", 99)) { false })
        assertEquals(tile, handoff[s.id]?.host)

        val ticket = handoff.beginTransfer(s.id, TerminalHost.Window("t1", 2))!!
        val rolledBack = handoff.rollbackTransfer(ticket)!!
        assertEquals(tile, rolledBack.host)
        assertNull(rolledBack.pendingDestination)
        assertEquals(1L, rolledBack.generation)
    }

    @Test
    fun displayRemovalOriginDetachmentAndLinuxStop() {
        val handoff = TerminalHandoff("p4")
        val tile1 = TerminalHost.Tile("t1")
        val ext1 = TerminalHost.Window("t1", displayId = 2)
        val s1 = handoff.register(TerminalBackend.WAYLAND, "vim", null, tile1)
        handoff.commitTransfer(handoff.beginTransfer(s1.id, ext1)!!)

        val tile2 = TerminalHost.Tile("t2")
        val ext2 = TerminalHost.Window("t2", displayId = 2)
        val s2 = handoff.register(TerminalBackend.WAYLAND, "top", null, tile2)
        handoff.commitTransfer(handoff.beginTransfer(s2.id, ext2)!!)
        handoff.detachOrigin(s2.id)

        val s3 = handoff.register(TerminalBackend.BUILT_IN, "bash", null, TerminalHost.Window("w3", displayId = 2))

        val moves = handoff.onDisplayRemoved(displayId = 2, fallbackDisplayId = 0)
        assertEquals(3, moves.size)
        assertEquals(tile1, moves.first { it.first.id == s1.id }.second)
        assertEquals(TerminalHost.Window("t2", displayId = 0), moves.first { it.first.id == s2.id }.second)
        assertEquals(TerminalHost.Window("w3", displayId = 0), moves.first { it.first.id == s3.id }.second)

        assertFalse(handoff.markExited(s1.id, expectedGeneration = 1L))
        assertTrue(handoff.markExited(s1.id, expectedGeneration = 2L))
        assertFalse(handoff[s1.id]!!.alive)
        assertNull(handoff.beginTransfer(s1.id, tile1))

        handoff.onLinuxStopped()
        assertTrue(handoff.sessions().isEmpty())
        assertNull(handoff.activeInput())
    }
}
