package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.Guard
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonRow
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.SwitchRow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.launch

@Composable
fun PrivacyScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    OverlayPanel(stringResource(R.string.privacy_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Group(stringResource(R.string.privacy_confirm)) {
                GuardRow(runtime, Guard.AGENTS, stringResource(R.string.privacy_agents), stringResource(R.string.privacy_agents_hint))
                GuardRow(runtime, Guard.HIDDEN_APPS, stringResource(R.string.privacy_hidden), stringResource(R.string.privacy_hidden_hint))
                if (!runtime.identity.available) Text(stringResource(R.string.privacy_no_lock), tone = TextTone.Muted)
            }
            Group(stringResource(R.string.privacy_hidden)) { HiddenAppsList(runtime) }
        }
    }
}

@Composable
private fun GuardRow(
    runtime: Runtime,
    guard: Guard,
    label: String,
    hint: String,
) {
    val scope = rememberCoroutineScope()
    SwitchRow(
        label = label,
        checked = runtime.identity.guards(guard),
        onCheckedChange = { on -> scope.launch { runtime.identity.setGuard(guard, on) } },
        onLabel = stringResource(R.string.style_on),
        offLabel = stringResource(R.string.style_off),
        subtitle = hint,
    )
}

@Composable
private fun HiddenAppsList(runtime: Runtime) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    if (!open) {
        NavRow(stringResource(R.string.privacy_hidden_open), onClick = { scope.launch { open = runtime.identity.passes(Guard.HIDDEN_APPS) } })
        return
    }
    val catalog = runtime.androidApps
    val apps = catalog.apps.filter { it in catalog.hidden }
    if (apps.isEmpty()) Text(stringResource(R.string.privacy_hidden_none), tone = TextTone.Muted)
    for (app in apps) {
        Column(Modifier.fillMaxWidth()) {
            Text(app.spoken, verbatim = true)
            ButtonRow {
                Button(stringResource(R.string.privacy_open), { catalog.open(app) }, variant = ButtonVariant.Primary)
                Button(stringResource(R.string.privacy_show_again), { catalog.hidden.show(app.key) })
            }
        }
    }
}
