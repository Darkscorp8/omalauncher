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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.system.Capabilities
import dev.omalauncher.system.CapabilityState
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.WidgetOrigin
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.WidgetPermissions
import dev.omalauncher.widgets.WidgetSpec

@Composable
fun WidgetPermissionsDialog(
    spec: WidgetSpec,
    permissions: WidgetPermissions,
    capabilities: Capabilities,
    onConnections: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val decision by remember(spec.id) { permissions.observeDecision(spec.id) }.collectAsState(permissions.decision(spec.id))
    val current = decision ?: WidgetPermissions.Decision(spec.id)
    val requested = current.requested.permissions.sortedBy { it.ordinal }
    val pending = current.pending()

    DialogFrame(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText(
                "${spec.name} · ${stringResource(R.string.widgets_permissions_title)}",
                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title),
            )
            if (current.origin == WidgetOrigin.MIGRATED && !current.reviewed && !current.requested.isEmpty) {
                Banner(stringResource(R.string.widgets_permissions_migrated), Palette.accent)
            }
            if (!pending.isEmpty) {
                Banner(stringResource(R.string.widgets_permissions_pending), Palette.red)
            }
            if (requested.isEmpty()) {
                BasicText(stringResource(R.string.widgets_permissions_none), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body))
            } else {
                Column(
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (perm in requested) {
                        val granted = perm in current.granted
                        val platformOk = perm.capability?.let { capabilities.read(it).state == CapabilityState.AVAILABLE } ?: true
                        PermissionRow(
                            perm = perm,
                            granted = granted,
                            platformOk = platformOk,
                            origins = current.requested.origins,
                            dynamicOrigins = current.requested.dynamicOrigins,
                            onToggle = { permissions.setPermission(spec.id, perm, !granted) },
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (current.origin == WidgetOrigin.MIGRATED && !current.reviewed && !current.requested.isEmpty) {
                    BracketAction(stringResource(R.string.widgets_permissions_reviewed), Palette.accent) {
                        permissions.markReviewed(spec.id)
                    }
                }
                if (requested.any { it !in current.granted } || !pending.isEmpty) {
                    BracketAction(stringResource(R.string.widgets_permissions_approve_all), Palette.accent) {
                        permissions.approveAll(spec.id)
                    }
                }
                if (current.granted.isNotEmpty()) {
                    BracketAction(stringResource(R.string.widgets_permissions_revoke_all), Palette.red) {
                        permissions.revokeAll(spec.id)
                    }
                }
                if (onConnections != null) {
                    BracketAction(stringResource(R.string.widgets_connections_title), Palette.foreground, onClick = onConnections)
                }
                BracketAction(stringResource(R.string.widgets_usage_close), Palette.foreground, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun Banner(
    text: String,
    color: androidx.compose.ui.graphics.Color,
) {
    BasicText(
        text,
        Modifier.fillMaxWidth().background(color.copy(alpha = 0.12f)).padding(8.dp),
        style = Mono.copy(color = color, fontSize = TextSize.Small),
    )
}

@Composable
private fun PermissionRow(
    perm: WidgetPermission,
    granted: Boolean,
    platformOk: Boolean,
    origins: Set<String>,
    dynamicOrigins: Boolean,
    onToggle: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                stringResource(permLabel(perm)),
                Modifier.weight(1f).padding(end = 8.dp),
                style = Mono.copy(color = if (granted) Palette.foreground else Palette.muted, fontSize = TextSize.Body),
            )
            BracketAction(
                stringResource(if (granted) R.string.widgets_permissions_revoke else R.string.widgets_permissions_allow),
                if (granted) Palette.red else Palette.accent,
                onClick = onToggle,
            )
        }
        if (perm == WidgetPermission.NETWORK) {
            val detail =
                when {
                    dynamicOrigins -> stringResource(R.string.widgets_permissions_dynamic_origins)
                    origins.isNotEmpty() -> stringResource(R.string.widgets_permissions_origins, origins.joinToString(", "))
                    else -> null
                }
            if (detail != null) {
                BasicText(detail, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        if (perm == WidgetPermission.GUEST) {
            BasicText(
                stringResource(R.string.widgets_permissions_guest_note),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
        if (!platformOk) {
            BasicText(
                stringResource(R.string.widgets_permissions_platform_missing),
                style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
            )
        }
    }
}

private fun permLabel(perm: WidgetPermission): Int =
    when (perm) {
        WidgetPermission.LOCATION -> R.string.widgets_perm_location
        WidgetPermission.CALENDAR -> R.string.widgets_perm_calendar
        WidgetPermission.CALLS -> R.string.widgets_perm_calls
        WidgetPermission.SMS -> R.string.widgets_perm_sms
        WidgetPermission.NOTIFICATIONS -> R.string.widgets_perm_notifications
        WidgetPermission.AIRPODS -> R.string.widgets_perm_airpods
        WidgetPermission.SPEECH -> R.string.widgets_perm_speech
        WidgetPermission.CLIPBOARD -> R.string.widgets_perm_clipboard
        WidgetPermission.APPS -> R.string.widgets_perm_apps
        WidgetPermission.NETWORK -> R.string.widgets_perm_network
        WidgetPermission.FILES -> R.string.widgets_perm_files
        WidgetPermission.STORAGE -> R.string.widgets_perm_storage
        WidgetPermission.GUEST -> R.string.widgets_perm_guest
    }
