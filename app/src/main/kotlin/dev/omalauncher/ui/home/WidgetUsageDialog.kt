package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.runtime.WidgetUsage

@Composable
fun WidgetUsageDialog(
    name: String,
    usage: WidgetUsage?,
    onDismiss: () -> Unit,
) {
    DialogFrame(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(name, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title))
            if (usage == null) {
                BasicText(stringResource(R.string.widgets_usage_none), style = Mono.copy(color = Palette.muted))
            } else {
                BasicText(stringResource(R.string.widgets_usage_note), style = Mono.copy(color = Palette.muted))
                BasicText(
                    stringResource(R.string.widgets_usage_refresh, usage.refreshes, usage.refreshNanos / NANOS_PER_MS),
                    style = Mono.copy(fontSize = TextSize.Large),
                )
                BasicText(
                    stringResource(R.string.widgets_usage_trigger, usage.triggerRuns, usage.triggerNanos / NANOS_PER_MS),
                    style = Mono.copy(fontSize = TextSize.Large),
                )
                BasicText(
                    stringResource(R.string.widgets_usage_frame, usage.frameRuns, usage.frameNanos / NANOS_PER_MS),
                    style = Mono.copy(fontSize = TextSize.Large),
                )
                BasicText(stringResource(R.string.widgets_usage_guest, usage.guestRuns), style = Mono.copy(fontSize = TextSize.Large))
                BasicText(stringResource(R.string.widgets_usage_held, usage.heldRuns), style = Mono.copy(fontSize = TextSize.Large))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.widgets_usage_close), Palette.foreground, onClick = onDismiss)
            }
        }
    }
}

private const val NANOS_PER_MS = 1_000_000L
