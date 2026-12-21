package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.system.Capabilities
import dev.omalauncher.system.CapabilityState
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.Banner
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.WidgetOrigin
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.WidgetPermissions
import dev.omalauncher.widgets.WidgetSpec
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp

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

    DialogWindow(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${spec.name} · ${stringResource(R.string.widgets_permissions_title)}", tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
            if (current.origin == WidgetOrigin.MIGRATED && !current.reviewed && !current.requested.isEmpty) {
                Banner(stringResource(R.string.widgets_permissions_migrated))
            }
            if (!pending.isEmpty) {
                Banner(stringResource(R.string.widgets_permissions_pending), tone = TextTone.Danger)
            }
            if (requested.isEmpty()) {
                Text(stringResource(R.string.widgets_permissions_none), tone = TextTone.Muted)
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
                    Button(stringResource(R.string.widgets_permissions_reviewed), onClick = { permissions.markReviewed(spec.id) }, variant = ButtonVariant.Primary)
                }
                if (requested.any { it !in current.granted } || !pending.isEmpty) {
                    Button(stringResource(R.string.widgets_permissions_approve_all), onClick = { permissions.approveAll(spec.id) }, variant = ButtonVariant.Primary)
                }
                if (current.granted.isNotEmpty()) {
                    Button(stringResource(R.string.widgets_permissions_revoke_all), onClick = { permissions.revokeAll(spec.id) }, variant = ButtonVariant.Danger)
                }
                if (onConnections != null) {
                    Button(stringResource(R.string.widgets_connections_title), onClick = onConnections)
                }
                Button(stringResource(R.string.widgets_usage_close), onClick = onDismiss)
            }
        }
    }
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
            Text(
                stringResource(permLabel(perm)),
                Modifier.weight(1f).padding(end = 8.dp),
                tone = if (granted) TextTone.Foreground else TextTone.Muted,
            )
            Button(
                stringResource(if (granted) R.string.widgets_permissions_revoke else R.string.widgets_permissions_allow),
                onClick = onToggle,
                variant = if (granted) ButtonVariant.Danger else ButtonVariant.Primary,
            )
        }
        if (perm == WidgetPermission.NETWORK) {
            val detail =
                when {
                    dynamicOrigins -> uiString(R.string.widgets_permissions_dynamic_origins)
                    origins.isNotEmpty() -> uiString(R.string.widgets_permissions_origins, origins.joinToString(", "))
                    else -> null
                }
            if (detail != null) {
                Text(detail, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
            }
        }
        if (perm == WidgetPermission.GUEST) {
            Text(stringResource(R.string.widgets_permissions_guest_note), tone = TextTone.Muted, size = TextSize.Small)
        }
        if (!platformOk) {
            Text(stringResource(R.string.widgets_permissions_platform_missing), tone = TextTone.Danger, size = TextSize.Small)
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
