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

    @Test
    fun builtInTerminalCanTransferBetweenWindowAndTile() {
        val handoff = TerminalHandoff("p5")
        val win = TerminalHost.Window("win-1", displayId = 0)
        val tile = TerminalHost.Tile("omarchy.tile-9")
        val s = handoff.register(TerminalBackend.BUILT_IN, "zsh", null, win)

        val toTile = handoff.beginTransfer(s.id, tile)
        assertNotNull(toTile)
        val onTile = handoff.commitTransfer(toTile!!)
        assertEquals(tile, onTile?.host)

        val toWin = handoff.beginTransfer(s.id, win)
        assertNotNull(toWin)
        val backInWin = handoff.commitTransfer(toWin!!)
        assertEquals(win, backInWin?.host)
    }

    @Test
    fun builtInTransferFailureDoubleTapAndStaleHostDestroy() {
        val handoff = TerminalHandoff("p6")
        val win0 = TerminalHost.Window("win-1", displayId = 0)
        val tile = TerminalHost.Tile("built-in-win-1")
        val s = handoff.register(TerminalBackend.BUILT_IN, "bash", null, win0)

        assertTrue(handoff.claimInput(s.id, win0))
        assertNull(handoff.beginTransfer(s.id, tile) { false })
        assertEquals(win0, handoff[s.id]?.host)
        assertEquals(s.id to win0, handoff.activeInput())

        val ticket = handoff.beginTransfer(s.id, tile)!!
        assertNull(handoff.beginTransfer(s.id, TerminalHost.Window("win-1", displayId = 2)))
        val rolledBack = handoff.rollbackTransfer(ticket)!!
        assertEquals(win0, rolledBack.host)
        assertTrue(rolledBack.alive)

        val t2 = handoff.beginTransfer(s.id, tile)!!
        val onTile = handoff.commitTransfer(t2)!!
        assertEquals(tile, onTile.host)
        assertEquals(2L, onTile.generation)
        assertFalse(handoff.shouldCloseOnHostDestroy(s.id, win0, hostGeneration = 1L))
        assertTrue(handoff.claimInput(s.id, tile))
        assertEquals(s.id to tile, handoff.activeInput())
        assertTrue(handoff[s.id]!!.alive)
        assertTrue(handoff[s.id]!!.hasTransferred)
    }

    @Test
    fun bothAttachmentOrdersAndStaleGenerationRejection() {
        val handoff = TerminalHandoff("p7")
        val win0 = TerminalHost.Window("win-1", displayId = 0)
        val tile = TerminalHost.Tile("built-in-win-1")
        val s = handoff.register(TerminalBackend.BUILT_IN, "zsh", null, win0)

        val ticket = handoff.beginTransfer(s.id, tile)!!
        assertTrue(handoff.shouldCloseOnHostDestroy(s.id, win0, hostGeneration = 1L).not())
        assertNull(handoff.commitTransfer(ticket.copy(expectedGeneration = 99L)))
        assertEquals(win0, handoff[s.id]?.host)

        val committed = handoff.commitTransfer(ticket)!!
        assertEquals(tile, committed.host)
        assertEquals(2L, committed.generation)
        assertFalse(handoff.shouldCloseOnHostDestroy(s.id, win0, hostGeneration = 1L))
        assertTrue(handoff.shouldCloseOnHostDestroy(s.id, tile, hostGeneration = 2L))
    }

    @Test fun review_oldCommitCannotAcceptRetryToSameTile() {
        val h = TerminalHandoff("retry")
        val source = TerminalHost.Window("w")
        val tile = TerminalHost.Tile("t")
        val s = h.register(TerminalBackend.BUILT_IN, "zsh", null, source)
        val old = h.beginTransfer(s.id, tile)!!
        h.rollbackTransfer(old)
        val retry = h.beginTransfer(s.id, tile)!!
        assertNull("A stale acknowledgment committed the retry", h.commitTransfer(old))
        assertEquals(source, h[s.id]?.host)
        assertEquals(tile, h.commitTransfer(retry)?.host)
    }

    @Test fun review_oldRollbackCannotCancelRetryToSameWindow() {
        val h = TerminalHandoff("retry")
        val tile = TerminalHost.Tile("t")
        val dest = TerminalHost.Window("w", 2)
        val s = h.register(TerminalBackend.BUILT_IN, "zsh", null, tile)
        val old = h.beginTransfer(s.id, dest)!!
        h.rollbackTransfer(old)
        val retry = h.beginTransfer(s.id, dest)!!
        h.rollbackTransfer(old)
        assertEquals("Old release cancelled a newer request", dest, h[s.id]?.pendingDestination)
        assertEquals(dest, h.commitTransfer(retry)?.host)
    }
}
