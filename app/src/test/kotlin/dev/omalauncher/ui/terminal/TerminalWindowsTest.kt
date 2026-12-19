package dev.omalauncher.ui.terminal

import dev.omalauncher.HostNative
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.terminal.TerminalSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TerminalWindowsTest {
    private fun terminals(onStart: (GuestOwner) -> Unit = {}) =
        TerminalWindows(
            startSession = { owner, command, cols, rows, _, _, onExit, _ ->
                onStart(owner)
                TerminalSession(listOf("/bin/sh", "-c", command ?: "exit 0"), ENV, "/", cols, rows, onExit = onExit)
            },
            faces = FacesByFamily(CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) {
                FacesByFamily.Loaded(TerminalFaces.Fallback, answered = true)
            },
            post = { action -> action() },
        )

    private fun TerminalWindows.Window.awaitEnded() {
        val until = System.nanoTime() + 10_000_000_000L
        while (!ended) {
            check(System.nanoTime() < until) { "the window didn't end" }
            Thread.sleep(10)
        }
    }

    @Test fun aProgramThatEndsWithExitZeroReportsZero() {
        val terminals = terminals()
        val window = terminals.add("exit 0", "job", null, null)
        val notified = CountDownLatch(1)
        val codes = CopyOnWriteArrayList<Int?>()
        window.onGone = { codes += it; notified.countDown() }
        terminals.start(window, 80, 24, 0, 0)
        assertTrue(notified.await(10, TimeUnit.SECONDS))
        assertEquals(listOf<Int?>(0), codes)
        assertTrue(window.ended)
    }

    @Test fun closingLeavesTheRunOpenUntilItsProgramIsGoneAndThenReportsNoCode() {
        val terminals = terminals()
        val window = terminals.add("trap '' HUP; sleep 1", "job", null, null)
        val codes = CopyOnWriteArrayList<Int?>()
        window.onGone = { codes += it }
        terminals.start(window, 80, 24, 0, 0)
        terminals.close(window)
        assertTrue(codes.isEmpty())
        window.awaitEnded()
        assertEquals(listOf<Int?>(null), codes)
        terminals.close(window)
        assertEquals(listOf<Int?>(null), codes)
    }

    @Test fun aWindowClosedWhileItsProgramExitsOnTheHangUpReportsNoCode() {
        val terminals = terminals()
        val window = terminals.add("trap 'exit 3' HUP; read line", "job", null, null)
        val codes = CopyOnWriteArrayList<Int?>()
        window.onGone = { codes += it }
        terminals.start(window, 80, 24, 0, 0)
        terminals.close(window)
        window.awaitEnded()
        assertEquals(listOf<Int?>(null), codes)
    }

    @Test fun aWindowClosedBeforeItsSessionStartedEndsItsRunNow() {
        val terminals = terminals()
        val window = terminals.add("exit 0", "job", null, null)
        val codes = CopyOnWriteArrayList<Int?>()
        window.onGone = { codes += it }
        terminals.close(window)
        assertEquals(listOf<Int?>(null), codes)
    }

    @Test fun aWindowsSessionIsStartedWithThatWindowAsItsTerminalOwner() {
        val owners = CopyOnWriteArrayList<GuestOwner>()
        val terminals = terminals { owners += it }
        val window = terminals.add("exit 0", "job", null, null)
        terminals.start(window, 80, 24, 0, 0)
        window.awaitEnded()
        assertEquals(listOf<GuestOwner>(GuestOwner.Terminal(window.id)), owners.toList())
    }

    @Test fun theRunOfAWindowStaysWithItAfterItEnds() {
        val terminals = terminals()
        val window = terminals.add("exit 0", "job", null, null)
        assertNull(window.runId)
        window.runId = "run-1"
        terminals.start(window, 80, 24, 0, 0)
        window.awaitEnded()
        assertEquals("run-1", window.runId)
    }

    @Test fun theOpenWindowsAreObservableAsTheyOpenAndClose() {
        val terminals = terminals()
        assertEquals(emptyList<TerminalWindows.Window>(), terminals.windows.value)
        val first = terminals.add("sleep 30", "first", null, null)
        val second = terminals.add("exit 0", "second", null, null)
        assertEquals(listOf(first, second), terminals.windows.value)
        terminals.close(first)
        assertEquals(listOf(second), terminals.windows.value)
        val gone = CountDownLatch(1)
        second.onGone = { gone.countDown() }
        terminals.start(second, 80, 24, 0, 0)
        assertTrue(gone.await(10, TimeUnit.SECONDS))
        assertEquals(emptyList<TerminalWindows.Window>(), terminals.windows.value)
    }

    @Test fun aWindowsSessionIsFreedWhenItEndsEvenIfItHasAnOnEnd() {
        val terminals = terminals()
        val window = terminals.add("exit 0", "job", null, null)
        val ended = CountDownLatch(1)
        window.onEnd = { ended.countDown() }
        terminals.start(window, 80, 24, 0, 0)
        assertTrue(ended.await(10, TimeUnit.SECONDS))
        assertNull(window.session!!.vt.scrollbar())
    }

    @Test fun aWindowsSessionIsFreedOnceWhenItsHostClosesAfterItEnded() {
        val terminals = terminals()
        val window = terminals.add("exit 0", "job", null, null)
        val ended = CountDownLatch(1)
        window.onEnd = { ended.countDown() }
        terminals.start(window, 80, 24, 0, 0)
        assertTrue(ended.await(10, TimeUnit.SECONDS))
        terminals.close(window)
        assertNull(window.session!!.vt.scrollbar())
    }

    companion object {
        private val ENV = listOf("PATH=/usr/bin:/bin", "TERM=xterm-256color", "LANG=C.UTF-8")

        @BeforeClass
        @JvmStatic
        fun build() {
            HostNative.load("pty.c")
            HostNative.load("vt.c", extra = HostNative.ghosttyVt())
        }
    }
}
