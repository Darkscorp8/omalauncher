package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.TaskSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale

class TaskRowsTest {
    private val words =
        object : ScheduleWordsText {
            override fun byHand() = "by hand"

            override fun everyMinutes(count: Int) = "every $count min"

            override fun everyHours(count: Int) = "every $count h"

            override fun daily(time: String) = "every day at $time"

            override fun weekly(
                days: String,
                time: String,
            ) = "on $days at $time"
        }

    private fun read(schedule: TaskSchedule) = scheduleWords(schedule, words, Locale.ENGLISH)

    @Test
    fun aScheduleReadsInWords() {
        assertEquals("by hand", read(TaskSchedule.ByHand))
        assertEquals("every 30 min", read(TaskSchedule.Every(30)))
        assertEquals("every 2 h", read(TaskSchedule.Every(120)))
        assertEquals("every 90 min", read(TaskSchedule.Every(90)))
        assertEquals("every day at 9:00", read(TaskSchedule.Daily(LocalTime.of(9, 0))))
        assertEquals("every day at 18:05", read(TaskSchedule.Daily(LocalTime.of(18, 5))))
        assertEquals("on Mon, Wed, Sat at 18:30", read(TaskSchedule.Weekly(setOf(DayOfWeek.SATURDAY, DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY), LocalTime.of(18, 30))))
        assertEquals("on Sun at 9:00", read(TaskSchedule.Weekly(setOf(DayOfWeek.SUNDAY), LocalTime.of(9, 0))))
    }

    @Test
    fun aScheduleTheEditorCannotShowIsWrittenAsItIs() {
        assertEquals("*/15 * * * *", read(TaskSchedule.Other("*/15 * * * *")))
    }

    private fun spec(
        id: String = "job",
        schedule: String = "0 9 * * *",
        mode: JobMode = JobMode.ASK,
    ) = JobSpec(id = id, title = "Morning", agent = "claude", prompt = "check", schedule = schedule, mode = mode)

    private fun entry(
        spec: JobSpec,
        approved: Boolean = true,
        paused: Boolean = false,
    ) = JobEntry(spec = spec, approved = approved, needsApproval = !approved, paused = paused, nextRunAtMs = null, lastRun = null)

    @Test
    fun aRowShowsRunNowOnlyForAnApprovedTask() {
        val approved = taskRowModel(entry(spec()), lastRun = null)
        assertEquals(listOf(TaskRowAction.RUN_NOW, TaskRowAction.OPEN), approved.actions)
        assertNull(approved.badge)
        assertEquals(TaskSchedule.Daily(LocalTime.of(9, 0)), approved.schedule)
        assertEquals(JobMode.ASK, approved.mode)
        assertEquals("job", approved.jobId)
        assertEquals("Morning", approved.title)

        val waiting = taskRowModel(entry(spec(), approved = false), lastRun = null)
        assertEquals(listOf(TaskRowAction.OPEN), waiting.actions)
        assertEquals(TaskBadge.AWAITING_APPROVAL, waiting.badge)
    }

    @Test
    fun aPausedTaskSaysSoAndKeepsRunNow() {
        val paused = taskRowModel(entry(spec(), paused = true), lastRun = null)
        assertEquals(TaskBadge.PAUSED, paused.badge)
        assertEquals(listOf(TaskRowAction.RUN_NOW, TaskRowAction.OPEN), paused.actions)
    }

    @Test
    fun aRowCarriesTheLastRunOfItsTask() {
        val last = aRun("r2", jobId = "job", startedAtMs = 20)
        assertEquals(last, taskRowModel(entry(spec()), lastRun = last).lastRun)
    }

    @Test
    fun theLatestRunOfEachTaskIsTheOneKept() {
        val runs =
            listOf(
                aRun("a", jobId = "job", startedAtMs = 10),
                aRun("b", jobId = "job", startedAtMs = 30),
                aRun("c", jobId = "job", startedAtMs = 20),
                aRun("d", jobId = "other", startedAtMs = 5),
                aRun("free", jobId = null, startedAtMs = 99),
            )
        val latest = latestRunByJob(runs)
        assertEquals(setOf("job", "other"), latest.keys)
        assertEquals("b", latest.getValue("job").runId)
        assertEquals("d", latest.getValue("other").runId)
    }

    private fun aRun(
        id: String,
        jobId: String?,
        startedAtMs: Long,
    ) = RunRecord(
        runId = id,
        jobId = jobId,
        revision = "r",
        agent = "claude",
        mode = JobMode.ASK,
        status = RunStatus.DONE,
        startedAtMs = startedAtMs,
    )

    @Test
    fun aTaskOffersApprovalRunNowPauseAndDeleteByItsState() {
        assertEquals(listOf(TaskDetailAction.APPROVE, TaskDetailAction.DELETE), taskDetailActions(needsApproval = true, approved = false, paused = false))
        assertEquals(
            listOf(TaskDetailAction.REAPPROVE, TaskDetailAction.RUN_NOW, TaskDetailAction.PAUSE, TaskDetailAction.DELETE),
            taskDetailActions(needsApproval = true, approved = true, paused = false),
        )
        assertEquals(listOf(TaskDetailAction.RUN_NOW, TaskDetailAction.RESUME, TaskDetailAction.DELETE), taskDetailActions(needsApproval = false, approved = true, paused = true))
        assertEquals(listOf(TaskDetailAction.DELETE), taskDetailActions(needsApproval = false, approved = false, paused = false))
    }
}
