package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgentHistoryList(runtime: Runtime) {
    val entries by runtime.jobStore.entries.collectAsState()
    val projects by runtime.projectStore.projects.collectAsState()
    val runs by produceState<List<RunRecord>?>(null, entries) {
        value = withContext(Dispatchers.IO) { runtime.jobStore.listAllRuns() }
    }
    var filterProjectId by remember { mutableStateOf<String?>(null) }
    var shownCount by remember(filterProjectId) { mutableIntStateOf(HISTORY_PAGE_SIZE) }
    var confirmErase by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val page = remember(runs, filterProjectId, shownCount) { runs?.let { runHistoryPage(it, filterProjectId, shownCount) } }
    val jobTitles = remember(entries) { entries.associate { it.spec.id to it.spec.title } }
    val nowMs = rememberClockMillis()
    if (page == null) return
    LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(stringResource(R.string.agents_section_history))
                if (!runs.isNullOrEmpty()) {
                    Button(stringResource(R.string.activity_erase_history), { confirmErase = true }, variant = ButtonVariant.Danger)
                }
            }
        }
        if (projects.isNotEmpty()) {
            item(key = "filter") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(stringResource(R.string.activity_filter_all), selected = filterProjectId == null, onClick = { filterProjectId = null })
                    for (p in projects) {
                        Chip(p.name, selected = filterProjectId == p.id, onClick = { filterProjectId = p.id })
                    }
                }
            }
        }
        if (page.shown.isEmpty()) {
            item(key = "empty") {
                BasicText(stringResource(R.string.agents_history_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        items(page.shown, key = { it.runId }) { run ->
            RunListRow(runtime, run, run.jobId?.let { jobTitles[it] }, nowMs)
        }
        if (page.hasMore) {
            item(key = "more") {
                Button(stringResource(R.string.agents_history_more), { shownCount += HISTORY_PAGE_SIZE }, variant = ButtonVariant.Text)
            }
        }
    }
    if (confirmErase) {
        Confirm(
            title = stringResource(R.string.agents_erase_title),
            message = stringResource(R.string.agents_erase_message),
            confirm = stringResource(R.string.agents_erase_confirm),
            onDismiss = { confirmErase = false },
            onConfirm = {
                confirmErase = false
                scope.launch(Dispatchers.IO) { runtime.jobStore.eraseHistory(includePinned = false) }
            },
            danger = true,
        )
    }
}
