package dev.omalauncher.ui.home

import dev.omalauncher.ui.kit.ButtonRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.uiString
import dev.omalauncher.apps.initials
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp

@Composable
internal fun PinShortcutDialog(
    label: String,
    from: String?,
    /** Blocks; called off the main thread. */
    loadIcon: () -> ImageBitmap?,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val icon by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { loadIcon() } }
    DialogWindow(onDismiss) {
        Text(stringResource(R.string.store_pin_title), size = TextSize.Title)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            icon?.let { Image(it, label, Modifier.size(52.dp)) }
                ?: IconBadge(52.dp, FrameFill.Background) {
                    Text(initials(label), tone = TextTone.Accent, size = TextSize.Title, verbatim = true)
                }
            Column {
                BasicText(label, style = Mono.copy(fontSize = TextSize.Large), maxLines = 2, overflow = TextOverflow.Ellipsis)
                from?.let { Text(uiString(R.string.store_pin_from, it), tone = TextTone.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, verbatim = true) }
            }
        }
        ButtonRow(Modifier.fillMaxWidth(), align = Alignment.End) {
            Button(stringResource(R.string.store_cancel), onDismiss, variant = ButtonVariant.Text)
            Button(stringResource(R.string.store_add), onAdd, variant = ButtonVariant.Primary)
        }
    }
}
