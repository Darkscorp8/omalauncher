package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunToShowTest {
    private val runs =
        listOf("run-3", "run-2", "run-1").map { id ->
            RunRecord(
                runId = id,
                jobId = "job",
                revision = "rev",
                agent = "claude",
                mode = JobMode.READ_ONLY,
                status = RunStatus.DONE,
                startedAtMs = 0L,
            )
        }

    @Test
    fun aGivenRunIdShowsThatRun() {
        assertEquals("run-1", runToShow(runs, "run-1")?.runId)
    }

    @Test
    fun noRunIdShowsTheLatestRun() {
        assertEquals("run-3", runToShow(runs, null)?.runId)
    }

    @Test
    fun aRunIdThatIsGoneShowsTheLatestRun() {
        assertEquals("run-3", runToShow(runs, "erased")?.runId)
    }

    @Test
    fun noRunsShowsNothing() {
        assertNull(runToShow(emptyList(), "run-1"))
        assertNull(runToShow(emptyList(), null))
    }
}
