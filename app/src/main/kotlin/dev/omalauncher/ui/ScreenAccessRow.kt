package dev.omalauncher.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ScreenAgent
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone

@Composable
fun ScreenAccessRow(
    onText: String,
    offText: String,
    why: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val on = ScreenAgent.on
    val restricted = !on && RestrictedSettings.blocksAccessibility(Build.VERSION.SDK_INT, RestrictedSettings.source(context))
    val open: () -> Unit = { runCatching { context.startActivity(ScreenAgent.settings()) } }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = open)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                stringResource(if (on) R.string.gestures_lock_settings else R.string.gestures_lock_allow),
                open,
                Modifier.padding(end = 8.dp),
                variant = if (on) ButtonVariant.Text else ButtonVariant.Primary,
            )
            Text(
                if (on) onText else offText,
                tone = if (on) TextTone.Positive else TextTone.Muted,
                size = TextSize.Small,
            )
        }
        if (!on) {
            val notes = listOf(why) + if (restricted) listOf(stringResource(R.string.gestures_lock_restricted)) else emptyList()
            for (note in notes) {
                Text(
                    note,
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
            }
        }
    }
}
