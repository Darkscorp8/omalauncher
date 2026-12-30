package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.ChangeKind
import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.LineEdit
import dev.omalauncher.jobs.LineEditKind
import dev.omalauncher.jobs.RunAction
import dev.omalauncher.jobs.RunChangedFile
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStagingStatus
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.StagedFileChange
import dev.omalauncher.jobs.StagingDiff
import dev.omalauncher.ui.kit.BadgeTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunScreenModelTest {
    private fun run(
        id: String,
        status: RunStatus = RunStatus.DONE,
        resumedFrom: String? = null,
        prompt: String? = "do it",
        timeline: List<RunTimelineEvent> = emptyList(),
        startedAtMs: Long = 0L,
        finishedAtMs: Long? = null,
        queuedAtMs: Long? = null,
    ) = RunRecord(
        runId = id,
        jobId = null,
        revision = "r",
        agent = "claude",
        mode = JobMode.ASK,
        status = status,
        startedAtMs = startedAtMs,
        finishedAtMs = finishedAtMs,
        resumedFromRunId = resumedFrom,
        prompt = prompt,
        queuedAtMs = queuedAtMs,
        timeline = timeline,
    )

    @Test
    fun aSectionShowsOnlyWhenItHasContentAndKeepsTheOrder() {
        val none = RunSectionContent(waiting = false, prompt = false, steps = false, changedFiles = false, processes = false, log = false)
        assertEquals(emptyList<RunSection>(), visibleRunSections(none))
        assertEquals(
            listOf(RunSection.WAITING, RunSection.LOG),
            visibleRunSections(none.copy(waiting = true, log = true)),
        )
        assertEquals(
            RunSection.entries.toList(),
            visibleRunSections(
                RunSectionContent(waiting = true, prompt = true, steps = true, changedFiles = true, processes = true, log = true),
            ),
        )
    }

    @Test
    fun theProcessesSectionShowsOnlyWithProcessesAndSitsBeforeTheLog() {
        val none = RunSectionContent(waiting = false, prompt = false, steps = false, changedFiles = false, processes = false, log = false)
        assertEquals(listOf(RunSection.PROCESSES), visibleRunSections(none.copy(processes = true)))
        assertEquals(
            listOf(RunSection.CHANGED_FILES, RunSection.PROCESSES, RunSection.LOG),
            visibleRunSections(none.copy(changedFiles = true, processes = true, log = true)),
        )
    }

    @Test
    fun promptAndLogStartCollapsed() {
        assertEquals(listOf(RunSection.PROMPT, RunSection.LOG), RunSection.entries.filter { !it.startsOpen })
    }

    @Test
    fun theChainStartsAtTheOriginalRunAndHoldsEveryContinuation() {
        val origin = run("a", prompt = "first")
        val second = run("b", resumedFrom = "a", timeline = listOf(RunTimelineEvent("instruction", 1L, listOf("more"))))
        val third = run("c", resumedFrom = "b", timeline = listOf(RunTimelineEvent("instruction", 2L, listOf("again"))))
        val lookup = mapOf("a" to origin, "b" to second, "c" to third)
        val chain = runChain(third) { lookup[it] }
        assertEquals(listOf("a", "b", "c"), chain.map { it.runId })
        assertEquals(listOf("more", "again"), instructionsOf(chain).map { it.args.single() })
        assertEquals(listOf("a"), runChain(origin) { lookup[it] }.map { it.runId })
        assertEquals(listOf("b", "c"), runChain(third) { lookup[it]?.takeIf { r -> r.runId != "a" } }.map { it.runId })
    }

    @Test
    fun theStatusLineSkipsMissingParts() {
        assertEquals("Claude · omalauncher · asks · waiting", joinStatusParts(listOf("Claude", "omalauncher", "asks", "waiting")))
        assertEquals("Claude · asks", joinStatusParts(listOf("Claude", null, " asks ", "")))
    }

    @Test
    fun theTimeMarkDependsOnTheState() {
        val waiting = run("w", status = RunStatus.WAITING_FOR_USER, startedAtMs = 10L, timeline = listOf(RunTimelineEvent("waiting", 500L)))
        assertEquals(RunTimeMark.Since(500L), waiting.timeMark())
        assertEquals(RunTimeMark.Since(40L), run("q", status = RunStatus.QUEUED, startedAtMs = 10L, queuedAtMs = 40L).timeMark())
        assertEquals(RunTimeMark.Since(10L), run("r", status = RunStatus.RUNNING, startedAtMs = 10L).timeMark())
        assertEquals(RunTimeMark.At(90L), run("d", status = RunStatus.DONE, startedAtMs = 10L, finishedAtMs = 90L).timeMark())
        assertEquals(RunTimeMark.At(10L), run("p", status = RunStatus.PAUSED, startedAtMs = 10L).timeMark())
    }

    @Test
    fun agesReadAsAWordOrAMinuteOrAnHourCount() {
        assertEquals(RunAge.UnderMinute, runAge(-5L))
        assertEquals(RunAge.UnderMinute, runAge(59_999L))
        assertEquals(RunAge.Minutes(1), runAge(60_000L))
        assertEquals(RunAge.Minutes(59), runAge(3_599_999L))
        assertEquals(RunAge.Hours(1), runAge(3_600_000L))
        assertTrue(runAge(7_200_000L) is RunAge.Hours)
    }

    private fun staged(
        changes: List<String> = listOf("a.txt"),
        conflicts: List<String> = emptyList(),
    ) = StagingDiff(
        baseRevision = "abc",
        changes = changes.map { StagedFileChange(it, ChangeKind.MODIFIED, "", conflict = it in conflicts) },
        conflicts = conflicts,
    )

    @Test
    fun aRunWithNoChangesShowsNoChangedFilesSection() {
        val section = changedFilesSection(RunStagingStatus.NONE, files = null, staged = null)
        assertFalse(section.visible)
        assertFalse(changedFilesSection(RunStagingStatus.DISCARDED, files = emptyList(), staged = null).visible)
    }

    @Test
    fun aDirectWriteShowsItsLineAndNoActions() {
        val section = changedFilesSection(RunStagingStatus.DIRECT_WRITE, files = null, staged = null)
        assertTrue(section.visible)
        assertTrue(section.direct)
        assertNull(section.staged)
    }

    @Test
    fun aStagedRunWithOnlyCountsOffersApplyAndDiscardWithoutRows() {
        val section = changedFilesSection(RunStagingStatus.STAGED, files = null, staged = staged(listOf("a.txt", "b.txt", "c.txt")))
        assertTrue(section.visible)
        assertEquals(3, section.staged!!.changes.size)
        assertEquals(emptyList<RunChangedFile>(), section.files)
        assertEquals(emptyList<String>(), section.staged!!.conflicts)
    }

    @Test
    fun aStagedRunWithItsListedFilesShowsEveryRow() {
        val files = listOf(RunChangedFile("a.txt", 2, 1), RunChangedFile("img.png", null, null))
        val section = changedFilesSection(RunStagingStatus.STAGED, files = files, staged = staged())
        assertEquals(files, section.files)
        assertTrue(section.staged != null)
    }

    @Test
    fun aConflictKeepsItsPathsOnTheSection() {
        val section =
            changedFilesSection(
                RunStagingStatus.CONFLICT,
                files = listOf(RunChangedFile("a.txt", 1, 1)),
                staged = staged(conflicts = listOf("a.txt")),
            )
        assertEquals(listOf("a.txt"), section.staged!!.conflicts)
    }

    @Test
    fun onlyAStagedOrConflictedRunHasADiff() {
        assertNull(diffUnavailableFor(RunStagingStatus.STAGED))
        assertNull(diffUnavailableFor(RunStagingStatus.CONFLICT))
        assertEquals(DiffUnavailable.APPLIED, diffUnavailableFor(RunStagingStatus.APPLIED))
        assertEquals(DiffUnavailable.DISCARDED, diffUnavailableFor(RunStagingStatus.DISCARDED))
        assertEquals(DiffUnavailable.NO_COPY, diffUnavailableFor(RunStagingStatus.DIRECT_WRITE))
        assertEquals(DiffUnavailable.NO_COPY, diffUnavailableFor(RunStagingStatus.NONE))
    }

    @Test
    fun aDiffShowsItsChangesWithUpToThreeLinesOfContextAndSkipsTheRest() {
        val same = { text: String -> LineEdit(LineEditKind.SAME, text) }
        val edits =
            List(10) { same("keep $it") } +
                LineEdit(LineEditKind.REMOVED, "old") +
                LineEdit(LineEditKind.ADDED, "new") +
                List(10) { same("tail $it") }
        val rows = diffRows(edits)
        assertEquals(DiffRow.Skipped(7), rows.first())
        assertEquals(DiffRow.Line(LineEditKind.SAME, "keep 7"), rows[1])
        assertEquals(DiffRow.Line(LineEditKind.REMOVED, "old"), rows[4])
        assertEquals(DiffRow.Line(LineEditKind.ADDED, "new"), rows[5])
        assertEquals(DiffRow.Skipped(7), rows[9])
        assertEquals(10, rows.size)
    }

    @Test
    fun anUnchangedOrEmptyDiffShowsNoChangedLines() {
        val unchanged = listOf(LineEdit(LineEditKind.SAME, "a"), LineEdit(LineEditKind.SAME, "b"))
        assertEquals(listOf<DiffRow>(DiffRow.Skipped(2)), diffRows(unchanged))
        assertEquals(emptyList<DiffRow>(), diffRows(emptyList()))
    }

    @Test
    fun aLongPathKeepsItsStartAndItsEnd() {
        assertEquals("src/main/app.kt", middleEllipsis("src/main/app.kt", 40))
        assertEquals("src/main/…/View.kt", middleEllipsis("src/main/deep/nested/folder/View.kt", 18))
        assertEquals(18, middleEllipsis("src/main/deep/nested/folder/View.kt", 18).length)
        assertEquals("…", middleEllipsis("abc", 1))
    }

    @Test
    fun aRunTitleIsTheStoredTitleThenTheJobsThenAKindLabelAndNeverThePrompt() {
        assertEquals(RunDisplayTitle.Given("Nightly"), runDisplayTitle(" Nightly ", "Other", RunTitleKind.JOB))
        assertEquals(RunDisplayTitle.Given("Daily"), runDisplayTitle(null, " Daily ", RunTitleKind.JOB))
        assertEquals(RunDisplayTitle.Given("Daily"), runDisplayTitle("  ", "Daily", RunTitleKind.AGENT_RUN))
        assertEquals(RunDisplayTitle.Generic(RunTitleKind.AGENT_RUN), runDisplayTitle(null, null, RunTitleKind.AGENT_RUN))
        assertEquals(RunDisplayTitle.Generic(RunTitleKind.CONVERSATION), runDisplayTitle("", "", RunTitleKind.CONVERSATION))
    }

    @Test
    fun theKindOfARunIsItsJobThenItsConversationThenAnAgentRun() {
        assertEquals(RunTitleKind.JOB, runTitleKind("j1", conversation = true))
        assertEquals(RunTitleKind.CONVERSATION, runTitleKind(null, conversation = true))
        assertEquals(RunTitleKind.AGENT_RUN, runTitleKind(null, conversation = false))
    }

    @Test
    fun theStatusToneGroupsTheStatesIntoWorkingAskingDoneFailedAndStopped() {
        assertEquals(BadgeTone.Accent, runStatusTone(RunStatus.RUNNING))
        assertEquals(BadgeTone.Accent, runStatusTone(RunStatus.QUEUED))
        assertEquals(BadgeTone.Warning, runStatusTone(RunStatus.WAITING_FOR_USER))
        assertEquals(BadgeTone.Success, runStatusTone(RunStatus.DONE))
        assertEquals(BadgeTone.Danger, runStatusTone(RunStatus.FAILED))
        assertEquals(BadgeTone.Danger, runStatusTone(RunStatus.INTERRUPTED))
        assertEquals(BadgeTone.Neutral, runStatusTone(RunStatus.CANCELLED))
        assertEquals(BadgeTone.Neutral, runStatusTone(RunStatus.PAUSED))
    }

    @Test
    fun aLanguageMarkShowsOnlyForLatinPromptsUnderAUiInAnotherScript() {
        assertEquals("en", promptLanguageMark("Find the model", "ru"))
        assertNull(promptLanguageMark("Найди модель", "ru"))
        assertNull(promptLanguageMark("Find the model", "de"))
        assertNull(promptLanguageMark("1234 ...", "ru"))
    }

    @Test
    fun promptLanguageScanMatchesTheOriginalForUtf16AndLocaleInputs() {
        val languages = listOf("ar", "fa", "ja", "ko", "ru", "th", "uk", "zh", "en", "de", "in", "RU", "")
        val nonLatin = setOf("ar", "fa", "ja", "ko", "ru", "th", "uk", "zh")
        val random = kotlin.random.Random(49101)
        repeat(10000) { i ->
            val prompt = when (i % 4) {
                0 -> List(random.nextInt(200)) { random.nextInt(65536).toChar() }.joinToString("")
                1 -> "A Latin prompt with accents café naïve ".repeat(i % 20)
                2 -> "Look at this result: 🙂猫кириллица"
                else -> " 1234 !? 🙂\u0301 "
            }
            val language = languages[random.nextInt(languages.size)]
            val letters = prompt.filter { it.isLetter() }
            val expected = if (letters.isNotEmpty() && language in nonLatin && letters.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }) "en" else null
            assertEquals("case $i", expected, promptLanguageMark(prompt, language))
        }
    }

    @Test
    fun onlyOneSectionIsOpenAndTheFirstOpenByDefaultIsTheWaitingOne() {
        val visible = listOf(RunSection.WAITING, RunSection.PROMPT, RunSection.STEPS, RunSection.LOG)
        val state = RunSectionsState()
        assertEquals(RunSection.WAITING, state.open(visible))
        state.toggle(RunSection.LOG, visible)
        assertEquals(RunSection.LOG, state.open(visible))
        state.toggle(RunSection.LOG, visible)
        assertNull(state.open(visible))
        state.toggle(RunSection.PROMPT, visible)
        assertEquals(RunSection.PROMPT, state.open(visible))
    }

    @Test
    fun aDefaultOpenSectionIsTheFirstVisibleOneAndAPickedSectionThatVanishesClosesAll() {
        val state = RunSectionsState()
        assertEquals(RunSection.STEPS, state.open(listOf(RunSection.PROMPT, RunSection.STEPS)))
        assertNull(state.open(listOf(RunSection.PROMPT, RunSection.LOG)))
        state.toggle(RunSection.LOG, listOf(RunSection.LOG))
        assertNull(state.open(listOf(RunSection.STEPS)))
    }

    @Test
    fun everyActionIsOnTheBarExactlyOnce() {
        val bar = runActionBar(RunAction.entries)
        val placed = listOfNotNull(bar.primary) + bar.icons + bar.rest
        assertEquals(RunAction.entries.size, placed.size)
        assertEquals(RunAction.entries.toSet(), placed.toSet())
        assertEquals(RunAction.CONTINUE, bar.primary)
        assertEquals(listOf(RunAction.RUN_AGAIN, RunAction.PIN, RunAction.DELETE), bar.icons)
    }

    @Test
    fun aRunWithoutContinueHasNoPrimaryButKeepsItsOtherActions() {
        val bar = runActionBar(listOf(RunAction.STOP, RunAction.SEND_INSTRUCTION, RunAction.DELETE))
        assertNull(bar.primary)
        assertEquals(listOf(RunAction.DELETE), bar.icons)
        assertEquals(listOf(RunAction.STOP, RunAction.SEND_INSTRUCTION), bar.rest)
    }

    private val genericTitles =
        mapOf(RunTitleKind.JOB to "job run", RunTitleKind.CONVERSATION to "conversation", RunTitleKind.AGENT_RUN to "agent run")

    @Test
    fun aListTitleIsTheStoredTitleFirst() {
        val stored = run("a").copy(title = " Stored ", jobId = "j")
        assertEquals("Stored", runListTitle(stored, jobTitle = "Job", taskTitle = "Task", generic = genericTitles))
    }

    @Test
    fun aListTitleOfAJobRunIsTheJobTitleWhenNothingIsStored() {
        val job = run("a").copy(jobId = "j")
        assertEquals("Job", runListTitle(job, jobTitle = "Job", taskTitle = "Task", generic = genericTitles))
    }

    @Test
    fun aRunWithoutATitleShowsTheTaskTitleAndNeverItsPrompt() {
        val prompt = run("a", prompt = "\n  first line \nsecond")
        assertEquals("Task", runListTitle(prompt, jobTitle = null, taskTitle = "Task", generic = genericTitles))
        assertEquals("agent run", runListTitle(prompt, jobTitle = null, taskTitle = null, generic = genericTitles))
    }

    @Test
    fun aRunWithNothingToShowGetsItsGenericTitle() {
        val bare = run("a", prompt = null)
        assertEquals("agent run", runListTitle(bare, jobTitle = null, taskTitle = null, generic = genericTitles))
    }

    @Test
    fun aDisplayTitleResolvesToItsTextOrItsGenericLabel() {
        assertEquals("given", RunDisplayTitle.Given("given").text(genericTitles))
        assertEquals("job run", RunDisplayTitle.Generic(RunTitleKind.JOB).text(genericTitles))
    }
}
