package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.FlowRowScope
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
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

private const val REQUEST_COLLAPSED_LINES = 3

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
        BracketAction(
            stringResource(if (expanded) R.string.tasks_show_less else R.string.tasks_show_all),
            Palette.muted,
        ) {
            expanded = !expanded
        }
    }
}

@Composable
internal fun FlowRowScope.TaskAnswerButtons(
    runtime: Runtime,
    task: TaskRecord,
) {
    task.actions.filter { !it.reply }.forEach { act ->
        BracketAction(act.label, Palette.accent) {
            runtime.taskCenter.performAction(task.id, act.id)
        }
    }
    task.actions.filter { it.reply }.forEach { act ->
        act.choices.forEach { choice ->
            BracketAction(choice, Palette.accent) {
                runtime.taskCenter.reply(task.id, act.id, choice)
            }
        }
    }
}
