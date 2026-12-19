package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuestProcessesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val self = 4242
    private val owner = GuestOwner.Run("fix-build")
    private val processes = GuestProcesses()
    private lateinit var fake: FakeProc

    @Before
    fun setUp() {
        fake = FakeProc(tmp.newFolder("proc"))
    }

    private fun snapshot(): GuestSnapshot = processes.snapshot(fake.root, fake::exe, TEST_UID, self)

    private fun registeredProot(
        pid: Int,
        start: Long = 100L,
    ) {
        fake.process(pid, ppid = 1, exe = PROOT_EXE, start = start, comm = "libproot.so")
        processes.register(pid, owner, start)
    }

    @Test
    fun aDaemonizedChildStaysWithItsOwnerMarkedDetached() {
        registeredProot(500)
        fake.process(501, ppid = 500, tracer = 500, comm = "bash", argv = "bash -c run")
        fake.process(502, ppid = 501, tracer = 500, comm = "sleep")
        fake.process(503, ppid = 1, tracer = 500, comm = "daemon")
        val group = snapshot().groups.single() as OwnedGroup
        assertEquals(owner, group.owner)
        assertEquals(listOf(501, 503), group.roots.map { it.process.pid })
        assertEquals(listOf(false, true), group.roots.map { it.detached })
        assertEquals(listOf(502), group.roots.first().children.map { it.process.pid })
    }

    @Test
    fun anUntracedLoaderProcessIsLeftOver() {
        fake.process(600, ppid = 1, exe = LOADER_EXE)
        val group = snapshot().groups.single() as LeftOverGroup
        assertEquals(listOf(600), group.roots.map { it.process.pid })
    }

    @Test
    fun aProotNobodyRegisteredIsAGroupThatIsShown() {
        fake.process(700, ppid = 1, exe = PROOT_EXE, comm = "libproot.so")
        fake.process(701, ppid = 700, tracer = 700, comm = "sh")
        val group = snapshot().groups.single() as UnknownOwnerGroup
        assertEquals(700, group.proot)
        assertEquals(listOf(701), group.roots.map { it.process.pid })
    }

    @Test
    fun theLaunchersOwnPidAndOtherUsersAndForeignTracersAreNotListed() {
        registeredProot(500)
        fake.process(self, ppid = 1, exe = LOADER_EXE)
        fake.process(800, ppid = 1, uid = 2000, exe = LOADER_EXE)
        fake.process(801, ppid = 500, tracer = 500, uid = 2000, comm = "sh")
        fake.process(900, ppid = 1, tracer = 901, comm = "strace")
        fake.process(901, ppid = 1, exe = "/usr/bin/strace")
        assertEquals(listOf(OwnedGroup(owner, 500, emptyList())), snapshot().groups)
    }

    @Test
    fun aPidReusedByAnotherProcessDropsTheRegistration() {
        registeredProot(500, start = 100L)
        fake.process(500, ppid = 1, exe = PROOT_EXE, start = 999L)
        fake.process(501, ppid = 500, tracer = 500, comm = "sh")
        assertTrue(snapshot().groups.single() is UnknownOwnerGroup)
        fake.process(500, ppid = 1, exe = PROOT_EXE, start = 100L)
        assertEquals(500, (snapshot().groups.single() as UnknownOwnerGroup).proot)
    }

    @Test
    fun aCommandLineShowsItsArgumentsWithSpacesAndFallsBackToTheName() {
        fake.process(600, ppid = 1, exe = LOADER_EXE, argv = "sleep 999")
        fake.process(601, ppid = 1, exe = LOADER_EXE, comm = "zombie", argv = null)
        val commands = (snapshot().groups.single() as LeftOverGroup).roots.associate { it.process.pid to it.process.command }
        assertEquals(mapOf(600 to "sleep 999", 601 to "zombie"), commands)
    }
}
