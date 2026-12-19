package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.voice.SubagentStatus

@Composable
internal fun RunTreeEntries(
    runtime: Runtime,
    runId: String,
    tree: RunTree,
    entries: List<RunEntry>,
    expanded: Map<String, Boolean>,
    nowMs: Long,
    onToggle: (String) -> Unit,
    onOpen: (String) -> Unit,
    onStop: (String) -> Unit,
) {
    val resources = LocalContext.current.resources
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        entries.forEach { entry ->
            when (entry) {
                is RunEntry.Line ->
                    entry.event.text(resources).takeIf { it.isNotBlank() }?.let { line ->
                        BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                is RunEntry.Subagent ->
                    tree.node(entry.id)?.let { node ->
                        val open = expanded[node.id] == true
                        SubagentRow(runtime, runId, node, open, nowMs, onToggle, onOpen, onStop)
                        if (open && !node.opensScreen) {
                            Column(Modifier.padding(start = 16.dp)) {
                                RunTreeEntries(runtime, runId, tree, node.entries, expanded, nowMs, onToggle, onOpen, onStop)
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun SubagentRow(
    runtime: Runtime,
    runId: String,
    node: SubagentNode,
    open: Boolean,
    nowMs: Long,
    onToggle: (String) -> Unit,
    onOpen: (String) -> Unit,
    onStop: (String) -> Unit,
) {
    val canStop = runtime.jobRunner.canStopSubagent(runId, node.id)
    Column(
        Modifier.fillMaxWidth().clickable { if (node.opensScreen) onOpen(node.id) else onToggle(node.id) },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(node.label ?: stringResource(R.string.run_subagent_untitled), style = Mono.copy(fontSize = TextSize.Small))
        BasicText(
            subagentStatusLine(node, nowMs),
            style = Mono.copy(color = if (node.status == SubagentStatus.FAILED) Palette.red else Palette.muted, fontSize = TextSize.Small),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (node.opensScreen) {
                BracketAction(stringResource(R.string.run_subagent_open), Palette.accent) { onOpen(node.id) }
            } else {
                BracketAction(stringResource(if (open) R.string.run_subagent_hide_steps else R.string.run_subagent_show_steps), Palette.accent) {
                    onToggle(node.id)
                }
            }
            if (canStop) BracketAction(stringResource(R.string.tasks_stop), Palette.red) { onStop(node.id) }
        }
    }
}

@Composable
internal fun SubagentHeader(
    node: SubagentNode,
    nowMs: Long,
    onBack: () -> Unit,
) {
    BasicText(node.label ?: stringResource(R.string.run_subagent_untitled), style = Mono.copy(fontSize = TextSize.Item))
    BasicText(subagentStatusLine(node, nowMs), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    BracketAction(stringResource(R.string.run_subagent_back), Palette.accent, onClick = onBack)
}

@Composable
internal fun subagentStatusLine(
    node: SubagentNode,
    nowMs: Long,
): String =
    joinStatusParts(
        listOf(
            stringResource(node.status?.label() ?: R.string.run_subagent_unknown),
            stringResource(R.string.run_subagent_steps, node.stepCount),
            durationText(node.elapsedMs(nowMs)),
        ),
    )
