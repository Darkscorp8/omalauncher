package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.runtime.WidgetUsage

@Composable
fun WidgetUsageDialog(
    name: String,
    usage: WidgetUsage?,
    onDismiss: () -> Unit,
) {
    DialogWindow(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(name, tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
            if (usage == null) {
                Text(stringResource(R.string.widgets_usage_none), tone = TextTone.Muted)
            } else {
                Text(stringResource(R.string.widgets_usage_note), tone = TextTone.Muted)
                Text(stringResource(R.string.widgets_usage_refresh, usage.refreshes, usage.refreshNanos / NANOS_PER_MS), size = TextSize.Large)
                Text(stringResource(R.string.widgets_usage_trigger, usage.triggerRuns, usage.triggerNanos / NANOS_PER_MS), size = TextSize.Large)
                Text(stringResource(R.string.widgets_usage_frame, usage.frameRuns, usage.frameNanos / NANOS_PER_MS), size = TextSize.Large)
                Text(stringResource(R.string.widgets_usage_guest, usage.guestRuns), size = TextSize.Large)
                Text(stringResource(R.string.widgets_usage_held, usage.heldRuns), size = TextSize.Large)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(stringResource(R.string.widgets_usage_close), onDismiss, variant = ButtonVariant.Secondary)
            }
        }
    }
}

private const val NANOS_PER_MS = 1_000_000L
