package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import android.content.Intent
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.search.InputModeKind
import dev.omalauncher.search.LauncherPages
import dev.omalauncher.search.PromptDispatch
import dev.omalauncher.search.SavedScenario
import dev.omalauncher.search.ScenarioKind
import dev.omalauncher.search.SearchTargets
import dev.omalauncher.system.copyText
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.widgets.lang.rankMatches
import dev.omalauncher.widgets.runtime.SystemPanels

@StringRes
internal fun modeLabelRes(mode: InputModeKind): Int =
    when (mode) {
        InputModeKind.AGENT -> R.string.prompt_mode_agent
        InputModeKind.TERMINAL -> R.string.prompt_mode_terminal
        InputModeKind.ACTION -> R.string.prompt_mode_action
        InputModeKind.FILES -> R.string.prompt_mode_files
        InputModeKind.CALCULATOR -> R.string.prompt_mode_calc
        InputModeKind.SETTINGS -> R.string.prompt_mode_settings
        InputModeKind.SCENARIO -> R.string.prompt_mode_scenario
    }

internal data class ModeEntry(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val run: () -> Unit,
)

internal fun savePromptScenario(runtime: Runtime, mode: InputModeKind, text: String) {
    val query = text.trim()
    if (query.isEmpty()) return
    val (prefix, kind) =
        when (mode) {
            InputModeKind.AGENT -> "agent" to ScenarioKind.AGENT
            InputModeKind.TERMINAL -> "term" to ScenarioKind.TERMINAL
            else -> return
        }
    runtime.savedScenarios.save(
        SavedScenario(
            id = "$prefix:${query.hashCode()}",
            title = query,
            kind = kind,
            payload = query,
            requiresConfirm = true,
        ),
    )
}

@Composable
internal fun PromptModePanel(
    mode: InputModeKind,
    query: String,
    entries: List<ModeEntry>,
    runtime: Runtime,
    linux: Boolean,
    pendingConfirmedJob: dev.omalauncher.search.PendingConfirmedJob?,
    onSettings: () -> Unit,
) {
    val highlightsFirst = mode != InputModeKind.AGENT && mode != InputModeKind.TERMINAL
    val bound = pendingConfirmedJob?.let { runtime.jobStore.find(it.jobId)?.spec }
    val note =
        when {
            mode == InputModeKind.FILES && "files" !in LauncherStyle.searchSources -> stringResource(R.string.prompt_mode_files_off)
            mode == InputModeKind.FILES && runtime.fileSearchIndex.revision == 0 && entries.isEmpty() -> stringResource(R.string.store_loading)
            mode == InputModeKind.SCENARIO && entries.isEmpty() && query.isBlank() -> stringResource(R.string.prompt_mode_empty_scenarios)
            mode != InputModeKind.AGENT && mode != InputModeKind.TERMINAL && query.isNotBlank() && entries.isEmpty() -> stringResource(R.string.files_no_matches)
            !linux && (mode == InputModeKind.AGENT || mode == InputModeKind.TERMINAL) -> stringResource(R.string.prompt_mode_no_linux)
            bound != null -> "${bound.agent} · ${bound.projectId ?: bound.workdir ?: "-"} · ${bound.mode.name.lowercase()}"
            mode == InputModeKind.AGENT && runtime.agents.default == null -> stringResource(R.string.prompt_mode_no_agent)
            else -> null
        }
    if (note == null && entries.isEmpty()) return
    val limit = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() * 0.3f }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 6.dp)
            .heightIn(max = minOf(limit, 280.dp))
            .framed(FrameLine.Border, 1.dp, FrameFill.Background, 12.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (note != null) {
            val tap = if (mode == InputModeKind.FILES && "files" !in LauncherStyle.searchSources) Modifier.clickable(onClick = onSettings) else Modifier
            Text(note, tap.padding(12.dp), tone = TextTone.Muted, size = TextSize.Body, verbatim = true)
        }
        entries.forEachIndexed { index, entry ->
            Column(
                Modifier.fillMaxWidth()
                    .framed(
                        line = FrameLine.None,
                        fill = if (index == 0 && highlightsFirst) FrameFill.Tint else FrameFill.Clear,
                        radius = 0.dp,
                    )
                    .clickable(onClick = entry.run)
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(entry.title, tone = if (index == 0 && highlightsFirst) TextTone.Accent else TextTone.Foreground, maxLines = 2, overflow = TextOverflow.Ellipsis, verbatim = true)
                if (entry.subtitle.isNotEmpty()) {
                    Text(entry.subtitle, tone = TextTone.Muted, size = TextSize.Small, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true)
                }
            }
        }
    }
}

