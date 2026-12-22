package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.ConsentDecision
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskProgress
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.LabelRow
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp

@Composable
fun ActivityScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val allTasks by runtime.taskCenter.tasks.collectAsState()
    val tasks = remember(allTasks) { allTasks.filter { it.kind != TaskKind.AGENT_RUN } }
    val grants by runtime.bridgeConsent.grants.collectAsState()
    val audit by runtime.bridgeConsent.audit.collectAsState()
    val automationEnabled by runtime.automationTokens.enabled.collectAsState()
    var lastToken by remember { mutableStateOf<String?>(null) }
    var mcpResult by remember { mutableStateOf<List<String>?>(null) }

    val waiting = tasks.filter { it.state == TaskState.WAITING_FOR_USER }
    val running = tasks.filter { it.state == TaskState.QUEUED || it.state == TaskState.RUNNING }
    val recent = tasks.filter { it.state.isTerminal }

    OverlayPanel(stringResource(R.string.activity_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tasks.isEmpty()) {
                Text(stringResource(R.string.activity_empty), tone = TextTone.Muted, size = TextSize.Small)
            } else {
                if (waiting.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.activity_section_waiting))
                    waiting.forEach { task -> TaskCard(runtime, task) }
                }
                if (running.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.activity_section_running))
                    running.forEach { task -> TaskCard(runtime, task) }
                }
                if (recent.isNotEmpty()) {
                    LabelRow(
                        Modifier.fillMaxWidth(),
                        label = { SectionHeader(stringResource(R.string.activity_section_recent)) },
                        control = {
                            Button(stringResource(R.string.activity_clear_finished), {
                                runtime.taskCenter.clearFinished()
                            }, variant = ButtonVariant.Text)
                        },
                    )
                    recent.forEach { task -> TaskCard(runtime, task) }
                }
            }

            Spacer(Modifier.height(4.dp))
            if (grants.isEmpty()) {
                SectionHeader(stringResource(R.string.activity_section_consent))
            } else {
                LabelRow(
                    Modifier.fillMaxWidth(),
                    label = { SectionHeader(stringResource(R.string.activity_section_consent)) },
                    control = {
                        Button(stringResource(R.string.activity_grants_clear), {
                            runtime.bridgeConsent.revokeAll()
                        }, variant = ButtonVariant.Danger)
                    },
                )
            }
            if (audit.isEmpty() && grants.isEmpty()) {
                Text(stringResource(R.string.activity_consent_empty), tone = TextTone.Muted, size = TextSize.Small)
            } else {
                Group(card = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        grants.forEach { g ->
                            val scope = if (g.scope == "*") "" else " (${g.scope})"
                            LabelRow(
                                Modifier.fillMaxWidth(),
                                label = { Text(consentOperation(g.operation) + scope, size = TextSize.Small, verbatim = true) },
                                control = {
                                    Button(stringResource(R.string.tasks_stop), {
                                        runtime.bridgeConsent.revoke(g.id)
                                    }, variant = ButtonVariant.Text)
                                },
                            )
                        }
                        audit.take(15).forEach { entry ->
                            val reason = if (entry.reason.isEmpty()) "" else " (${consentReason(entry.reason)})"
                            Text(
                                "${consentOperation(entry.operation)} · ${stringResource(entry.decision.label())}$reason",
                                tone = if (entry.decision == ConsentDecision.ALLOW) TextTone.Muted else TextTone.Danger,
                                size = TextSize.Small,
                                verbatim = true,
                            )
                        }
                    }
                }
            }

            SectionHeader(stringResource(R.string.activity_section_automation))
            Group(card = true) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.activity_automation_desc), tone = TextTone.Muted, size = TextSize.Small)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            stringResource(if (automationEnabled) R.string.activity_automation_disable else R.string.activity_automation_enable),
                            {
                                runtime.automationTokens.setEnabled(!automationEnabled)
                            },
                            variant = if (automationEnabled) ButtonVariant.Danger else ButtonVariant.Primary,
                        )
                        Button(stringResource(R.string.activity_automation_new_token), {
                            lastToken = runtime.automationTokens.createToken()
                        }, variant = ButtonVariant.Primary)
                    }
                    lastToken?.let { token ->
                        Text(
                            stringResource(R.string.activity_automation_token_hint, token),
                            tone = TextTone.Accent,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                    }
                }
            }

            if (runtime.agents.installed.isNotEmpty()) {
                SectionHeader(stringResource(R.string.activity_mcp_title))
                Group(card = true) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(stringResource(R.string.activity_mcp_connect), {
                            mcpResult = runtime.mcpConnector.connectInstalled()
                        }, variant = ButtonVariant.Primary)
                        mcpResult?.let { list ->
                            Text(uiString(R.string.activity_mcp_connected, list.joinToString()), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun consentOperation(operation: String): String = consentOperationLabel(operation)?.let { stringResource(it) } ?: operation

@Composable
private fun consentReason(reason: String): String = consentReasonLabel(reason)?.let { stringResource(it) } ?: reason

@Composable
internal fun TaskCard(
    runtime: Runtime,
    task: TaskRecord,
) {
    var expanded by remember(task.id) { mutableStateOf(false) }
    val waiting = task.state == TaskState.WAITING_FOR_USER
    val stateTone =
        when (task.state) {
            TaskState.WAITING_FOR_USER -> TextTone.Accent
            TaskState.FAILED, TaskState.INTERRUPTED -> TextTone.Danger
            else -> TextTone.Muted
        }
    Group(card = true) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val opensRun = task.kind == TaskKind.AGENT_RUN
            LabelRow(
                Modifier.fillMaxWidth(),
                label = {
                    BasicText(
                        task.title,
                        style = Mono,
                        modifier = if (opensRun) Modifier.clickable { runtime.taskCenter.open(task.id) } else Modifier,
                    )
                },
                control = { Text(stringResource(task.state.label()), tone = stateTone, size = TextSize.Small) },
            )
            if (waiting) {
                listOfNotNull(task.agentLine, task.prompt).filter { it.isNotBlank() }.forEach { line ->
                    Text(line, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                }
            }
            val request = task.request?.takeIf { waiting }
            if (request != null) {
                TaskRequestText(request, collapsible = true)
            } else {
                val subtitle =
                    buildString {
                        val p = task.progress
                        if (p is TaskProgress.Fraction && p.total > 0) {
                            append("${(p.current * 100) / p.total}% · ")
                        }
                        append(task.result ?: task.detail ?: "")
                        if (task.runLate) append(" (${stringResource(R.string.tasks_ran_late)})")
                    }.trim().trimEnd('·').trim()
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TaskAnswerButtons(runtime, task)
                if (task.state.isActive && task.canCancel) {
                    Button(stringResource(R.string.tasks_stop), {
                        runtime.taskCenter.cancel(task.id)
                    }, variant = ButtonVariant.Danger)
                }
                if (task.state.isTerminal) {
                    Button(stringResource(R.string.activity_rerun), {
                        runtime.taskCenter.rerun(task.id)
                    }, variant = ButtonVariant.Primary)
                }
                if (task.log.isNotEmpty()) {
                    Button(if (expanded) "-" else "+", {
                        expanded = !expanded
                    }, variant = ButtonVariant.Text)
                }
            }
            if (expanded && task.log.isNotEmpty()) {
                task.log.takeLast(8).forEach { line ->
                    Text(line, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                }
            }
        }
    }
}
