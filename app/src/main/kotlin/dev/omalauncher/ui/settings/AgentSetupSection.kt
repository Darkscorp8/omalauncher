package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.AgentProject
import dev.omalauncher.jobs.AlwaysAllowStore
import dev.omalauncher.jobs.ProjectStore
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.JobState
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgentSetupList(
    runtime: Runtime,
    onOpen: (Agent) -> Unit,
) {
    val projectStore = rememberLoaded(runtime) { runtime.projectStore }
    val alwaysAllow = rememberLoaded(runtime) { runtime.alwaysAllow }
    LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "agents-intro") {
            BasicText(
                stringResource(R.string.agents_intro),
                Modifier.padding(vertical = 8.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
        item(key = "agents-title") {
            BasicText(stringResource(R.string.setup_agents_title), style = Mono.copy(fontSize = TextSize.Item))
        }
        items(AGENTS, key = { it.bin }) { agent ->
            AgentRow(runtime, agent, onOpen)
        }
        if (projectStore != null) {
            item(key = "projects") { ProjectsBlock(runtime, projectStore) }
        }
        if (projectStore != null && alwaysAllow != null) {
            item(key = "always-allowed") { AlwaysAllowedBlock(runtime, alwaysAllow, projectStore) }
        }
    }
}

@Composable
private fun <T : Any> rememberLoaded(
    runtime: Runtime,
    load: () -> T,
): T? {
    val loaded by produceState<T?>(null, runtime) {
        value = withContext(Dispatchers.IO) { load() }
    }
    return loaded
}

@Composable
private fun AgentRow(
    runtime: Runtime,
    agent: Agent,
    onOpen: (Agent) -> Unit,
) {
    val store = runtime.agents
    val scope = rememberCoroutineScope()
    val state = store.states[agent.bin] ?: JobState.Idle
    val row = agentSetupRow(installed = agent in store.installed, isDefault = store.default?.bin == agent.bin)
    var detail by remember { mutableStateOf(false) }
    Column(Modifier.card(10.dp)) {
        ActionsRow(
            actions = {
                when {
                    state is JobState.Working -> BasicText("${stringResource(state.action)}…", style = Mono.copy(color = Palette.accent))
                    else -> {
                        for (action in row.actions) {
                            when (action) {
                                AgentRowAction.OPEN ->
                                    BracketAction(stringResource(R.string.agents_open), Palette.green, Modifier.takesPassedKeys()) { onOpen(agent) }
                                AgentRowAction.REMOVE ->
                                    BracketAction(stringResource(R.string.agents_remove), Palette.red, Modifier.passesKeys()) {
                                        scope.launch { store.remove(agent) }
                                    }
                                AgentRowAction.INSTALL ->
                                    BracketAction(stringResource(R.string.agents_install), Palette.accent, Modifier.takesPassedKeys().passesKeys()) {
                                        scope.launch { store.install(agent) }
                                    }
                            }
                        }
                    }
                }
            },
        ) {
            Column(Modifier.clickable { detail = true }) {
                BasicText(agent.name, style = Mono.copy(fontSize = TextSize.Item))
                BasicText(stringResource(row.status.label()), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        JobLog(state)
    }
    if (detail) {
        AgentDetailDialog(runtime, agent, row) { detail = false }
    }
}

@Composable
private fun AgentDetailDialog(
    runtime: Runtime,
    agent: Agent,
    row: AgentSetupRow,
    onDismiss: () -> Unit,
) {
    DialogFrame(onDismiss) {
        BasicText(agent.name, style = Mono.copy(fontSize = TextSize.Item))
        BasicText(stringResource(agent.description), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        BasicText(stringResource(row.status.label()), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (action in row.detailActions) {
                when (action) {
                    AgentDetailAction.MAKE_DEFAULT ->
                        BracketAction(stringResource(R.string.setup_agent_make_default), Palette.accent) { runtime.agents.choose(agent) }
                    AgentDetailAction.LOG_IN ->
                        BracketAction(stringResource(R.string.voice_log_in), Palette.accent) {
                            runtime.terminal(agent.command, agent.name, agent)
                            onDismiss()
                        }
                }
            }
            BracketAction(stringResource(R.string.setup_agent_close), Palette.muted, onClick = onDismiss)
        }
    }
}

@StringRes
private fun AgentStatus.label(): Int =
    when (this) {
        AgentStatus.DEFAULT -> R.string.setup_agent_default
        AgentStatus.INSTALLED -> R.string.setup_agent_installed
        AgentStatus.NOT_INSTALLED -> R.string.setup_agent_not_installed
    }

@Composable
private fun ProjectsBlock(
    runtime: Runtime,
    store: ProjectStore,
) {
    val projects by store.projects.collectAsState()
    val selectedId by store.selectedProjectId.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ActionsRow(
            actions = {
                BracketAction(stringResource(R.string.projects_add), Palette.accent) { creating = true }
            },
        ) {
            BasicText(stringResource(R.string.projects_section_title), style = Mono.copy(fontSize = TextSize.Item))
        }
        val noneActive = selectedId == null
        ProjectRow(
            name = stringResource(R.string.projects_none),
            status = if (noneActive) stringResource(R.string.projects_active) else null,
            actions = {
                if (!noneActive) BracketAction(stringResource(R.string.projects_use), Palette.accent) { store.select(null) }
            },
        )
        for (project in projects) {
            val active = project.id == selectedId
            ProjectRow(
                name = project.name,
                status = projectStatus(project, active),
                actions = {
                    if (!active) BracketAction(stringResource(R.string.projects_use), Palette.accent) { store.select(project.id) }
                    BracketAction(stringResource(R.string.projects_edit), Palette.muted) { editingId = project.id }
                },
            )
        }
    }

    if (creating) {
        ProjectEditDialog(runtime, project = null) { creating = false }
    }
    editingId?.let { id ->
        projects.firstOrNull { it.id == id }?.let { project ->
            ProjectEditDialog(runtime, project) { editingId = null }
        }
    }
}

@Composable
private fun projectStatus(
    project: AgentProject,
    active: Boolean,
): String {
    val agent =
        project.preferredAgent?.let { bin -> AGENTS.firstOrNull { it.bin == bin }?.name ?: bin }
            ?: stringResource(R.string.projects_agent_default)
    return listOfNotNull(if (active) stringResource(R.string.projects_active) else null, project.workdir, agent).joinToString(" · ")
}

@Composable
private fun ProjectRow(
    name: String,
    status: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    Column(Modifier.card(10.dp)) {
        ActionsRow(actions = actions) {
            Column {
                BasicText(name, style = Mono.copy(fontSize = TextSize.Item))
                status?.let { BasicText(it, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)) }
            }
        }
    }
}

private data class RevokeTarget(
    val agent: String?,
    val project: String?,
)

@Composable
private fun AlwaysAllowedBlock(
    runtime: Runtime,
    store: AlwaysAllowStore,
    projectStore: ProjectStore,
) {
    val grants by store.grants.collectAsState()
    val projects by projectStore.projects.collectAsState()
    var removingAll by remember { mutableStateOf<RevokeTarget?>(null) }
    val revokeScope = rememberCoroutineScope()
    var notSaved by remember { mutableStateOf(false) }

    fun revoke(change: () -> Boolean) {
        revokeScope.launch { notSaved = !withContext(Dispatchers.IO) { change() } }
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ActionsRow(
            actions = {
                if (grants.isNotEmpty()) {
                    BracketAction(stringResource(R.string.always_remove_all), Palette.red) { removingAll = RevokeTarget(null, null) }
                }
            },
        ) {
            BasicText(stringResource(R.string.setup_always_title), style = Mono.copy(fontSize = TextSize.Item))
        }
        if (notSaved) {
            BasicText(stringResource(R.string.always_not_saved), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
        }
        if (grants.isEmpty()) {
            BasicText(stringResource(R.string.always_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        for (scope in alwaysScopes(grants)) {
            ActionsRow(
                actions = {
                    BracketAction(stringResource(R.string.always_remove_all), Palette.red) {
                        removingAll = RevokeTarget(scope.agent, scope.project)
                    }
                },
            ) {
                BasicText(
                    scopeLabel(scope.agent, scope.project, projects),
                    style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                )
            }
            Column(Modifier.fillMaxWidth().card(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (key in scope.keys) {
                    ActionsRow(
                        actions = {
                            BracketAction(stringResource(R.string.agents_remove), Palette.muted) {
                                revoke { store.revoke(scope.agent, scope.project, key) }
                            }
                        },
                    ) {
                        BasicText(alwaysKeySentence(key), style = Mono.copy(fontSize = TextSize.Small))
                    }
                }
            }
        }
    }

    removingAll?.let { target ->
        ConfirmDialog(
            title = stringResource(R.string.always_remove_all_title),
            message = stringResource(R.string.always_remove_all_message),
            confirm = stringResource(R.string.always_remove_all),
            onDismiss = { removingAll = null },
        ) {
            revoke { store.revokeAll(target.agent, target.project) }
            removingAll = null
        }
    }
}

@Composable
private fun scopeLabel(
    agent: String,
    project: String,
    projects: List<AgentProject>,
): String {
    val agentName = AGENTS.firstOrNull { it.bin == agent }?.name ?: agent
    val projectName =
        when (project) {
            AlwaysAllowStore.NO_PROJECT -> stringResource(R.string.projects_none)
            else -> projects.firstOrNull { it.id == project }?.name ?: stringResource(R.string.projects_removed_label)
        }
    return "$agentName · $projectName"
}

@Composable
private fun alwaysKeySentence(key: String): String =
    when (val meaning = alwaysKeyMeaning(key)) {
        is AlwaysKeyMeaning.Commands -> stringResource(R.string.always_key_commands, meaning.programs.joinToString(", "))
        is AlwaysKeyMeaning.ExactCommand -> stringResource(R.string.always_key_exact_command, meaning.command)
        is AlwaysKeyMeaning.Tool -> stringResource(R.string.always_key_tool, meaning.name)
        is AlwaysKeyMeaning.ActionKind -> stringResource(R.string.always_key_action, meaning.kind)
        AlwaysKeyMeaning.FileChanges -> stringResource(R.string.always_key_file_changes)
        is AlwaysKeyMeaning.Stored -> meaning.key
    }
