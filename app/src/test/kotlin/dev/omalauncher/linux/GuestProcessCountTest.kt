package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

internal fun oldGuestCount(snapshot: GuestSnapshot): Int {
    fun count(node: GuestNode): Int = 1 + node.children.sumOf { count(it) }
    return snapshot.groups.sumOf { group -> group.roots.sumOf { count(it) } }
}

class GuestProcessCountTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun countOnlyDoesNotReadArgvAndKeepsTheSameForestMembership() {
        val fake = FakeProc(tmp.newFolder("proc"))
        val self = 4242
        var fullArgvReads = 0
        var countArgvReads = 0
        val full = GuestProcesses { dir -> fullArgvReads++; ProcFs.argv(dir) }
        val counts = GuestProcesses { dir -> countArgvReads++; ProcFs.argv(dir) }
        val owner = GuestOwner.Run("job")
        fake.process(100, ppid = 1, exe = PROOT_EXE, start = 10L)
        for (processes in listOf(full, counts)) processes.register(100, owner, 10L)
        fake.process(101, ppid = 100, tracer = 100, argv = "a")
        fake.process(102, ppid = 101, tracer = 100, argv = null)
        fake.process(103, ppid = 1, tracer = 100, argv = "")
        fake.process(104, ppid = 105, tracer = 100)
        fake.process(105, ppid = 104, tracer = 100)
        fake.process(106, ppid = 1, tracer = 100, uid = TEST_UID + 1)
        fake.process(107, ppid = 100, tracer = 100)
        File(fake.root, "107/stat").delete()
        fake.process(200, ppid = 1, exe = PROOT_EXE)
        fake.process(201, ppid = 200, tracer = 200)
        fake.process(300, ppid = 1, exe = LOADER_EXE)
        fake.process(self, ppid = 1, exe = LOADER_EXE)
        fake.process(400, ppid = 1, exe = "/system/bin/not-proot")
        fake.process(401, ppid = 400, tracer = 400)
        fake.process(500, ppid = 1, exe = PROOT_EXE)
        fake.process(501, ppid = 500, tracer = 500)
        File(fake.root, "500/stat").delete()

        fun compare(expected: Int? = null) {
            val snapshot = full.snapshot(fake.root, fake::exe, TEST_UID, self)
            val old = oldGuestCount(snapshot)
            assertEquals(old, counts.count(fake.root, fake::exe, TEST_UID, self))
            if (expected != null) assertEquals(expected, old)
            assertEquals(0, countArgvReads)
        }
        compare(5)
        assertTrue(fullArgvReads > 5)
        assertEquals(GuestRef(100, 10L), counts.groupRef(owner, fake.root))
        fake.process(100, ppid = 1, exe = "/system/bin/reused", start = 11L)
        compare(2)
        assertEquals(null, counts.groupRef(owner, fake.root))
    }

    @Test
    fun randomizedOwnershipAndDetachedForestsMatchFullSnapshots() {
        val random = Random(1463L)
        repeat(30) { sample ->
            val fake = FakeProc(tmp.newFolder("proc$sample"))
            val full = GuestProcesses()
            var countReads = 0
            val counts = GuestProcesses { dir -> countReads++; ProcFs.argv(dir) }
            for (tracer in listOf(100, 200, 300)) {
                fake.process(tracer, ppid = 1, exe = if (tracer == 300) "/system/bin/other" else PROOT_EXE, start = 10L)
            }
            full.register(100, GuestOwner.Run("a"), 10L)
            counts.register(100, GuestOwner.Run("a"), 10L)
            for (pid in 1..80) {
                val tracer = listOf(0, 100, 200, 300, 400)[random.nextInt(5)]
                val parent = if (random.nextBoolean()) tracer else random.nextInt(83)
                val uid = if (random.nextInt(5) == 0) TEST_UID + 1 else TEST_UID
                val exe = if (random.nextBoolean()) LOADER_EXE else "/system/bin/other"
                fake.process(pid, ppid = parent, tracer = tracer, uid = uid, exe = exe, argv = if (random.nextBoolean()) null else "cmd $pid")
                if (random.nextInt(20) == 0) File(fake.root, "$pid/stat").delete()
            }
            for (self in listOf(0, 20, 100)) {
                val expected = oldGuestCount(full.snapshot(fake.root, fake::exe, TEST_UID, self))
                assertEquals("sample $sample self $self", expected, counts.count(fake.root, fake::exe, TEST_UID, self))
            }
            assertEquals(0, countReads)
        }
    }
}
