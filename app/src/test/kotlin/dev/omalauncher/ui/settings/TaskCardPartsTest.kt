package dev.omalauncher.ui.settings

import dev.omalauncher.system.TaskAction
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskCardPartsTest {
    @Test
    fun answersAreTheActionsThenEachReplyChoiceInOrder() {
        val task =
            TaskRecord(
                id = "t",
                kind = TaskKind.AGENT_RUN,
                title = "task",
                state = TaskState.WAITING_FOR_USER,
                startedAtMs = 0L,
                actions =
                    listOf(
                        TaskAction("allow", "Allow"),
                        TaskAction("ask", "Ask", reply = true, choices = listOf("yes", "no")),
                        TaskAction("deny", "Deny"),
                    ),
            )
        assertEquals(
            listOf(
                TaskAnswer.Action("allow", "Allow"),
                TaskAnswer.Action("deny", "Deny"),
                TaskAnswer.Reply("ask", "yes"),
                TaskAnswer.Reply("ask", "no"),
            ),
            taskAnswers(task),
        )
    }
}
