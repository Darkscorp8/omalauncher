package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.WidgetConnections
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.WidgetPermissions
import dev.omalauncher.widgets.WidgetSpec

@Composable
fun WidgetConnectionsDialog(
    spec: WidgetSpec,
    specs: List<WidgetSpec>,
    connections: WidgetConnections,
    permissions: WidgetPermissions,
    onDismiss: () -> Unit,
) {
    var version by remember { mutableStateOf(0) }
    val changeTick by connections.changes.collectAsState(Unit)
    val links = remember(spec.id, version, changeTick) { connections.forWidget(spec.id) }
    val outputs = spec.program?.outputs.orEmpty()
    val byId = remember(specs) { specs.associateBy { it.id } }

    DialogFrame(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText(
                "${spec.name} · ${stringResource(R.string.widgets_connections_title)}",
                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title),
            )
            val hasPorts = outputs.isNotEmpty() || spec.program?.inputs?.isNotEmpty() == true
            if (!hasPorts && links.isEmpty()) {
                BasicText(
                    stringResource(R.string.widgets_connections_none),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body),
                )
            } else {
                Column(
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (link in links) {
                        val sourceName = byId[link.sourceId]?.name ?: link.sourceId
                        val targetName = byId[link.targetId]?.name ?: link.targetId
                        val label = "$sourceName.${link.sourcePort} → $targetName.${link.targetPort}"
                        Column(
                            Modifier.fillMaxWidth().background(Palette.surface).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BasicText(label, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Body))
                            if (!link.enabled && link.disabledReason == WidgetConnections.REASON_RESTORED) {
                                BasicText(
                                    stringResource(R.string.widgets_connections_restored),
                                    style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                if (!link.enabled) {
                                    BracketAction(stringResource(R.string.widgets_connections_reauthorize), Palette.accent) {
                                        connections.reauthorize(link.id)
                                        version++
                                    }
                                }
                                BracketAction(stringResource(R.string.widgets_connections_disconnect), Palette.red) {
                                    connections.disconnect(link.id)
                                    version++
                                }
                            }
                        }
                    }
                    for (out in outputs) {
                        val reqPerms = out.requires.mapNotNull(WidgetPermission::named).toSet()
                        val senderOk = reqPerms.all { permissions.allows(spec.id, it) }
                        for (other in specs) {
                            if (other.id == spec.id) continue
                            val receiverOk = reqPerms.all { permissions.allows(other.id, it) }
                            for (inp in other.program?.inputs.orEmpty()) {
                                val outKind = out.type?.kind
                                val inpKind = inp.type?.kind
                                if (outKind != null && inpKind != null && outKind != inpKind) continue
                                val already =
                                    links.any {
                                        it.sourceId == spec.id && it.sourcePort == out.name && it.targetId == other.id && it.targetPort == inp.name
                                    }
                                if (already) continue
                                Row(
                                    Modifier.fillMaxWidth().background(Palette.surface).padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(
                                        "${out.name} → ${other.name}.${inp.name}",
                                        Modifier.weight(1f),
                                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body),
                                    )
                                    if (senderOk && receiverOk) {
                                        BracketAction(stringResource(R.string.widgets_connections_connect), Palette.accent) {
                                            connections.connect(spec.id, out.name, other.id, inp.name)
                                            version++
                                        }
                                    } else {
                                        BasicText(
                                            stringResource(R.string.widgets_permission_blocked),
                                            style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.widgets_usage_close), Palette.foreground, onClick = onDismiss)
            }
        }
    }
}
