package dev.omalauncher.ui.settings

import dev.omalauncher.ui.kit.ButtonRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.R
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.passesKeys
import dev.omalauncher.ui.takesPassedKeys

@Composable
internal fun RunningRow(runtime: Runtime) {
    val stopped = runtime.linuxStopped
    val running = runtime.linuxRunning
    var asked by remember { mutableStateOf(false) }
    val confirm = asked && running && !stopped
    Group(card = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.linux_session_title), size = TextSize.Item)
                    val status =
                        when {
                            stopped -> R.string.linux_session_stopped
                            running -> R.string.linux_session_running
                            else -> R.string.linux_session_starting
                        }
                    Text(
                        stringResource(status),
                        tone = if (running) TextTone.Positive else TextTone.Muted,
                        size = TextSize.Small,
                    )
                }
                val passed = Modifier.takesPassedKeys().passesKeys()
                when {
                    stopped -> Button(stringResource(R.string.linux_start), runtime::startLinux, passed, variant = ButtonVariant.Primary)
                    running && !confirm -> Button(stringResource(R.string.linux_stop), { asked = true }, passed, variant = ButtonVariant.Danger)
                }
            }
            if (confirm) {
                Text(stringResource(R.string.linux_stop_ask), tone = TextTone.Danger)
                Text(
                    stringResource(R.string.linux_stop_body),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
                ButtonRow {
                    Button(stringResource(R.string.linux_stop_confirm), {
                        asked = false
                        runtime.stopLinux()
                    }, Modifier.takesPassedKeys().passesKeys(), variant = ButtonVariant.Danger)
                    Button(stringResource(R.string.linux_cancel), { asked = false }, Modifier.passesKeys(), variant = ButtonVariant.Text)
                }
            }
        }
    }
}
