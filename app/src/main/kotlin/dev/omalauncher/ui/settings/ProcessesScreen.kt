package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.linux.GuestGroup
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestRef
import dev.omalauncher.linux.LeftOverGroup
import dev.omalauncher.linux.OwnedGroup
import dev.omalauncher.linux.UnknownOwnerGroup
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val PROCESS_REFRESH_MS = 2_000L
internal const val PROCESS_COUNT_REFRESH_MS = 5_000L

@Composable
internal fun rememberProcessReading(
    runtime: Runtime,
    refreshMs: Long,
): ProcessReading? =
    produceState<ProcessReading?>(null, refreshMs) {
        while (true) {
            value = withContext(Dispatchers.IO) { readProcesses(runtime.proot.guestProcesses) }
            delay(refreshMs)
        }
    }.value

@Composable
internal fun rememberProcessCount(
    runtime: Runtime,
    refreshMs: Long,
): Int =
    produceState(0, refreshMs) {
        while (true) {
            value = withContext(Dispatchers.IO) { runtime.proot.guestProcesses.count() }
            delay(refreshMs)
        }
    }.value

private sealed interface StopTarget {
    data class One(
        val ref: GuestRef,
    ) : StopTarget

    data class Group(
        val group: GuestGroup,
    ) : StopTarget
}

@Composable
fun ProcessesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val entries by runtime.jobStore.entries.collectAsState()
    val reading = rememberProcessReading(runtime, PROCESS_REFRESH_MS)
    val runs by produceState<List<RunRecord>?>(null, entries) {
        value = withContext(Dispatchers.IO) { runtime.jobStore.listAllRuns() }
    }
    val runsById = runs.orEmpty().associateBy { it.runId }
    val generic = runGenericTitles()
    val jobTitles = entries.associate { it.spec.id to it.spec.title }
    val widgetNames = runtime.widgets.specs.associate { it.id to it.name }
    val groups =
        reading?.let { r ->
            processGroups(
                r,
                r.snapshot.groups,
                titleOf = { id -> runsById[id]?.let { run -> runListTitle(run, run.jobId?.let(jobTitles::get), null, generic) } },
                widgetNameOf = widgetNames::get,
            )
        }
    val scope = rememberCoroutineScope()
    var stopping by remember { mutableStateOf<StopTarget?>(null) }

    OverlayPanel(stringResource(R.string.processes_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                groups == null -> Unit
                groups.isEmpty() ->
                    Text(stringResource(R.string.processes_empty), tone = TextTone.Muted, size = TextSize.Small)
                else ->
                    for (group in groups) {
                        ProcessGroupCard(
                            group,
                            onOpenRun = { runId -> runtime.openRun(runsById[runId]?.jobId, runId) },
                            onStopGroup = { stopping = StopTarget.Group(group.source) },
                            onStopProcess = { ref -> stopping = StopTarget.One(ref) },
                        )
                    }
            }
        }
    }

    when (val target = stopping) {
        null -> Unit
        is StopTarget.One ->
            Confirm(
                title = stringResource(R.string.processes_stop_title),
                message = stringResource(R.string.processes_stop_message),
                confirm = stringResource(R.string.tasks_stop),
                onDismiss = { stopping = null },
                onConfirm = {
                    stopping = null
                    scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stop(target.ref) }
                },
                danger = true,
            )
        is StopTarget.Group ->
            Confirm(
                title = stringResource(R.string.processes_stop_group_title),
                message = stringResource(R.string.processes_stop_group_message),
                confirm = stringResource(R.string.tasks_stop),
                onDismiss = { stopping = null },
                onConfirm = {
                    stopping = null
                    stopGroup(runtime, scope, target.group, runsById)
                },
                danger = true,
            )
    }
}

private fun stopGroup(
    runtime: Runtime,
    scope: CoroutineScope,
    source: GuestGroup,
    runsById: Map<String, RunRecord>,
) {
    when (source) {
        is OwnedGroup ->
            when (val owner = source.owner) {
                is GuestOwner.Run -> runtime.stopRun(owner.runId, runsById[owner.runId]?.terminalSessionId)
                is GuestOwner.Terminal -> runtime.stopTerminal(owner.windowId)
                else -> scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stop(source.proot) }
            }
        is UnknownOwnerGroup -> scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stop(source.proot) }
        is LeftOverGroup -> scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stopLeftOver() }
    }
}

@Composable
private fun ProcessGroupCard(
    group: ProcessGroupRows,
    onOpenRun: (String) -> Unit,
    onStopGroup: () -> Unit,
    onStopProcess: (GuestRef) -> Unit,
) {
    val label = group.label
    val open: (() -> Unit)? = if (label is GroupLabel.AgentRun) ({ onOpenRun(label.runId) }) else null
    Group(card = true, onClick = open) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionsRow(actions = { Button(stringResource(R.string.processes_stop_all), onStopGroup, variant = ButtonVariant.Danger) }) {
                BasicText(groupLabelText(label), style = Mono)
            }
            for (row in group.rows) {
                ProcessRowItem(row) { onStopProcess(row.ref) }
            }
        }
    }
}

@Composable
internal fun ProcessRowItem(
    row: ProcessRow,
    onStop: () -> Unit,
) {
    var expanded by remember(row.ref) { mutableStateOf(false) }
    ActionsRow(
        modifier = Modifier.padding(start = (row.depth * 16).dp),
        actions = { Button(stringResource(R.string.processes_stop), onStop, variant = ButtonVariant.Danger) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(
                row.command,
                modifier = Modifier.clickable { expanded = !expanded },
                style = Mono.copy(fontSize = TextSize.Small),
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail =
                joinStatusParts(
                    listOf(
                        row.runningSeconds?.let { stringResource(R.string.processes_running_for, durationText(it * 1000L)) },
                        if (row.detached) stringResource(R.string.processes_detached) else null,
                    ),
                )
            if (detail.isNotEmpty()) Text(detail, tone = TextTone.Muted, size = TextSize.Small)
        }
    }
}

@Composable
private fun groupLabelText(label: GroupLabel): String =
    when (label) {
        is GroupLabel.AgentRun ->
            label.title?.let { stringResource(R.string.processes_group_run, it) } ?: stringResource(R.string.processes_group_run_untitled)
        GroupLabel.Terminal -> stringResource(R.string.processes_group_terminal)
        GroupLabel.Voice -> stringResource(R.string.processes_group_voice)
        is GroupLabel.Widget ->
            label.name?.let { stringResource(R.string.processes_group_widget, it) } ?: stringResource(R.string.processes_group_widget_untitled)
        is GroupLabel.App -> stringResource(R.string.processes_group_app, label.name)
        is GroupLabel.Launcher -> stringResource(R.string.processes_group_launcher, stringResource(label.subsystem.labelRes()))
        GroupLabel.LeftOver -> stringResource(R.string.processes_group_left_over)
        GroupLabel.UnknownOwner -> stringResource(R.string.processes_group_unknown)
    }
