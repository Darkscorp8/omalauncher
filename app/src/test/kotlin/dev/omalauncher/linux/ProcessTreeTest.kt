package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProcessTreeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun status(tracer: Int) = ProcStatus(uid = TEST_UID, tracerPid = tracer, rssKb = null)

    @Test
    fun aGuestProcessWithoutATracerIsLeftOver() {
        assertTrue(untracedGuest(LOADER_EXE, status(0)))
    }

    @Test
    fun aGuestProcessItsProotStillTracesIsKept() {
        assertFalse(untracedGuest(LOADER_EXE, status(20550)))
    }

    @Test
    fun processesOutsideTheGuestAreKept() {
        assertFalse(untracedGuest(PROOT_EXE, status(0)))
        assertFalse(untracedGuest("/system/bin/app_process64", status(0)))
    }

    @Test
    fun anUnreadableProcessIsKept() {
        assertFalse(untracedGuest(null, status(0)))
        assertFalse(untracedGuest(LOADER_EXE, null))
        assertFalse(untracedGuest(LOADER_EXE, ProcStatus(uid = TEST_UID, tracerPid = null, rssKb = null)))
    }

    @Test
    fun theDescendantsAreTheTreeBelowTheRootByParentPidAndTheProcessesItTraces() {
        val fake = FakeProc(tmp.newFolder("proc"))
        fake.process(10, ppid = 1)
        fake.process(11, ppid = 10)
        fake.process(12, ppid = 11)
        fake.process(13, ppid = 1, tracer = 10)
        fake.process(20, ppid = 1)
        assertEquals(listOf(11, 12, 13), descendants(10, fake.root).sorted())
    }

    @Test
    fun killUntracedGuestsKillsOnlyTheLeftOverGuests() {
        val fake = FakeProc(tmp.newFolder("proc"))
        fake.process(30, ppid = 1, exe = LOADER_EXE)
        fake.process(31, ppid = 1, tracer = 20550, exe = LOADER_EXE)
        fake.process(32, ppid = 1, exe = "/system/bin/sh")
        val killed = ArrayList<Int>()
        killUntracedGuests(fake.root, fake::exe) { killed += it }
        assertEquals(listOf(30), killed)
    }
}
