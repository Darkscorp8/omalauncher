package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import android.content.Intent
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.search.InputModeKind
import dev.omalauncher.search.SavedScenario
import dev.omalauncher.search.ScenarioKind
import dev.omalauncher.system.copyText
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.SettingsPage
import dev.omalauncher.widgets.lang.Calc
import dev.omalauncher.widgets.lang.matchScore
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

private data class ModeEntry(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val run: () -> Unit,
)

@Composable
internal fun PromptModeChip(
    mode: InputModeKind,
    onRemove: () -> Unit,
) {
    Row(
        Modifier
            .padding(start = 6.dp, end = 4.dp)
            .frame(1.dp, Palette.accent, Palette.surface, radius = 8.dp)
            .clickable(onClick = onRemove)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText("${mode.token} ${stringResource(modeLabelRes(mode))}", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
        BasicText("×", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@Composable
internal fun PromptModePanel(
    mode: InputModeKind,
    query: String,
    runtime: Runtime,
    state: LauncherState,
    linux: Boolean,
    onSendAgent: (String) -> Unit,
    onRunTerminal: (String) -> Unit,
    onConfirmJob: (String, String, String) -> Unit,
    onDone: () -> Unit,
    pendingConfirmedJob: dev.omalauncher.search.PendingConfirmedJob? = null,
) {
    val context = LocalContext.current
    val trimmed = query.trim()
    val entries = rememberModeEntries(mode, trimmed, runtime, state, linux, context, onSendAgent, onRunTerminal, onConfirmJob, onDone)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .frame(1.dp, Palette.border, Palette.background, radius = 12.dp)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (mode) {
            InputModeKind.AGENT -> {
                val boundEntry = pendingConfirmedJob?.let { runtime.jobStore.find(it.jobId) }
                val agent = runtime.agents.default
                if (!linux) {
                    BasicText(stringResource(R.string.prompt_mode_no_linux), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                } else if (boundEntry == null && agent == null) {
                    BasicText(stringResource(R.string.prompt_mode_no_agent), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                } else {
                    val label =
                        if (boundEntry != null) {
                            val scopeName = boundEntry.spec.projectId ?: boundEntry.spec.workdir ?: "-"
                            val modeName = boundEntry.spec.mode.name.lowercase()
                            "${boundEntry.spec.agent} ($scopeName, $modeName): $trimmed"
                        } else if (trimmed.isEmpty()) {
                            agent!!.bin
                        } else {
                            "${agent!!.bin}: $trimmed"
                        }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(
                            text = label,
                            modifier = Modifier.weight(1f),
                            style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (trimmed.isNotEmpty()) {
                            ModeActionChip(stringResource(R.string.prompt_mode_save)) {
                                runtime.savedScenarios.save(
                                    SavedScenario(
                                        id = "agent:${trimmed.hashCode()}",
                                        title = trimmed,
                                        kind = ScenarioKind.AGENT,
                                        payload = trimmed,
                                        requiresConfirm = true,
                                    ),
                                )
                            }
                            ModeActionChip(stringResource(R.string.prompt_mode_run)) { onSendAgent(trimmed) }
                        }
                    }
                }
            }
            InputModeKind.TERMINAL -> {
                if (!linux) {
                    BasicText(stringResource(R.string.prompt_mode_no_linux), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText(
                            text = if (trimmed.isEmpty()) "> …" else "> $trimmed",
                            modifier = Modifier.weight(1f),
                            style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (trimmed.isNotEmpty()) {
                            ModeActionChip(stringResource(R.string.prompt_mode_save)) {
                                runtime.savedScenarios.save(
                                    SavedScenario(
                                        id = "term:${trimmed.hashCode()}",
                                        title = trimmed,
                                        kind = ScenarioKind.TERMINAL,
                                        payload = trimmed,
                                        requiresConfirm = true,
                                    ),
                                )
                            }
                            ModeActionChip(stringResource(R.string.prompt_mode_run)) { onRunTerminal(trimmed) }
                        }
                    }
                }
            }
            InputModeKind.FILES -> {
                if ("files" !in LauncherStyle.searchSources) {
                    BasicText(stringResource(R.string.prompt_mode_files_off), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                } else {
                    ModeEntriesList(entries, emptyRes = null)
                }
            }
            InputModeKind.SCENARIO -> ModeEntriesList(entries, emptyRes = R.string.prompt_mode_empty_scenarios)
            else -> ModeEntriesList(entries, emptyRes = null)
        }
    }
}

@Composable
private fun ModeActionChip(
    label: String,
    onClick: () -> Unit,
) {
    BasicText(
        text = label,
        modifier =
            Modifier
                .frame(1.dp, Palette.accent, Palette.surface, radius = 8.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
    )
}

@Composable
private fun ModeEntriesList(
    entries: List<ModeEntry>,
    @StringRes emptyRes: Int?,
) {
    if (entries.isEmpty()) {
        if (emptyRes != null) {
            BasicText(stringResource(emptyRes), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        return
    }
    for (entry in entries) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(Palette.surface)
                .clickable(onClick = entry.run)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(entry.title, Modifier.weight(1f), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.subtitle.isNotEmpty()) {
                BasicText(entry.subtitle, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun rememberModeEntries(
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
    var fileHits by remember(mode, query) { mutableStateOf<List<ModeEntry>>(emptyList()) }
    LaunchedEffect(mode, query) {
        if (mode == InputModeKind.FILES && "files" in LauncherStyle.searchSources && query.isNotEmpty()) {
            fileHits =
                runtime.fileSearchIndex.search(query, 6).map { entry ->
                    ModeEntry(entry.docId, entry.name, entry.path) {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(entry.tree.toUri(), entry.docId)
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }
                        onDone()
                    }
                }
        } else {
            fileHits = emptyList()
        }
    }
    return when (mode) {
        InputModeKind.FILES -> fileHits
        InputModeKind.CALCULATOR -> {
            val res = Calc.evaluate(query) ?: return emptyList()
            listOf(
                ModeEntry("calc", res.text, query) {
                    context.copyText("calc", res.text)
                    onDone()
                },
            )
        }
        InputModeKind.ACTION -> actionEntries(query, runtime, state, onDone)
        InputModeKind.SETTINGS -> settingsEntries(query, runtime, state, context, onDone)
        InputModeKind.SCENARIO -> scenarioEntries(query, runtime, state, linux, onSendAgent, onRunTerminal, onDone, onConfirmJob)
        else -> emptyList()
    }
}

internal fun submitMode(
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
): Boolean {
    val q = query.trim()
    return when (mode) {
        InputModeKind.AGENT -> {
            if (q.isEmpty()) return false
            onSendAgent(q)
            true
        }
        InputModeKind.TERMINAL -> {
            if (!linux || q.isEmpty()) return false
            onRunTerminal(q)
            true
        }
        InputModeKind.ACTION -> {
            val top = actionEntries(q, runtime, state, onDone).firstOrNull() ?: return false
            top.run()
            true
        }
        InputModeKind.CALCULATOR -> {
            val res = Calc.evaluate(q) ?: return false
            context.copyText("calc", res.text)
            onDone()
            true
        }
        InputModeKind.SETTINGS -> {
            val top = settingsEntries(q, runtime, state, context, onDone).firstOrNull() ?: return false
            top.run()
            true
        }
        InputModeKind.SCENARIO -> {
            val top = scenarioEntries(q, runtime, state, linux, onSendAgent, onRunTerminal, onDone, onConfirmJob).firstOrNull() ?: return false
            top.run()
            true
        }
        InputModeKind.FILES -> false
    }
}

private fun actionEntries(
    query: String,
    runtime: Runtime,
    state: LauncherState,
    onDone: () -> Unit,
): List<ModeEntry> {
    val words = listOf("style", "agents", "store", "store:apps", "linux", "drawer", "settings", "lock", "page:1", "page:2")
    val dispatcher = LauncherActions(runtime, state)
    val all =
        words.mapNotNull { w ->
            val parsed = LauncherWord.of(w) ?: return@mapNotNull null
            ModeEntry(w, w) {
                dispatcher.run(parsed)
                onDone()
            }
        }
    return if (query.isEmpty()) all.take(6) else rankMatches(all, query, { it.title }).map { it.first }.take(6)
}

private fun settingsEntries(
    query: String,
    runtime: Runtime,
    state: LauncherState,
    context: android.content.Context,
    onDone: () -> Unit,
): List<ModeEntry> {
    val direct =
        listOf(
            "style" to SettingsPage.Style,
            "agents" to SettingsPage.Agents,
            "store" to SettingsPage.Store,
            "linux" to SettingsPage.Linux,
            "gestures" to SettingsPage.Gestures,
            "permissions" to SettingsPage.Permissions,
            "backup" to SettingsPage.Backup,
            "icons" to SettingsPage.Icons,
            "style look" to SettingsPage.StyleLook,
            "style look editor" to SettingsPage.StyleLookEditor,
            "style home" to SettingsPage.StyleHome,
            "style tiles" to SettingsPage.StyleTiles,
            "style text" to SettingsPage.StyleText,
            "style animation" to SettingsPage.StyleAnimation,
            "style search" to SettingsPage.StyleSearch,
            "style terminal" to SettingsPage.StyleTerminal,
            "style bars" to SettingsPage.StyleBars,
        ).map { (name, page) ->
            ModeEntry("page:$name", name, "launcher") {
                state.show(page)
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
    val rankedDirect = rankMatches(direct, query, { it.title })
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
                            state.inputMode = InputModeKind.TERMINAL
                            state.query = sc.payload
                        } else if (linux) {
                            onRunTerminal(sc.payload)
                        }
                    ScenarioKind.AGENT -> {
                        when (val act = runtime.savedScenarios.resolveAgentActivation(sc, runtime.jobStore)) {
                            is dev.omalauncher.search.AgentActivation.RunJob ->
                                if (linux) runtime.jobRunner.startJob(act.entry.spec, source = dev.omalauncher.jobs.RunSource.PROMPT)
                            is dev.omalauncher.search.AgentActivation.Confirm -> {
                                state.inputMode = InputModeKind.AGENT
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
