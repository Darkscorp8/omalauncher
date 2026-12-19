package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.AgentProject
import dev.omalauncher.jobs.ProjectException
import dev.omalauncher.linux.Proot
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

@Composable
internal fun ProjectEditDialog(
    runtime: Runtime,
    project: AgentProject?,
    onDismiss: () -> Unit,
) {
    val installed = runtime.agents.installed
    var name by remember(project?.id) { mutableStateOf(project?.name.orEmpty()) }
    var folder by remember(project?.id) { mutableStateOf(project?.workdir ?: Proot.GUEST_HOME) }
    var agentBin by remember(project?.id) { mutableStateOf(project?.preferredAgent) }
    var error by remember { mutableStateOf<Int?>(null) }
    var pickingFolder by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun save() {
        val result =
            if (project == null) {
                runtime.projectStore.create(name, folder, agentBin)
            } else {
                runtime.projectStore.update(
                    project.id,
                    name = name,
                    workdir = folder,
                    preferredAgent = agentBin,
                    clearPreferredAgent = agentBin == null,
                )
            }
        result.onSuccess { saved ->
            if (project == null) runtime.projectStore.select(saved.id)
            onDismiss()
        }.onFailure { err ->
            error = (err as? ProjectException)?.problem?.label() ?: R.string.projects_error_save
        }
    }

    DialogFrame(onDismiss) {
        BasicText(
            stringResource(if (project == null) R.string.projects_add else R.string.projects_edit),
            style = Mono.copy(fontSize = TextSize.Item),
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DialogField(stringResource(R.string.projects_name_label), name) { name = it }

            FieldLabel(stringResource(R.string.projects_workdir_label))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(folder, style = Mono.copy(fontSize = TextSize.Item))
                BracketAction(stringResource(R.string.tasks_folder_choose), Palette.accent) { pickingFolder = true }
            }

            FieldLabel(stringResource(R.string.jobs_field_agent))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BracketAction(
                    stringResource(R.string.projects_agent_default),
                    if (agentBin == null) Palette.accent else Palette.muted,
                ) { agentBin = null }
                for (agent in installed) {
                    BracketAction(agent.name, if (agentBin == agent.bin) Palette.accent else Palette.muted) { agentBin = agent.bin }
                }
            }

            error?.let { BasicText(stringResource(it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BracketAction(stringResource(R.string.jobs_save), Palette.green) { save() }
                BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
                if (project != null) {
                    BracketAction(stringResource(R.string.jobs_delete), Palette.red) { confirmDelete = true }
                }
            }
        }
    }

    if (pickingFolder) {
        TaskFolderPicker(
            runtime = runtime,
            start = folder,
            onPick = {
                folder = it
                pickingFolder = false
            },
            onDismiss = { pickingFolder = false },
        )
    }
    if (confirmDelete && project != null) {
        ConfirmDialog(
            title = stringResource(R.string.projects_delete_title),
            message = stringResource(R.string.projects_delete_message),
            confirm = stringResource(R.string.jobs_delete),
            onDismiss = { confirmDelete = false },
        ) {
            runtime.deleteProject(project.id)
            onDismiss()
        }
    }
}
