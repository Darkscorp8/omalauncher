package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.framed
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

    DialogWindow(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${spec.name} · ${stringResource(R.string.widgets_connections_title)}", tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
            val hasPorts = outputs.isNotEmpty() || spec.program?.inputs?.isNotEmpty() == true
            if (!hasPorts && links.isEmpty()) {
                Text(stringResource(R.string.widgets_connections_none), tone = TextTone.Muted)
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
                            Modifier.fillMaxWidth().framed(line = FrameLine.None, fill = FrameFill.Surface, radius = 0.dp).padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(label, tone = TextTone.Foreground, size = TextSize.Body, verbatim = true)
                            if (!link.enabled && link.disabledReason == WidgetConnections.REASON_RESTORED) {
                                Text(stringResource(R.string.widgets_connections_restored), tone = TextTone.Danger, size = TextSize.Small)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                if (!link.enabled) {
                                    Button(stringResource(R.string.widgets_connections_reauthorize), variant = ButtonVariant.Primary, onClick = {
                                        connections.reauthorize(link.id)
                                        version++
                                    })
                                }
                                Button(stringResource(R.string.widgets_connections_disconnect), variant = ButtonVariant.Danger, onClick = {
                                    connections.disconnect(link.id)
                                    version++
                                })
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
                                    Modifier.fillMaxWidth().framed(line = FrameLine.None, fill = FrameFill.Surface, radius = 0.dp).padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "${out.name} → ${other.name}.${inp.name}",
                                        Modifier.weight(1f),
                                        tone = TextTone.Muted,
                                        size = TextSize.Body,
                                        verbatim = true,
                                    )
                                    if (senderOk && receiverOk) {
                                        Button(stringResource(R.string.widgets_connections_connect), variant = ButtonVariant.Primary, onClick = {
                                            connections.connect(spec.id, out.name, other.id, inp.name)
                                            version++
                                        })
                                    } else {
                                        Text(stringResource(R.string.widgets_permission_blocked), tone = TextTone.Danger, size = TextSize.Small)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(stringResource(R.string.widgets_usage_close), onClick = onDismiss)
            }
        }
    }
}
