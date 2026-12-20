package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.DeleteRefusal
import dev.omalauncher.jobs.DiffUnavailable
import dev.omalauncher.jobs.ProjectProblem
import dev.omalauncher.jobs.RerunRefusal
import dev.omalauncher.jobs.ResumeRefusal
import dev.omalauncher.jobs.ResumeSkip
import dev.omalauncher.jobs.RunAction
import dev.omalauncher.jobs.RunFailure
import dev.omalauncher.jobs.RunSkip
import dev.omalauncher.jobs.RunTimeline
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.RunUnavailable
import dev.omalauncher.voice.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskLabelsTest {
    private fun event(
        kind: String,
        args: List<String> = emptyList(),
    ) = RunTimelineEvent(kind = kind, atMs = 0L, args = args, message = "raw message")

    @Test
    fun everyStepVerbAndSubagentEventHasASentence() {
        for (verb in Act.Verb.entries) assertNotNull(event(RunTimeline.STEP, listOf(verb.name, "x.kt")).labelRes())
        assertNotNull(event(RunTimeline.SUBAGENT, listOf("Map", "done")).labelRes())
        assertNotNull(event(RunTimeline.STEPS_OMITTED).labelRes())
        assertNotNull(event(RunTimeline.SUBAGENTS_OMITTED).labelRes())
    }

    @Test
    fun everyKnownTimelineKindHasASentence() {
        val events =
            listOf(
                event("queued"), event("dispatched"), event("waiting"), event("resumed"), event("done"), event("failed"),
                event("cancelled"), event("interrupted"), event("cancelled-queued"),
                event("staging-applied"), event("staging-applied", listOf("2")),
                event("staging-conflict"), event("staging-conflict", listOf("a.txt", "b.txt")), event("staging-discarded"),
                event("approval-allow"), event("approval-always"), event("approval-session"), event("approval-deny"), event("approval-skip"),
                event("approval-timeout-deny"), event("approval-answer", listOf("yes")),
                event("deferred", listOf("offline")),
                event("skipped-linux-stopped"), event("skipped-daily-limit"), event("skipped-unknown-agent", listOf("bin")),
                event("skipped-unsupported-mode", listOf("Claude", "ask")), event("skipped-project", listOf("NOT_FOUND")),
                event("skipped-staging-failed"), event("skipped-attachments-failed"), event("skipped-approval"),
                event("skipped-deferred", listOf("offline")),
                event("resume-no-project"), event("resume-no-session"), event("resume-agent-cannot-resume"), event("resume-session-busy"),
            )
        for (e in events) {
            assertNotNull(e.kind, e.labelRes())
        }
    }

    @Test
    fun everyResumeSkipHasASentence() {
        for (skip in ResumeSkip.entries) assertNotNull(skip.kind, event(skip.kind).labelRes())
    }

    @Test
    fun everySkipReasonHasASentence() {
        for (skip in RunSkip.entries) {
            assertNotNull(skip.wire, skipLabelRes(skip, listOf(ProjectProblem.NOT_FOUND.name)))
        }
    }

    @Test
    fun everyBridgeOperationHasASentence() {
        val operations =
            listOf(
                "location", "calendar", "battery", "environment", "steps", "share", "version", "notify", "airpods",
                "capabilities", "folders", "ls", "get", "put", "pick", "link", "devices", "job", "ask",
                "task.list", "task.show", "task.watch", "task.stop", "mcp.task_status", "mcp.ask_user",
                "mcp.notify", "mcp.battery", "mcp.capabilities", "staging_apply", "staging_discard",
            )
        for (operation in operations) {
            assertNotNull(operation, consentOperationLabel(operation))
        }
        assertNull(consentOperationLabel("task.rename"))
    }

    @Test
    fun knownReasonsHaveASentenceAndOthersStayAsText() {
        for (reason in listOf("legacy", "grant", "approved", "denied")) {
            assertNotNull(reason, consentReasonLabel(reason))
        }
        assertNull(consentReasonLabel("applied 2 file(s) for bg-1"))
    }

    @Test
    fun everyRerunRefusalHasAString() {
        for (reason in RerunRefusal.entries) {
            assertTrue(reason.name, reason.label() != 0)
        }
    }

    @Test
    fun everyResumeAndDeleteRefusalHasAString() {
        for (reason in ResumeRefusal.entries) {
            assertTrue(reason.name, reason.label() != 0)
        }
        for (reason in DeleteRefusal.entries) {
            assertTrue(reason.name, reason.label() != 0)
        }
    }

    @Test
    fun everyUnavailableReasonHasAString() {
        for (reason in RunUnavailable.entries) {
            assertTrue(reason.name, reason.label() != 0)
        }
    }

    @Test
    fun everyDiffUnavailableReasonHasAString() {
        for (reason in DiffUnavailable.entries) {
            assertTrue(reason.name, reason.label() != 0)
        }
    }

    @Test
    fun everyRunActionHasAWordExceptTheAnswer() {
        for (action in RunAction.entries) {
            assertEquals(action.name, action == RunAction.ANSWER, action.label(pinned = false) == null)
            assertEquals(action.name, action == RunAction.ANSWER, action.label(pinned = true) == null)
        }
    }

    @Test
    fun storedFailureReadsOnlyTheOldEnglishFailures() {
        assertEquals(RunFailure.exit(3), storedFailure("exit 3"))
        assertEquals(RunFailure.timedOut(30), storedFailure("timed out after 30m"))
        assertNull(storedFailure("exit x"))
        assertNull(storedFailure("Cancelled while queued"))
    }

    @Test
    fun kindsWithoutASentenceFallBackToTheMessage() {
        assertNull(event("staging-merged").labelRes())
        assertNull(event("approval-blue").labelRes())
        assertNull(event("skipped").labelRes())
        assertNull(event("skipped-project", listOf("unknown")).labelRes())
    }
}
