package dev.omalauncher.ui.terminal

import dev.omalauncher.HostNative
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.system.NotifyBubble
import dev.omalauncher.terminal.TerminalHandoff
import dev.omalauncher.terminal.TerminalSession
import dev.omalauncher.terminal.TerminalStatus
import dev.omalauncher.terminal.WhenDone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TerminalWindowsTest {
    private fun terminals(
        handoff: TerminalHandoff? = null,
        onStart: (GuestOwner) -> Unit = {},
    ) =
        TerminalWindows(
            startSession = { owner, command, cols, rows, _, _, onExit, onInput, onSignal ->
                onStart(owner)
                TerminalSession(listOf("/bin/sh", "-c", command ?: "exit 0"), ENV, "/", cols, rows, onExit = onExit, onInput = onInput, onSignal = onSignal)
            },
            faces = FacesByFamily(CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) {
                FacesByFamily.Loaded(TerminalFaces.Fallback, answered = true)
            },
            handoff = handoff,
            post = { action -> action() },
        )

    private fun TerminalWindows.Window.awaitEnded() = await("the window didn't end") { ended }

    private fun await(
        failure: String,
        reached: () -> Boolean,
    ) {
        val until = System.nanoTime() + 10_000_000_000L
        while (!reached()) {
            check(System.nanoTime() < until) { failure }
            Thread.sleep(10)
        }
    }

    private fun TerminalWindows.seen(window: TerminalWindows.Window) = states.value.single { it.window === window }.seen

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

    @Test fun aFailedCommandKeepsItsWindowAndACleanOneClosesIt() {
        val terminals = terminals()
        val failed = terminals.add("exit 3", "job", null, null)
        val clean = terminals.add("exit 0", "job", null, null)
        listOf(failed, clean).forEach { terminals.start(it, 80, 24, 0, 0) }
        await("the windows didn't settle") { failed.kept && clean.ended && terminals[clean.id] == null }
        assertEquals(TerminalStatus.Ended(3), failed.status)
        assertEquals(listOf(failed), terminals.windows.value)
        terminals.close(failed)
        assertEquals(emptyList<TerminalWindows.Window>(), terminals.windows.value)
    }

    @Test fun aCommandWhoseOutputMattersKeepsItsWindowEvenWhenItSucceeds() {
        val terminals = terminals()
        val window = terminals.add("echo out", "job", null, null, WhenDone.KEEP)
        terminals.start(window, 80, 24, 0, 0)
        await("the window wasn't kept") { window.kept }
        assertEquals(TerminalStatus.Ended(0), window.status)
        assertTrue(window.session!!.vt.scrollbar() != null)
    }

    @Test fun aPlainShellClosesWhateverItsCode() {
        val terminals = terminals()
        val window = terminals.add(null, "shell", null, null)
        assertEquals(WhenDone.CLOSE, window.whenDone)
        assertFalse(window.signalsWaiting)
    }

    @Test fun aKeptWindowRunsItsCommandAgain() {
        val terminals = terminals()
        val window = terminals.add("exit 3", "job", null, null)
        terminals.start(window, 80, 24, 0, 0)
        await("the window wasn't kept") { window.kept }
        terminals.restart(window, "exit 4", WhenDone.KEEP_FAILED)
        assertEquals(TerminalStatus.Working, window.status)
        assertFalse(window.ended)
        assertNull(window.session)
        terminals.start(window, 80, 24, 0, 0)
        await("the second run didn't end") { window.status == TerminalStatus.Ended(4) }
    }

    @Test fun anAgentsNotificationSaysItWaitsUntilTheUserTypes() {
        val terminals = terminals()
        val window = terminals.add("printf '\\033]9;approve?\\007'; read line; sleep 5", "agent", AGENTS.first(), null)
        val session = terminals.start(window, 80, 24, 0, 0)
        await("the agent didn't wait") { window.status == TerminalStatus.Waiting("approve?") }
        assertFalse(terminals.seen(window))
        terminals.look(window, true)
        assertTrue(terminals.seen(window))
        assertEquals(TerminalStatus.Waiting("approve?"), window.status)
        session.send("y\n".toByteArray())
        await("typing didn't answer it") { window.status == TerminalStatus.Working }
        terminals.close(window)
    }

    @Test fun aTerminalsOwnRepliesDoNotAnswerForTheUser() {
        val terminals = terminals()
        val window = terminals.add("printf '\\007\\033[6n'; IFS= read -r -t 2 line; sleep 1", "agent", AGENTS.first(), null)
        terminals.start(window, 80, 24, 0, 0)
        await("the agent didn't wait") { window.status == TerminalStatus.Waiting(null) }
        Thread.sleep(300)
        assertEquals(TerminalStatus.Waiting(null), window.status)
        terminals.close(window)
    }

    @Test fun aBellInAnOrdinaryCommandIsNotAQuestion() {
        val terminals = terminals()
        val window = terminals.add("printf '\\007'; exit 3", "job", null, null)
        terminals.start(window, 80, 24, 0, 0)
        window.awaitEnded()
        assertEquals(TerminalStatus.Ended(3), window.status)
    }

    @Test fun aTerminalInABubbleOutlivesItsWindowAndComesBackToANewOne() {
        val terminals = terminals(TerminalHandoff())
        val window = terminals.add("sleep 30", "job", null, null)
        val bubble = NotifyBubble("terminal:1", "job", "omarchy://terminal/1", { error("unused") }, {})
        val first = window.hostGeneration
        assertTrue(terminals.minimize(window, bubble))
        assertFalse(terminals.closeIfHostMatches(window, 0, first))
        val bubbled = window.hostGeneration
        assertFalse(terminals.closeIfHostMatches(window, 0, bubbled))

        terminals.bubbleGone(window)
        assertTrue(window.minimized)
        assertNull(window.bubble)

        assertTrue(terminals.restore(window))
        assertFalse(window.minimized)
        assertFalse(terminals.closeIfHostMatches(window, 0, bubbled))
        assertTrue(terminals.closeIfHostMatches(window, 0, window.hostGeneration))
        assertEquals(emptyList<TerminalWindows.Window>(), terminals.windows.value)
    }

    @Test fun aFinishedTerminalsBubbleDoesNotCloseTheWindowItWasOpenedIn() {
        val terminals = terminals(TerminalHandoff())
        val window = terminals.add("exit 3", "job", null, null)
        terminals.start(window, 80, 24, 0, 0)
        await("the window wasn't kept") { window.kept }
        val before = window.hostGeneration
        assertTrue(terminals.restore(window))
        assertFalse(terminals.closeIfHostMatches(window, 0, before))
        assertTrue(terminals.closeIfHostMatches(window, 0, window.hostGeneration))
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
