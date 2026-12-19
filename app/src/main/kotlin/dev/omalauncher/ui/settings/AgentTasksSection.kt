package dev.omalauncher.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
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
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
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
                BracketAction(stringResource(R.string.tasks_new), Palette.accent) { runtime.openTask(null) }
                if (context.declares(Manifest.permission.SCHEDULE_EXACT_ALARM)) {
                    BracketAction(
                        label = stringResource(if (exactMode) R.string.jobs_exact_on else R.string.jobs_exact_off),
                        color = if (exactMode) Palette.green else Palette.muted,
                    ) {
                        scope.launch(Dispatchers.IO) { runtime.jobStore.updateSettings { it.copy(exactMode = !exactMode) } }
                    }
                } else {
                    BasicText(stringResource(R.string.jobs_exact_unavailable), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
            }
        }
        if (exactNeeded && !exactGranted) {
            item(key = "exact-note") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(stringResource(R.string.tasks_exact_needed), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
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
        BracketAction(stringResource(R.string.tasks_exact_allow), Palette.green) { openExactAlarmSettings(context) }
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
    val badge =
        when (model.badge) {
            TaskBadge.AWAITING_APPROVAL -> " · " + stringResource(R.string.jobs_awaiting_approval)
            TaskBadge.PAUSED -> " · " + stringResource(R.string.jobs_paused_badge)
            null -> ""
        }
    val lastText =
        lastRun?.let { last ->
            val summary = last.statusLine(resources)?.take(80)?.let { " · $it" }.orEmpty()
            stringResource(R.string.jobs_last_run, stringResource(last.status.label()) + summary)
        } ?: stringResource(R.string.tasks_no_runs)
    Column(Modifier.fillMaxWidth().card(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ActionsRow(
            actions = {
                if (TaskRowAction.RUN_NOW in model.actions) {
                    BracketAction(stringResource(R.string.jobs_run_now), Palette.accent) { runtime.jobRunner.startJob(entry.spec) }
                }
                if (TaskRowAction.OPEN in model.actions) {
                    BracketAction(stringResource(R.string.tasks_open), Palette.muted) { runtime.openTask(entry.spec.id) }
                }
            },
        ) {
            BasicText(model.title + badge, style = Mono.copy(fontSize = TextSize.Item))
        }
        BasicText(
            joinStatusParts(listOf(scheduleWords(model.schedule, words), stringResource(model.mode.label()))),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        BasicText(lastText, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}
