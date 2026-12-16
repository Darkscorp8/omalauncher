package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import dev.omalauncher.widgets.TemporaryDuration

@Composable
fun TemporaryNoRoom(
    name: String,
    onPin: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Palette.background)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BasicText(stringResource(R.string.home_temporary_no_room, name), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Body))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            BracketAction(stringResource(R.string.home_temporary_pin), Palette.accent, onClick = onPin)
            BracketAction(stringResource(R.string.home_temporary_dismiss), Palette.red, onClick = onDismiss)
        }
    }
}

@Composable
fun TemporaryDurationDialog(
    name: String,
    onPick: (TemporaryDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogFrame(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(name, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title))
            BasicText(stringResource(R.string.home_temporary_choose), style = Mono.copy(color = Palette.muted))
            for (duration in TemporaryDuration.entries) {
                BracketAction(stringResource(durationLabel(duration)), Palette.accent) { onPick(duration) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.home_temporary_cancel), Palette.foreground, onClick = onDismiss)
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
