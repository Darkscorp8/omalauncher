package dev.omalauncher.ui.home

import androidx.compose.ui.Alignment
import dev.omalauncher.ui.kit.ButtonRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.TemporaryDuration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import dev.omalauncher.ui.kit.screenBackground

@Composable
fun TemporaryNoRoom(
    name: String,
    onPin: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .screenBackground()
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(uiString(R.string.home_temporary_no_room, name), tone = TextTone.Muted, verbatim = true)
        ButtonRow(Modifier.fillMaxWidth(), align = Alignment.End) {
            Button(stringResource(R.string.home_temporary_pin), onPin, variant = ButtonVariant.Primary)
            Button(stringResource(R.string.home_temporary_dismiss), onDismiss, variant = ButtonVariant.Secondary)
        }
    }
}

@Composable
fun TemporaryDurationDialog(
    name: String,
    onPick: (TemporaryDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogWindow(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(name, tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
            Text(stringResource(R.string.home_temporary_choose), tone = TextTone.Muted)
            for (duration in TemporaryDuration.entries) {
                Button(stringResource(durationLabel(duration)), { onPick(duration) }, variant = ButtonVariant.Primary)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(stringResource(R.string.home_temporary_cancel), onDismiss, variant = ButtonVariant.Secondary)
            }
        }
    }
}

private fun durationLabel(duration: TemporaryDuration): Int =
    when (duration) {
        TemporaryDuration.FIVE_MINUTES -> R.string.home_temporary_5m
        TemporaryDuration.HALF_HOUR -> R.string.home_temporary_30m
        TemporaryDuration.TWO_HOURS -> R.string.home_temporary_2h
        TemporaryDuration.UNTIL_DONE -> R.string.home_temporary_until_done
    }
