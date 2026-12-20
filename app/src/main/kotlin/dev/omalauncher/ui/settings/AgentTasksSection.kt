package dev.omalauncher.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.TaskSchedule
import dev.omalauncher.jobs.needsExactAlarms
import dev.omalauncher.system.declares
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BadgeTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.InfoRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.StatusBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgentTasksList(runtime: Runtime) {
    val context = LocalContext.current
    val entries by runtime.jobStore.entries.collectAsState()
    val runs by produceState<List<RunRecord>?>(null, entries) {
        value = withContext(Dispatchers.IO) { runtime.jobStore.listAllRuns() }
    }
    val exactMode = remember(entries) { runtime.jobStore.settings().exactMode }
    val scope = rememberCoroutineScope()
    val lastRuns = remember(runs) { runs?.let(::latestRunByJob) } ?: return
    val exactNeeded = entries.any { needsExactAlarms(it.spec.exact, TaskSchedule.of(it.spec.schedule).isTimed, exactMode) }
    val exactGranted = runtime.jobCoordinator.canUseExact()
    LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(stringResource(R.string.tasks_new), { runtime.openTask(null) }, variant = ButtonVariant.Primary)
                if (context.declares(Manifest.permission.SCHEDULE_EXACT_ALARM)) {
                    Chip(
                        label = stringResource(if (exactMode) R.string.jobs_exact_on else R.string.jobs_exact_off),
                        selected = exactMode,
                        onClick = { scope.launch(Dispatchers.IO) { runtime.jobStore.updateSettings { it.copy(exactMode = !exactMode) } } },
                    )
                } else {
                    BasicText(stringResource(R.string.jobs_exact_unavailable), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
            }
        }
        if (exactNeeded && !exactGranted) {
            item(key = "exact-note") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Note(stringResource(R.string.tasks_exact_needed))
                    ExactAlarmAllow()
                }
            }
        }
        if (entries.isEmpty()) {
            item(key = "empty") {
                BasicText(stringResource(R.string.jobs_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        items(entries, key = { it.spec.id }) { entry ->
            TaskRowItem(runtime, entry, lastRuns[entry.spec.id])
        }
    }
}

@Composable
internal fun ExactAlarmAllow() {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Button(stringResource(R.string.tasks_exact_allow), { openExactAlarmSettings(context) }, variant = ButtonVariant.Primary, tint = Palette.green)
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun openExactAlarmSettings(context: Context) {
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun TaskRowItem(
    runtime: Runtime,
    entry: JobEntry,
    lastRun: RunRecord?,
) {
    val resources = LocalContext.current.resources
    val model = remember(entry, lastRun) { taskRowModel(entry, lastRun) }
    val words = remember(resources) { ResourceScheduleWords(resources) }
    val lastText =
        lastRun?.let { last ->
            val summary = last.statusLine(resources)?.take(80)?.let { " · $it" }.orEmpty()
            stringResource(R.string.jobs_last_run, stringResource(last.status.label()) + summary)
        } ?: stringResource(R.string.tasks_no_runs)
    Group(card = true, cardPadding = 10.dp) {
        InfoRow(
            title = model.title,
            detail = joinStatusParts(listOf(scheduleWords(model.schedule, words), stringResource(model.mode.label()))),
            actions = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (TaskRowAction.RUN_NOW in model.actions) {
                        Button(stringResource(R.string.jobs_run_now), { runtime.jobRunner.startJob(entry.spec) }, variant = ButtonVariant.Primary)
                    }
                    if (TaskRowAction.OPEN in model.actions) {
                        Button(stringResource(R.string.tasks_open), { runtime.openTask(entry.spec.id) }, variant = ButtonVariant.Text)
                    }
                }
            },
            content = {
                model.badge?.let { StatusBadge(stringResource(it.label()), tone = it.tone()) }
                Note(lastText)
            },
        )
    }
}

@StringRes
private fun TaskBadge.label(): Int =
    when (this) {
        TaskBadge.AWAITING_APPROVAL -> R.string.jobs_awaiting_approval
        TaskBadge.PAUSED -> R.string.jobs_paused_badge
    }

private fun TaskBadge.tone(): BadgeTone =
    when (this) {
        TaskBadge.AWAITING_APPROVAL -> BadgeTone.Warning
        TaskBadge.PAUSED -> BadgeTone.Neutral
    }
