package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.util.Random

class JobStoreSelectionTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private fun store() = JobStore(
        jobsDir = File(tmp.root, "jobs"),
        runsDir = File(tmp.root, "runs"),
        stateFile = File(tmp.root, "state.json"),
        clock = { 1_700_000_000_000L },
        zone = { ZoneId.of("UTC") },
    )

    private fun assertSelection(store: JobStore) {
        for (entry in store.currentEntries()) {
            assertEquals(store.listRuns(entry.spec.id).firstOrNull(), entry.lastRun)
            assertEquals(entry, store.find(entry.spec.id))
        }
        for (project in listOf("p0", "p1", "p2", "absent")) {
            for (agent in listOf("claude", "codex", "absent")) {
                val oracle = store.listAllRuns(project)
                    .firstOrNull { it.agent == agent && !it.sessionId.isNullOrBlank() }?.sessionId
                assertEquals(oracle, store.latestSessionId(project, agent))
            }
        }
    }

    @Test
    fun equalExtremeTimestampsKeepFirstInsertionAndSkipBlankSessions() {
        val store = store()
        store.saveFromUi(JobSpec(id = "j0", title = "Job", agent = "claude", prompt = "test"), "claude", JobMode.ASK)
        val first = RunRecord("first", "j0", "rev", "claude", JobMode.ASK, RunStatus.RUNNING, Long.MIN_VALUE, projectId = "p0", sessionId = "s1")
        val second = first.copy(runId = "second", sessionId = "s2")
        store.saveRun(first)
        store.saveRun(second)
        assertEquals("first", store.find("j0")?.lastRun?.runId)
        assertEquals("s1", store.latestSessionId("p0", "claude"))
        store.saveRun(first.copy(sessionId = " "))
        assertEquals("first", store.find("j0")?.lastRun?.runId)
        assertEquals("s2", store.latestSessionId("p0", "claude"))
        store.saveRun(second.copy(startedAtMs = Long.MAX_VALUE))
        assertEquals("second", store.find("j0")?.lastRun?.runId)
        assertSelection(store)
    }

    @Test
    fun newestSelectionsMatchSortedListsThroughEditsRemovalsAndReload() {
        var store = store()
        for (i in 0..3) {
            store.saveFromUi(
                JobSpec(id = "j$i", title = "Job $i", agent = "claude", prompt = "test", schedule = "@every 1h"),
                "claude", JobMode.ASK,
            )
        }
        val random = Random(732L)
        val records = LinkedHashMap<String, RunRecord>()
        val sessions = listOf(null, "", " ", "s0", "s1", "s2")
        val times = longArrayOf(Long.MIN_VALUE, Long.MIN_VALUE + 1, -100L, 0L, 1L, 1L, Long.MAX_VALUE)
        assertSelection(store)
        repeat(180) { step ->
            val key = "r${random.nextInt(80)}"
            val old = records[key]
            if (old != null && random.nextInt(5) == 0) {
                store.deleteRun(old.jobId, key)
                records.remove(key)
            } else {
                val group = if (old != null) old.jobId else if (random.nextInt(5) == 0) null else "j${random.nextInt(4)}"
                val updated = RunRecord(
                    runId = key, jobId = group, revision = "rev", agent = if (random.nextBoolean()) "claude" else "codex",
                    mode = JobMode.ASK, status = RunStatus.RUNNING, startedAtMs = times[random.nextInt(times.size)],
                    sessionId = sessions[random.nextInt(sessions.size)], projectId = "p${random.nextInt(3)}",
                    summary = "step $step",
                )
                store.saveRun(updated)
                records[key] = updated
            }
            assertSelection(store)
            if (step % 30 == 29) {
                store = store()
                assertSelection(store)
            }
        }
    }
}
