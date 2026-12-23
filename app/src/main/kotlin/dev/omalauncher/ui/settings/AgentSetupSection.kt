package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import dev.omalauncher.ui.JobLog
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BadgeTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.InfoRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.StatusBadge
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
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
            Note(stringResource(R.string.agents_intro), Modifier.padding(vertical = 8.dp))
        }
        item(key = "agents-title") {
            SectionHeader(stringResource(R.string.setup_agents_title))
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
    var confirming by remember(row) { mutableStateOf(false) }
    val confirm = remember { FocusRequester() }
    Group(card = true) {
        InfoRow(
            title = agent.name,
            onClick = { detail = true },
            actions = {
                when (state) {
                    is JobState.Working -> StatusBadge("${stringResource(state.action)}…", tone = BadgeTone.Accent)
                    else ->
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (action in row.actions) {
                                when (action) {
                                    AgentRowAction.OPEN ->
                                        Button(stringResource(R.string.agents_open), { onOpen(agent) }, Modifier.takesPassedKeys(), variant = ButtonVariant.Positive)
                                    AgentRowAction.REMOVE ->
                                        if (confirming) {
                                            Button(stringResource(R.string.packages_confirm), { scope.launch { store.remove(agent) } }, Modifier.focusRequester(confirm).passesKeys(), variant = ButtonVariant.Danger)
                                        } else {
                                            Button(stringResource(R.string.agents_remove), { confirming = true }, Modifier.passesKeys(confirm), variant = ButtonVariant.Danger)
                                        }
                                    AgentRowAction.INSTALL ->
                                        Button(
                                            stringResource(R.string.agents_install),
                                            { scope.launch { store.install(agent) } },
                                            Modifier.takesPassedKeys().passesKeys(),
                                            variant = ButtonVariant.Primary,
                                        )
                                }
                            }
                        }
                }
            },
            content = {
                StatusBadge(stringResource(row.status.label()), tone = row.status.tone())
                JobLog(state)
            },
            verbatim = true,
        )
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
    DialogWindow(onDismiss) {
        Text(agent.name, size = TextSize.Item, verbatim = true)
        Note(stringResource(agent.description))
        StatusBadge(stringResource(row.status.label()), tone = row.status.tone())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (action in row.detailActions) {
                when (action) {
                    AgentDetailAction.MAKE_DEFAULT ->
                        Button(stringResource(R.string.setup_agent_make_default), { runtime.agents.choose(agent) }, variant = ButtonVariant.Primary)
                    AgentDetailAction.LOG_IN ->
                        Button(stringResource(R.string.voice_log_in), {
                            runtime.terminal(agent.command, agent.name, agent)
                            onDismiss()
                        }, variant = ButtonVariant.Primary)
                }
            }
            Button(stringResource(R.string.setup_agent_close), onDismiss, variant = ButtonVariant.Text)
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

private fun AgentStatus.tone(): BadgeTone =
    when (this) {
        AgentStatus.DEFAULT -> BadgeTone.Success
        AgentStatus.INSTALLED, AgentStatus.NOT_INSTALLED -> BadgeTone.Neutral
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
        Group {
            InfoRow(
                title = stringResource(R.string.projects_section_title),
                actions = {
                    FlowRow { Button(stringResource(R.string.projects_add), { creating = true }, variant = ButtonVariant.Primary) }
                },
            )
        }
        val noneActive = selectedId == null
        ProjectRow(
            name = stringResource(R.string.projects_none),
            status = if (noneActive) stringResource(R.string.projects_active) else null,
        ) {
            if (!noneActive) Button(stringResource(R.string.projects_use), { store.select(null) }, variant = ButtonVariant.Primary)
        }
        for (project in projects) {
            val active = project.id == selectedId
            ProjectRow(
                name = project.name,
                status = projectStatus(project, active),
            ) {
                if (!active) Button(stringResource(R.string.projects_use), { store.select(project.id) }, variant = ButtonVariant.Primary)
                Button(stringResource(R.string.projects_edit), { editingId = project.id }, variant = ButtonVariant.Text)
            }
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
    actions: @Composable () -> Unit,
) {
    Group(card = true) {
        InfoRow(
            title = name,
            detail = status,
            actions = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { actions() }
            },
            verbatim = true,
        )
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
        Group {
            InfoRow(
                title = stringResource(R.string.setup_always_title),
                actions = {
                    FlowRow {
                        if (grants.isNotEmpty()) {
                            Button(stringResource(R.string.always_remove_all), { removingAll = RevokeTarget(null, null) }, variant = ButtonVariant.Danger)
                        }
                    }
                },
            )
        }
        if (notSaved) {
            Note(stringResource(R.string.always_not_saved), tone = TextTone.Danger)
        }
        if (grants.isEmpty()) {
            Note(stringResource(R.string.always_empty))
        }
        for (scope in alwaysScopes(grants)) {
            Group {
                InfoRow(
                    title = scopeLabel(scope.agent, scope.project, projects),
                    actions = {
                        FlowRow {
                            Button(stringResource(R.string.always_remove_all), { removingAll = RevokeTarget(scope.agent, scope.project) }, variant = ButtonVariant.Danger)
                        }
                    },
                    verbatim = true,
                )
            }
            Group(card = true) {
                for (key in scope.keys) {
                    InfoRow(
                        title = alwaysKeySentence(key),
                        actions = {
                            FlowRow {
                                Button(stringResource(R.string.agents_remove), { revoke { store.revoke(scope.agent, scope.project, key) } }, variant = ButtonVariant.Text)
                            }
                        },
                        verbatim = true,
                    )
                }
            }
        }
    }

    removingAll?.let { target ->
        Confirm(
            title = stringResource(R.string.always_remove_all_title),
            message = stringResource(R.string.always_remove_all_message),
            confirm = stringResource(R.string.always_remove_all),
            onDismiss = { removingAll = null },
            onConfirm = {
                revoke { store.revokeAll(target.agent, target.project) }
                removingAll = null
            },
            danger = true,
        )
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
