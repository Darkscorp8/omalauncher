package dev.omalauncher.ui.settings

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant

private const val REQUEST_COLLAPSED_LINES = 3

internal sealed interface TaskAnswer {
    val label: String

    data class Action(
        val actionId: String,
        override val label: String,
    ) : TaskAnswer

    data class Reply(
        val actionId: String,
        override val label: String,
    ) : TaskAnswer
}

internal fun taskAnswers(task: TaskRecord): List<TaskAnswer> =
    task.actions.filter { !it.reply }.map { TaskAnswer.Action(it.id, it.label) } +
        task.actions.filter { it.reply }.flatMap { act -> act.choices.map { TaskAnswer.Reply(act.id, it) } }

@Composable
internal fun TaskRequestText(
    request: String,
    collapsible: Boolean,
) {
    var expanded by remember(request) { mutableStateOf(false) }
    val long = collapsible && request.length > JobRunner.MAX_INLINE_APPROVAL_CHARS
    BasicText(
        request,
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        maxLines = if (long && !expanded) REQUEST_COLLAPSED_LINES else Int.MAX_VALUE,
    )
    if (long) {
        Button(
            stringResource(if (expanded) R.string.tasks_show_less else R.string.tasks_show_all),
            { expanded = !expanded },
            variant = ButtonVariant.Text,
        )
    }
}

@Composable
internal fun TaskAnswerButtons(
    runtime: Runtime,
    task: TaskRecord,
) {
    for (answer in taskAnswers(task)) {
        Button(answer.label, {
            when (answer) {
                is TaskAnswer.Action -> runtime.taskCenter.performAction(task.id, answer.actionId)
                is TaskAnswer.Reply -> runtime.taskCenter.reply(task.id, answer.actionId, answer.label)
            }
        }, variant = ButtonVariant.Primary)
    }
}