@Composable
internal fun rememberModeEntries(
    mode: InputModeKind,
    query: String,
    runtime: Runtime,
    state: LauncherState,
    linux: Boolean,
    context: android.content.Context,
    onSendAgent: (String) -> Unit,
    onRunTerminal: (String) -> Unit,
    onConfirmJob: (String, String, String) -> Unit,
    onDone: () -> Unit,
): List<ModeEntry> {
    val filesEnabled = "files" in LauncherStyle.searchSources
    val indexRevision = runtime.fileSearchIndex.revision
    val folderChanges = runtime.phoneFolders.changes
    var fileHits by remember(mode, query, filesEnabled, indexRevision, folderChanges) { mutableStateOf<List<ModeEntry>>(emptyList()) }
    LaunchedEffect(mode, query, filesEnabled, indexRevision, folderChanges) {
        if (mode == InputModeKind.FILES && filesEnabled && query.isNotEmpty()) {
            fileHits =
                withContext(Dispatchers.Default) { runtime.fileSearchIndex.search(query, 6) }.map { entry ->
                    ModeEntry(entry.docId, entry.name, entry.path) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(entry.tree.toUri(), entry.docId)
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }.onSuccess { onDone() }.onFailure {
                            Toast.makeText(context, context.getString(R.string.files_no_app, entry.name), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
        } else {
            fileHits = emptyList()
        }
    }
    return when (mode) {
        InputModeKind.FILES -> fileHits
        InputModeKind.CALCULATOR -> {
            val res = runtime.localCalc.evaluate(query) ?: return emptyList()
            listOf(
                ModeEntry("calc", res.text, query) {
                    context.copyText("calc", res.text)
                    onDone()
                },
            )
        }
        InputModeKind.ACTION -> actionEntries(query, runtime, state, onDone)
        InputModeKind.SETTINGS -> settingsEntries(query, state, context, onDone)
        InputModeKind.SCENARIO -> {
            val saved = scenarioEntries(query, runtime, state, linux, onSendAgent, onRunTerminal, onDone, onConfirmJob)
            val sites = siteEntries(query, runtime, state, context, onDone)
            if (' ' in query) sites + saved else saved + sites
        }
        InputModeKind.AGENT, InputModeKind.TERMINAL -> {
            if (!linux || (mode == InputModeKind.AGENT && runtime.agents.default == null)) return emptyList()
            val saved = runtime.savedScenarios.list()
            val label = stringResource(R.string.prompt_mode_scenario)
            PromptDispatch.suggestions(mode, query, saved).map { item ->
                ModeEntry(item.id, item.payload, label) {
                    state.query = item.payload
                    state.querySelection = null
                }
            }
        }
    }
}

private val ACTION_WORDS =
    listOf("settings", "style", "agents", "store", "store:apps", "linux", "drawer", "activity", "workspaces", "widgets", "lock", "page:1", "page:2")

private fun actionEntries(
    query: String,
    runtime: Runtime,
    state: LauncherState,
    onDone: () -> Unit,
): List<ModeEntry> {
    val dispatcher = LauncherActions(runtime, state)
    val all =
        ACTION_WORDS.mapNotNull { w ->
            val parsed = LauncherWord.of(w) ?: return@mapNotNull null
            ModeEntry(w, runtime.gestureLabel("launcher:$w"), w) {
                dispatcher.run(parsed)
                onDone()
            }
        }
    return if (query.isEmpty()) all.take(6) else rankMatches(all, query, { it.title }, alias = { it.id }).map { it.first }.take(6)
}

private fun siteEntries(
    query: String,
    runtime: Runtime,
    state: LauncherState,
    context: android.content.Context,
    onDone: () -> Unit,
): List<ModeEntry> {
    if (query.isEmpty()) return emptyList()
    val store = runtime.searchTargets
    val found = store.find("!$query")
    if (found != null) {
        return listOf(
            ModeEntry("site:${found.target.id}", found.query.ifEmpty { found.target.name }, found.target.name) {
                if (store.open(found.target, found.query)) onDone() else Toast.makeText(context, context.getString(R.string.search_app_refused, found.target.name), Toast.LENGTH_SHORT).show()
            },
        )
    }
    return SearchTargets.startingWith(query, store.targets).take(4).map { site ->
        ModeEntry("site:${site.id}", site.name, "!${site.codes.first()}") {
            state.query = site.codes.first() + " "
            state.querySelection = null
        }
    }
}

private fun settingsEntries(
    query: String,
    state: LauncherState,
    context: android.content.Context,
    onDone: () -> Unit,
): List<ModeEntry> {
    val direct =
        LauncherPages.ALL.map { page ->
            ModeEntry("page:${page.word}", context.getString(page.label), context.getString(R.string.app_name)) {
                state.show(page.page)
                onDone()
            }
        }
    val panels = SystemPanels(context)
    val system =
        SystemPanels.PAGES.keys.map { name ->
            ModeEntry("sys:$name", name, "android") {
                panels.open(name)
                onDone()
            }
        }
    if (query.isEmpty()) return direct.take(6)
    val rankedDirect = rankMatches(direct, query, { it.title }, alias = { it.id.removePrefix("page:") })
    val rankedSys = rankMatches(system, query, { it.title })
    return (rankedDirect.filter { it.second >= 400 } + rankedSys + rankedDirect.filter { it.second < 400 })
        .distinctBy { it.first.id }
        .map { it.first }
        .take(6)
}

private fun scenarioEntries(
    query: String,
    runtime: Runtime,
    state: LauncherState,
    linux: Boolean,
    onSendAgent: (String) -> Unit,
    onRunTerminal: (String) -> Unit,
    onDone: () -> Unit,
    onConfirmJob: (String, String, String) -> Unit,
): List<ModeEntry> {
    val all =
        runtime.savedScenarios.list().mapNotNull { sc ->
            if (sc.kind == ScenarioKind.AGENT && sc.id.startsWith("job-") &&
                runtime.savedScenarios.resolveAgentActivation(sc, runtime.jobStore) == dev.omalauncher.search.AgentActivation.Disabled
            ) {
                return@mapNotNull null
            }
            ModeEntry(sc.id, sc.title, sc.kind.name.lowercase()) {
                when (sc.kind) {
                    ScenarioKind.ACTION -> LauncherWord.of(sc.payload)?.let { LauncherActions(runtime, state).run(it) }
                    ScenarioKind.TERMINAL ->
                        if (sc.requiresConfirm) {
                            state.targetOverride = InputModeKind.TERMINAL
                            state.query = sc.payload
                        } else if (linux) {
                            onRunTerminal(sc.payload)
                        }
                    ScenarioKind.AGENT -> {
                        when (val act = runtime.savedScenarios.resolveAgentActivation(sc, runtime.jobStore)) {
                            is dev.omalauncher.search.AgentActivation.RunJob ->
                                if (linux) runtime.jobRunner.startJob(act.entry.spec, source = dev.omalauncher.jobs.RunSource.PROMPT)
                            is dev.omalauncher.search.AgentActivation.Confirm -> {
                                state.targetOverride = InputModeKind.AGENT
                                state.query = act.payload
                                if (act.jobId != null && act.jobDigest != null) {
                                    onConfirmJob(act.jobId, act.jobDigest, act.payload)
                                }
                            }
                            is dev.omalauncher.search.AgentActivation.RunPrompt ->
                                if (linux) onSendAgent(act.payload)
                            dev.omalauncher.search.AgentActivation.Disabled -> Unit
                        }
                    }
                }
                if (!sc.requiresConfirm || sc.kind == ScenarioKind.ACTION) onDone()
            }
        }
    return if (query.isEmpty()) all.take(6) else rankMatches(all, query, { it.title }).map { it.first }.take(6)
}
