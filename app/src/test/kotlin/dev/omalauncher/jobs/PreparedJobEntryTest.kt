package dev.omalauncher.jobs

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneId

class PreparedJobEntryTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    @Test
    fun reloadFindAndApprovalFollowExactlyEditedTextAndCurrentClockZone() {
        val jobs = File(tmp.root, "jobs")
        val runs = File(tmp.root, "runs")
        val state = File(tmp.root, "state")
        var now = Instant.parse("2026-03-08T05:59:00Z").toEpochMilli()
        var zone = ZoneId.of("America/New_York")
        val store = JobStore(jobs, runs, state, { now }, { zone })
        val schedules = listOf("", "0 3 * * *", "0 1 * * *", "@every 37m", "once(2026-10-15T00:00:00Z)", "7 8 * * MON-FRI")
        schedules.forEachIndexed { i, schedule ->
            store.saveFromUi(JobSpec(id = "j$i", title = "Job $i", prompt = "abc", schedule = schedule, paused = i == 2), "claude", JobMode.ASK)
        }
        store.saveFromGuest(JobSpec(id = "guest", title = "Guest", prompt = "abc", schedule = "@daily"))
        fun checkEntries() {
            val entries = store.currentEntries()
            assertEquals(entries, store.entries.value.map { old ->
                val spec = old.spec
                val approved = store.approvalRecord(spec.id)?.digest == JobToml.digest(spec)
                val paused = spec.paused || !approved
                old.copy(
                    approved = approved,
                    needsApproval = !approved || store.approvalRecord(spec.id)?.spec == null,
                    paused = paused,
                    nextRunAtMs = if (paused) null else Schedule.next(Schedule.parse(spec.schedule).getOrThrow(), now, zone),
                    lastRun = store.listRuns(spec.id).firstOrNull(),
                )
            })
            entries.forEach { entry ->
                assertEquals(entry, store.find(entry.spec.id))
                assertEquals(entry.approved, store.approvalFor(entry.spec.id) != null)
            }
            assertNull(store.find("absent"))
        }
        checkEntries()
        for (i in 0..40) {
            now += 91L * 60_000
            zone = if (i % 2 == 0) ZoneId.of("Europe/Berlin") else ZoneId.of("America/New_York")
            checkEntries()
        }
        val file = File(jobs, "j1.toml")
        val original = file.readText()
        val stamp = file.lastModified()
        file.writeText(original.replace("abc", "xyz"))
        assertTrue(file.setLastModified(stamp))
        store.reload()
        assertFalse(store.find("j1")!!.approved)
        assertNull(store.approvalFor("j1"))
        checkEntries()
        file.writeText(original.replace("0 3 * * *", "x 3 * * *"))
        store.reload()
        assertNull(store.find("j1"))
        assertTrue(store.errors().containsKey("j1"))
        assertTrue(File(jobs, ".errors/j1.txt").exists())
        file.writeText(original)
        store.reload()
        assertTrue(store.find("j1")!!.approved)
        assertFalse(File(jobs, ".errors/j1.txt").exists())
        checkEntries()
        file.delete()
        store.reload()
        assertNull(store.find("j1"))
        checkEntries()
    }

    @Test
    fun extremeInjectedClocksPreserveFullProjectionFailureForLookup() {
        var now = 1_700_000_000_000L
        val store = JobStore(File(tmp.root, "jobs"), File(tmp.root, "runs"), File(tmp.root, "state"), { now }, { ZoneId.of("UTC") })
        store.saveFromUi(JobSpec(id = "manual", title = "Manual", prompt = "abc"), "claude", JobMode.ASK)
        store.saveFromUi(JobSpec(id = "cron", title = "Cron", prompt = "abc", schedule = "0 0 1 1 *"), "claude", JobMode.ASK)
        for (edge in listOf(Long.MIN_VALUE, Long.MIN_VALUE + 60_000, Long.MAX_VALUE - 60_000, Long.MAX_VALUE)) {
            now = edge
            for (id in listOf("manual", "cron", "absent")) {
                val full = runCatching { store.currentEntries().firstOrNull { it.spec.id == id } }
                val direct = runCatching { store.find(id) }
                assertEquals(full.isSuccess, direct.isSuccess)
                if (full.isSuccess) {
                    assertEquals(full.getOrNull(), direct.getOrNull())
                } else {
                    assertEquals(full.exceptionOrNull()!!.javaClass, direct.exceptionOrNull()!!.javaClass)
                    assertEquals(full.exceptionOrNull()!!.message, direct.exceptionOrNull()!!.message)
                }
            }
        }
    }
}
