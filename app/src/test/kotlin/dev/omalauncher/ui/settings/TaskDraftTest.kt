package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.MissedPolicy
import dev.omalauncher.jobs.NotifyPolicy
import dev.omalauncher.jobs.TaskSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class TaskDraftTest {
    private val nine: LocalTime = LocalTime.of(9, 0)

    private fun draft(
        prompt: String = "check the build",
        agent: String? = "claude",
        project: String? = null,
        folder: String = "/root/work",
        schedule: TaskSchedule = TaskSchedule.ByHand,
        timeout: String = "30",
    ) = TaskDraft(
        title = "",
        agentBin = agent,
        prompt = prompt,
        projectId = project,
        folder = folder,
        schedule = scheduleDraftOf(schedule),
        mode = JobMode.READ_ONLY,
        timeout = timeout,
        onMissed = MissedPolicy.RUN_ONCE,
        notify = NotifyPolicy.ALWAYS,
        resume = false,
        exact = false,
    )

    private fun check(
        draft: TaskDraft,
        paused: Boolean = false,
        projects: Set<String> = emptySet(),
        installed: Set<String> = setOf("claude"),
    ) = draft.toSpec(
        id = "task-1",
        paused = paused,
        projectExists = { it in projects },
        agentInstalled = { it in installed },
    )

    private fun errorOf(check: DraftCheck<JobSpec>): TaskDraftError? = (check as? DraftCheck.Invalid)?.error

    @Test
    fun anUneditedDraftFollowsTheTaskChangedElsewhereAndAnEditedOneSaysItChanged() {
        val stored = draft(prompt = "check the build")
        val changed = draft(prompt = "check the tests")
        val followed = TaskEdit.of(stored).follow(changed)
        assertEquals(changed, followed.draft)
        assertFalse(followed.changedElsewhere(changed))

        val edited = TaskEdit.of(stored).edit(draft(prompt = "my words"))
        val kept = edited.follow(changed)
        assertEquals("my words", kept.draft.prompt)
        assertTrue(kept.changedElsewhere(changed))
        assertFalse(kept.changedElsewhere(stored))
    }

    @Test
    fun everyScheduleFormTheEditorShowsComesBackUnchanged() {
        val shown =
            listOf(
                TaskSchedule.ByHand,
                TaskSchedule.Every(1),
                TaskSchedule.Every(30),
                TaskSchedule.Every(120),
                TaskSchedule.Every(1440),
                TaskSchedule.Daily(LocalTime.MIDNIGHT),
                TaskSchedule.Daily(LocalTime.of(9, 5)),
                TaskSchedule.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), nine),
                TaskSchedule.Other("once(2026-01-01T09:00:00Z)"),
                TaskSchedule.Other("*/15 * * * *"),
            )
        for (form in shown) {
            assertEquals(form.toString(), DraftCheck.Valid(form), scheduleDraftOf(form).toSchedule())
        }
    }

    @Test
    fun aScheduleInputOutsideTheEditorsRangeIsRefused() {
        fun every(
            count: String,
            unit: EveryUnit,
        ) = ScheduleDraft(ScheduleKind.EVERY, count, unit, "9:00", setOf(DayOfWeek.MONDAY), "").toSchedule()
        assertEquals(DraftCheck.Invalid(TaskDraftError.EVERY_INVALID), every("0", EveryUnit.MINUTES))
        assertEquals(DraftCheck.Invalid(TaskDraftError.EVERY_INVALID), every("1441", EveryUnit.MINUTES))
        assertEquals(DraftCheck.Invalid(TaskDraftError.EVERY_INVALID), every("25", EveryUnit.HOURS))
        assertEquals(DraftCheck.Invalid(TaskDraftError.EVERY_INVALID), every("abc", EveryUnit.MINUTES))
        assertEquals(DraftCheck.Valid(TaskSchedule.Every(1440)), every("24", EveryUnit.HOURS))
        assertEquals(DraftCheck.Valid(TaskSchedule.Every(1)), every(" 1 ", EveryUnit.MINUTES))
        assertEquals(DraftCheck.Invalid(TaskDraftError.TIME_INVALID), ScheduleDraft(ScheduleKind.DAILY, "", EveryUnit.MINUTES, "25:00", emptySet(), "").toSchedule())
        assertEquals(DraftCheck.Invalid(TaskDraftError.DAYS_REQUIRED), ScheduleDraft(ScheduleKind.WEEKLY, "", EveryUnit.MINUTES, "9:00", emptySet(), "").toSchedule())
        assertEquals(DraftCheck.Invalid(TaskDraftError.TIME_INVALID), ScheduleDraft(ScheduleKind.WEEKLY, "", EveryUnit.MINUTES, "nine", setOf(DayOfWeek.MONDAY), "").toSchedule())
    }

    @Test
    fun aValidDraftMakesTheSpecTheEditorShowsAndTheApprovalKeepsItsFields() {
        val spec = JobSpec(id = "task-1", title = "Build", agent = "claude", prompt = "check the build", workdir = "/root/work", schedule = "0 9 * * 1,3", mode = JobMode.ASK, onMissed = MissedPolicy.SKIP, notify = NotifyPolicy.ON_FAILURE, timeoutMinutes = 45, resume = true, exact = true)
        val draft = taskDraftOf(spec, agentBin = "claude")
        assertEquals(DraftCheck.Valid(spec), check(draft))
    }

    @Test
    fun aDraftWithoutAPromptNamesThePromptAsTheError() {
        assertEquals(TaskDraftError.PROMPT_REQUIRED, errorOf(check(draft(prompt = "   "))))
    }

    @Test
    fun aTaskNeedsAnInstalledAgent() {
        assertEquals(TaskDraftError.AGENT_REQUIRED, errorOf(check(draft(agent = null))))
        assertEquals(TaskDraftError.AGENT_REQUIRED, errorOf(check(draft(agent = "codex"))))
    }

    @Test
    fun aProjectThatNoLongerExistsIsRefused() {
        assertEquals(TaskDraftError.PROJECT_MISSING, errorOf(check(draft(project = "gone"), projects = setOf("app"))))
    }

    @Test
    fun aTimeoutOutsideOneToADayIsRefused() {
        assertEquals(TaskDraftError.TIMEOUT_INVALID, errorOf(check(draft(timeout = "0"))))
        assertEquals(TaskDraftError.TIMEOUT_INVALID, errorOf(check(draft(timeout = "1441"))))
        assertEquals(TaskDraftError.TIMEOUT_INVALID, errorOf(check(draft(timeout = "soon"))))
    }

    @Test
    fun aTaskWithAProjectHasNoFolderOfItsOwn() {
        val spec = (check(draft(project = "app"), projects = setOf("app")) as DraftCheck.Valid<JobSpec>).value
        assertEquals("app", spec.projectId)
        assertEquals(null, spec.workdir)
    }

    @Test
    fun aTaskWithoutAProjectKeepsItsFolder() {
        val spec = (check(draft(folder = " /root/work ")) as DraftCheck.Valid<JobSpec>).value
        assertEquals(null, spec.projectId)
        assertEquals("/root/work", spec.workdir)
    }

    @Test
    fun thePausedStateIsTakenFromTheTaskNotTheDraft() {
        assertTrue((check(draft(), paused = true) as DraftCheck.Valid<JobSpec>).value.paused)
        assertTrue(!(check(draft(), paused = false) as DraftCheck.Valid<JobSpec>).value.paused)
    }

    @Test
    fun aNewTaskWithoutATitleTakesItsFirstPromptLine() {
        val spec = (check(draft(prompt = "\n  summarise the inbox\nthen more")) as DraftCheck.Valid<JobSpec>).value
        assertEquals("summarise the inbox", spec.title)
    }

    @Test
    fun aNewTaskIdCarriesTheTitleAndTheClock() {
        assertEquals("morning-brief-2345", newTaskId("Morning brief", "x", 12_345L))
        assertEquals("summarise-the-inbox-2345", newTaskId("", "summarise the inbox\nmore", 12_345L))
    }

    @Test
    fun aNewTaskStartsByHandReadOnlyWithTheDefaultTimeout() {
        val fresh = newTaskDraft(defaultAgentBin = "claude")
        assertEquals(ScheduleKind.BY_HAND, fresh.schedule.kind)
        assertEquals(JobMode.READ_ONLY, fresh.mode)
        assertEquals(JobSpec.DEFAULT_TIMEOUT_MINUTES.toString(), fresh.timeout)
        assertEquals("claude", fresh.agentBin)
    }
}
