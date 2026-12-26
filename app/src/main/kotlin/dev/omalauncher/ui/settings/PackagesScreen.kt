package dev.omalauncher.ui.settings

import dev.omalauncher.ui.kit.ButtonRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.R
import dev.omalauncher.linux.AUR
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.MissingApp
import dev.omalauncher.linux.Package
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Checkbox
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.linux.CorePackages
import dev.omalauncher.ui.kit.SearchField
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys

@Composable
fun PackagesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val pacman = runtime.pacman
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val revision = pacman.revision.intValue
    val loaded by produceState<Pair<String, List<Package>>?>(null, query, revision) {
        val q = query.trim()
        if (q.isNotEmpty()) delay(350)
        value = q to (if (q.isEmpty()) pacman.installed() else pacman.search(q))
    }
    val missing by produceState(emptyList<MissingApp>(), revision, runtime.missingApps.installing, runtime.widgets.missing.toMap()) { value = runtime.missingApps.find() }
    val searching = loaded?.first != query.trim()
    val showMissing = query.isBlank() && missing.isNotEmpty()
    val listState = rememberLazyListState()
    LaunchedEffect(showMissing) {
        val belowInsertedCard = listState.firstVisibleItemIndex <= 2 && listState.firstVisibleItemScrollOffset == 0
        if (showMissing && belowInsertedCard) listState.requestScrollToItem(0)
    }

    fun act(block: suspend () -> Boolean) {
        scope.launch { if (block()) runtime.packagesChanged() }
    }

    OverlayPanel(stringResource(R.string.packages_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        SearchField(query, onChange = { query = it }, onGo = {}, placeholder = stringResource(R.string.packages_search))
        Text(
            stringResource(R.string.packages_intro),
            Modifier.padding(vertical = 8.dp),
            tone = TextTone.Muted,
            size = TextSize.Small,
        )
        val list = loaded?.second.orEmpty()
        val status =
            when {
                searching -> stringResource(if (query.isBlank()) R.string.packages_loading else R.string.packages_searching)
                query.isBlank() -> stringResource(R.string.packages_installed, list.size)
                list.isEmpty() -> stringResource(R.string.packages_none)
                else -> pluralStringResource(R.plurals.packages_results, list.size, list.size)
            }
        val statusLine = @Composable { Text(status, tone = TextTone.Muted) }
        if (!showMissing) Box(Modifier.padding(bottom = 6.dp)) { statusLine() }
        LazyColumn(state = listState, contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showMissing) {
                item(key = "missing") {
                    MissingAppsCard(
                        missing,
                        installing = runtime.missingApps.installing,
                        repoJob = runtime.missingApps.repoJob,
                        aurJobs = pacman.states,
                        onInstall = runtime::installMissing,
                        onForget = { scope.launch { runtime.missingApps.forgetImported() } },
                    )
                }
                item(key = "status") { statusLine() }
            }
            // pacman lists a package in two repos (one the user added) twice.
            items(list, key = { "${it.repo}/${it.name}" }) { pkg ->
                PackageRow(
                    pkg = pkg,
                    core = pkg.name in CorePackages.PROTECTED,
                    state = pacman.states[pkg.name] ?: JobState.Idle,
                    onInstall = { act { pacman.install(pkg) } },
                    onRemove = { act { pacman.remove(pkg.name) } },
                )
            }
        }
    }
}

@Composable
private fun MissingAppsCard(
    missing: List<MissingApp>,
    installing: Boolean,
    repoJob: JobState,
    aurJobs: Map<String, JobState>,
    onInstall: (List<MissingApp>) -> Unit,
    onForget: () -> Unit,
) {
    var changed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val picked = missing.filter { it.fromAur == (it.name in changed) }
    Group(card = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.packages_missing, missing.size), size = TextSize.Item)
            Text(stringResource(R.string.packages_missing_about), tone = TextTone.Muted, size = TextSize.Small)
            for (app in missing) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(app in picked, enabled = !installing, role = Role.Checkbox) { changed = if (app.name in changed) changed - app.name else changed + app.name }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(app in picked)
                    BasicText(app.name, Modifier.weight(1f), style = Mono)
                    if (app.fromAur) BasicText(AUR, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
                JobLog(aurJobs[app.name] ?: JobState.Idle)
            }
            JobLog(repoJob)
            ButtonRow {
                if (installing) {
                    Text(stringResource(R.string.linux_job_working, stringResource(R.string.linux_job_installing)), tone = TextTone.Accent)
                } else {
                    if (picked.isNotEmpty()) Button(stringResource(R.string.packages_install), { onInstall(picked) }, variant = ButtonVariant.Primary)
                    if (missing.any { it.imported }) Button(stringResource(R.string.packages_missing_forget), onForget, variant = ButtonVariant.Text)
                }
            }
        }
    }
}

@Composable
private fun PackageRow(
    pkg: Package,
    core: Boolean,
    state: JobState,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirming by remember(pkg.name, pkg.installed) { mutableStateOf(false) }
    Group(card = true) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        BasicText(pkg.name, style = Mono.copy(fontSize = TextSize.Item))
                        Spacer(Modifier.padding(start = 8.dp))
                        Text(
                            listOfNotNull(pkg.repo, pkg.version).joinToString(" "),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            verbatim = true,
                        )
                    }
                    if (pkg.description.isNotEmpty()) {
                        Text(pkg.description, tone = TextTone.Muted, size = TextSize.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, verbatim = true)
                    }
                }
                val confirm = remember { FocusRequester() }
                when {
                    state is JobState.Working -> Text(stringResource(R.string.linux_job_working, stringResource(state.action)), tone = TextTone.Accent)
                    pkg.installed && core -> Text(stringResource(R.string.packages_required), Modifier.padding(horizontal = 8.dp), tone = TextTone.Muted)
                    pkg.installed && confirming -> Button(stringResource(R.string.packages_confirm), onRemove, Modifier.focusRequester(confirm).passesKeys(), variant = ButtonVariant.Danger)
                    pkg.installed -> Button(stringResource(R.string.packages_remove), { confirming = true }, Modifier.takesPassedKeys().passesKeys(confirm), variant = ButtonVariant.Danger)
                    else -> Button(stringResource(R.string.packages_install), onInstall, Modifier.takesPassedKeys().passesKeys(), variant = ButtonVariant.Primary)
                }
            }
            JobLog(state)
        }
    }
}
