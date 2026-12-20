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
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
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
            Text(stringResource(R.string.workspaces_intro), tone = TextTone.Muted, size = TextSize.Small)

            errorMessage?.let { msg ->
                Text(msg, tone = TextTone.Accent, size = TextSize.Small, verbatim = true)
            }

            if (manualOverride) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        stringResource(R.string.workspaces_manual_override),
                        modifier = Modifier.weight(1f),
                        tone = TextTone.Accent,
                        size = TextSize.Small,
                    )
                    Button(stringResource(R.string.workspaces_clear_override), variant = ButtonVariant.Primary, onClick = {
                        store.clearManualOverride()
                        runtime.scheduleWorkspaceRuleEvaluation()
                    })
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
                            .framed(line = FrameLine.Muted, fill = FrameFill.Background, radius = 8.dp)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                )
                Button(stringResource(R.string.workspaces_new_from_current), variant = ButtonVariant.Primary, onClick = {
                    val res = store.createFromCurrent(newName, currentText, runtime.currentHomePage())
                    res.onSuccess {
                        newName = ""
                        errorMessage = null
                    }.onFailure { errorMessage = it.message }
                })
            }

            if (canUndoDelete) {
                Button(stringResource(R.string.workspaces_undo_delete), variant = ButtonVariant.Primary, onClick = {
                    store.undoDelete().onFailure { errorMessage = it.message }
                })
            }

            for (ws in workspaces) {
                val isActive = ws.id == activeId
                Column(
                    Modifier
                        .fillMaxWidth()
                        .framed(line = if (isActive) FrameLine.Accent else FrameLine.Muted, fill = FrameFill.Background, radius = 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        BasicText(
                            ws.name,
                            style = Mono.copy(color = if (isActive) Palette.accent else Palette.foreground, fontSize = TextSize.Item),
                        )
                        if (isActive) {
                            Text(stringResource(R.string.workspaces_active), tone = TextTone.Accent, size = TextSize.Small)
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
                                        .framed(line = FrameLine.Accent, fill = FrameFill.Background, radius = 8.dp)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            Button(stringResource(R.string.workspaces_rename), variant = ButtonVariant.Primary, onClick = {
                                store.rename(ws.id, renameText).onSuccess {
                                    renameTarget = null
                                    errorMessage = null
                                }.onFailure { errorMessage = it.message }
                            })
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!isActive) {
                            Button(stringResource(R.string.workspaces_switch), variant = ButtonVariant.Primary, onClick = {
                                when (val res = runtime.switchWorkspace(ws.id, manual = true)) {
                                    is WorkspaceSwitchResult.Failed -> errorMessage = res.reasons.joinToString("; ")
                                    else -> {
                                        errorMessage = null
                                        onDismiss()
                                    }
                                }
                            })
                        }
                        Button(stringResource(R.string.workspaces_preview), onClick = {
                            preview = store.preview(ws.id, currentText, knownWidgets, knownApps)
                        })
                        Button(stringResource(R.string.workspaces_clone), onClick = {
                            store.clone(ws.id, "${ws.name} copy", currentText).onFailure { errorMessage = it.message }
                        })
                        Button(stringResource(R.string.workspaces_rename), onClick = {
                            renameTarget = ws
                            renameText = ws.name
                        })
                        if (workspaces.size > 1) {
                            Button(stringResource(R.string.workspaces_delete), variant = ButtonVariant.Text, onClick = {
                                store.delete(ws.id, currentText, runtime.currentHomePage()) { incoming ->
                                    runtime.widgets.home.applyWorkspaceLayout(incoming)
                                }.onFailure { errorMessage = it.message }
                            })
                        }
                    }
                }
            }

            preview?.let { p ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .framed(line = FrameLine.Accent, fill = FrameFill.Background, radius = 10.dp)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("${p.name} (${p.pages}p, ${p.widgets.size}w, ${p.apps.size}a)", tone = TextTone.Accent, size = TextSize.Body, verbatim = true)
                    if (p.problems.isNotEmpty()) {
                        Text(p.problems.joinToString("\n"), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                    }
                }
            }

            Text(stringResource(R.string.workspaces_templates), tone = TextTone.Muted, size = TextSize.Small)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (tpl in WorkspaceStore.STARTER_TEMPLATES) {
                    Button(tpl.name, onClick = {
                        store.createFromTemplate(tpl.id, tpl.name, currentText).onFailure { errorMessage = it.message }
                    }, verbatim = true)
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.workspaces_rules_title), tone = TextTone.Muted, size = TextSize.Small)
            BasicTextField(
                value = ruleTarget,
                onValueChange = { ruleTarget = it },
                singleLine = true,
                textStyle = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body),
                cursorBrush = SolidColor(Palette.accent),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .framed(line = FrameLine.Muted, fill = FrameFill.Background, radius = 8.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(stringResource(R.string.workspaces_rule_add_display), variant = ButtonVariant.Primary, onClick = {
                    store.addRule(activeId, WorkspaceRuleKind.EXTERNAL_DISPLAY, ruleTarget)
                    ruleTarget = ""
                })
                Button(stringResource(R.string.workspaces_rule_add_device), variant = ButtonVariant.Primary, onClick = {
                    store.addRule(activeId, WorkspaceRuleKind.AUDIO_DEVICE, ruleTarget)
                    ruleTarget = ""
                })
            }
            for (rule in rules) {
                val targetName = workspaces.firstOrNull { it.id == rule.workspaceId }?.name ?: stringResource(R.string.workspaces_rule_missing)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    BasicText(
                        "${stringResource(rule.kind.labelRes())}:${rule.target.ifEmpty { "*" }} -> $targetName",
                        style = Mono.copy(color = if (rule.enabled) Palette.foreground else Palette.muted, fontSize = TextSize.Small),
                        modifier = Modifier.weight(1f).clickable { store.setRuleEnabled(rule.id, !rule.enabled) },
                    )
                    Button(stringResource(R.string.workspaces_delete), variant = ButtonVariant.Text, onClick = {
                        store.removeRule(rule.id)
                    })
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
            Text(stringResource(R.string.workspaces_restore_intro), tone = TextTone.Muted, size = TextSize.Small)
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
                    Text(statusLabel, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(stringResource(R.string.workspaces_restore_reopen), variant = ButtonVariant.Primary, onClick = {
                    onReopen(items.filter { it.available && checked[it.candidate.id] == true })
                })
                Button(stringResource(R.string.workspaces_restore_skip), onClick = onSkip, variant = ButtonVariant.Text)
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
