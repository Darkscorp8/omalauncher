package dev.omalauncher.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.ResolvedRestoreItem
import dev.omalauncher.widgets.RestoreItemKind
import dev.omalauncher.widgets.Workspace
import dev.omalauncher.widgets.WorkspacePreview
import dev.omalauncher.widgets.WorkspaceRuleKind
import dev.omalauncher.widgets.WorkspaceStore
import dev.omalauncher.widgets.WorkspaceSwitchResult

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspacesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val store = runtime.workspaces
    val workspaces by store.workspaces.collectAsState()
    val activeId by store.activeId.collectAsState()
    val rules by store.rules.collectAsState()
    val canUndoDelete by store.canUndoDelete.collectAsState()
    val manualOverride by store.manualOverrideActive.collectAsState()

    var newName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Workspace?>(null) }
    var renameText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<WorkspacePreview?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var ruleTarget by remember { mutableStateOf("") }

    val knownWidgets = remember(runtime.widgets.specs) { runtime.widgets.specs.map { it.file.name }.toSet() }
    val knownApps =
        remember(runtime.androidApps.apps, runtime.linuxApps.apps) {
            (runtime.androidApps.apps.map { it.component.packageName } + runtime.linuxApps.apps.map { "linux:${it.id}" }).toSet()
        }
    val currentText = runtime.widgets.home.currentLayoutText()

    OverlayPanel(stringResource(R.string.workspaces_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(
                stringResource(R.string.workspaces_intro),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )

            errorMessage?.let { msg ->
                BasicText(msg, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
            }

            if (manualOverride) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(
                        stringResource(R.string.workspaces_manual_override),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                        modifier = Modifier.weight(1f),
                    )
                    BracketAction(stringResource(R.string.workspaces_clear_override), Palette.accent) {
                        store.clearManualOverride()
                        runtime.scheduleWorkspaceRuleEvaluation()
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body),
                    cursorBrush = SolidColor(Palette.accent),
                    modifier =
                        Modifier
                            .weight(1f)
                            .frame(1.dp, Palette.muted, Palette.background, radius = 8.dp)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                BracketAction(stringResource(R.string.workspaces_new_from_current), Palette.accent) {
                    val res = store.createFromCurrent(newName, currentText, runtime.currentHomePage())
                    res.onSuccess {
                        newName = ""
                        errorMessage = null
                    }.onFailure { errorMessage = it.message }
                }
            }

            if (canUndoDelete) {
                BracketAction(stringResource(R.string.workspaces_undo_delete), Palette.accent) {
                    store.undoDelete().onFailure { errorMessage = it.message }
                }
            }

            for (ws in workspaces) {
                val isActive = ws.id == activeId
                Column(
                    Modifier
                        .fillMaxWidth()
                        .frame(1.dp, if (isActive) Palette.accent else Palette.muted, Palette.background, radius = 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        BasicText(
                            ws.name,
                            style = Mono.copy(color = if (isActive) Palette.accent else Palette.foreground, fontSize = TextSize.Item),
                        )
                        if (isActive) {
                            BasicText(
                                stringResource(R.string.workspaces_active),
                                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                            )
                        }
                    }

                    if (renameTarget?.id == ws.id) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BasicTextField(
                                value = renameText,
                                onValueChange = { renameText = it },
                                singleLine = true,
                                textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body),
                                cursorBrush = SolidColor(Palette.accent),
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .frame(1.dp, Palette.accent, Palette.background, radius = 8.dp)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            BracketAction(stringResource(R.string.workspaces_rename), Palette.accent) {
                                store.rename(ws.id, renameText).onSuccess {
                                    renameTarget = null
                                    errorMessage = null
                                }.onFailure { errorMessage = it.message }
                            }
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) {
                            BracketAction(stringResource(R.string.workspaces_switch), Palette.accent) {
                                when (val res = runtime.switchWorkspace(ws.id, manual = true)) {
                                    is WorkspaceSwitchResult.Failed -> errorMessage = res.reasons.joinToString("; ")
                                    else -> {
                                        errorMessage = null
                                        onDismiss()
                                    }
                                }
                            }
                        }
                        BracketAction(stringResource(R.string.workspaces_preview), Palette.foreground) {
                            preview = store.preview(ws.id, currentText, knownWidgets, knownApps)
                        }
                        BracketAction(stringResource(R.string.workspaces_clone), Palette.foreground) {
                            store.clone(ws.id, "${ws.name} copy", currentText).onFailure { errorMessage = it.message }
                        }
                        BracketAction(stringResource(R.string.workspaces_rename), Palette.foreground) {
                            renameTarget = ws
                            renameText = ws.name
                        }
                        if (workspaces.size > 1) {
                            BracketAction(stringResource(R.string.workspaces_delete), Palette.muted) {
                                store.delete(ws.id, currentText, runtime.currentHomePage()) { incoming ->
                                    runtime.widgets.home.applyWorkspaceLayout(incoming)
                                }.onFailure { errorMessage = it.message }
                            }
                        }
                    }
                }
            }

            preview?.let { p ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .frame(1.dp, Palette.accent, Palette.background, radius = 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BasicText("${p.name} (${p.pages}p, ${p.widgets.size}w, ${p.apps.size}a)", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body))
                    if (p.problems.isNotEmpty()) {
                        BasicText(p.problems.joinToString("\n"), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                }
            }

            BasicText(stringResource(R.string.workspaces_templates), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (tpl in WorkspaceStore.STARTER_TEMPLATES) {
                    BracketAction(tpl.name, Palette.foreground) {
                        store.createFromTemplate(tpl.id, tpl.name, currentText).onFailure { errorMessage = it.message }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            BasicText(stringResource(R.string.workspaces_rules_title), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            BasicTextField(
                value = ruleTarget,
                onValueChange = { ruleTarget = it },
                singleLine = true,
                textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body),
                cursorBrush = SolidColor(Palette.accent),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .frame(1.dp, Palette.muted, Palette.background, radius = 8.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BracketAction(stringResource(R.string.workspaces_rule_add_display), Palette.accent) {
                    store.addRule(activeId, WorkspaceRuleKind.EXTERNAL_DISPLAY, ruleTarget)
                    ruleTarget = ""
                }
                BracketAction(stringResource(R.string.workspaces_rule_add_device), Palette.accent) {
                    store.addRule(activeId, WorkspaceRuleKind.AUDIO_DEVICE, ruleTarget)
                    ruleTarget = ""
                }
            }
            for (rule in rules) {
                val targetName = workspaces.firstOrNull { it.id == rule.workspaceId }?.name ?: stringResource(R.string.workspaces_rule_missing)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        "${stringResource(rule.kind.labelRes())}:${rule.target.ifEmpty { "*" }} -> $targetName",
                        style = Mono.copy(color = if (rule.enabled) Palette.foreground else Palette.muted, fontSize = TextSize.Small),
                        modifier = Modifier.weight(1f).clickable { store.setRuleEnabled(rule.id, !rule.enabled) },
                    )
                    BracketAction(stringResource(R.string.workspaces_delete), Palette.muted) {
                        store.removeRule(rule.id)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SessionRestoreDialog(
    items: List<ResolvedRestoreItem>,
    onReopen: (List<ResolvedRestoreItem>) -> Unit,
    onSkip: () -> Unit,
) {
    val checked =
        remember(items) {
            mutableStateMapOf<String, Boolean>().apply {
                for (item in items) put(item.candidate.id, item.available && !item.alreadyOpen)
            }
        }
    OverlayPanel(stringResource(R.string.workspaces_restore_title), onSkip, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText(
                stringResource(R.string.workspaces_restore_intro),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            for (item in items) {
                val c = item.candidate
                val isChecked = checked[c.id] == true
                val statusLabel =
                    when {
                        !item.available -> item.unavailableReason ?: stringResource(R.string.workspaces_restore_unavailable)
                        item.alreadyOpen -> stringResource(R.string.workspaces_restore_open)
                        else -> stringResource(c.kind.labelRes())
                    }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = item.available) { checked[c.id] = !isChecked }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val mark = if (!item.available) "[x]" else if (isChecked) "[✓]" else "[ ]"
                    BasicText(
                        "$mark ${c.label}",
                        style = Mono.copy(color = if (item.available) Palette.foreground else Palette.muted, fontSize = TextSize.Body),
                        modifier = Modifier.weight(1f),
                    )
                    BasicText(
                        statusLabel,
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BracketAction(stringResource(R.string.workspaces_restore_reopen), Palette.accent) {
                    onReopen(items.filter { it.available && checked[it.candidate.id] == true })
                }
                BracketAction(stringResource(R.string.workspaces_restore_skip), Palette.muted, onClick = onSkip)
            }
        }
    }
}

private fun WorkspaceRuleKind.labelRes(): Int =
    when (this) {
        WorkspaceRuleKind.EXTERNAL_DISPLAY -> R.string.workspaces_rule_kind_display
        WorkspaceRuleKind.AUDIO_DEVICE -> R.string.workspaces_rule_kind_device
    }

private fun RestoreItemKind.labelRes(): Int =
    when (this) {
        RestoreItemKind.PROJECT -> R.string.workspaces_kind_project
        RestoreItemKind.APP -> R.string.workspaces_kind_app
        RestoreItemKind.DIRECTORY -> R.string.workspaces_kind_directory
        RestoreItemKind.EDITOR_FILE -> R.string.workspaces_kind_editor_file
    }
