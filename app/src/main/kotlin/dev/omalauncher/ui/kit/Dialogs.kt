package dev.omalauncher.ui.kit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.omalauncher.R
import dev.omalauncher.theme.ButtonStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.holdsKeys
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
fun Confirm(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirm: String = stringResource(R.string.kit_confirm),
    cancel: String = stringResource(R.string.kit_cancel),
    danger: Boolean = false,
    tint: Color? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    DialogWindow(onDismiss) {
        DialogTitle(title, verbatim)
        BasicText(look.label(message, verbatim), style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Body)))
        DialogActions(
            cancel = cancel,
            onCancel = onDismiss,
            confirm = confirm,
            variant = if (danger) ButtonVariant.Danger else ButtonVariant.Primary,
            tint = tint,
            onConfirm = onConfirm,
        )
    }
}

@Composable
fun Input(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    initial: String = "",
    placeholder: String = "",
    message: String? = null,
    confirm: String = stringResource(R.string.kit_confirm),
    cancel: String = stringResource(R.string.kit_cancel),
    singleLine: Boolean = true,
    allowBlank: Boolean = false,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    val submit: () -> Unit = { if (allowBlank || field.text.isNotBlank()) onConfirm(field.text.trim()) }
    DialogWindow(onDismiss) {
        DialogTitle(title, verbatim)
        message?.let { BasicText(look.label(it, verbatim), style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Body))) }
        TextField(
            value = field,
            onValueChange = { field = it },
            placeholder = placeholder,
            textSize = TextSize.Large,
            framing = FieldFrame.Dialog,
            requestFocus = true,
            onAction = if (singleLine) submit else null,
            imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
            singleLine = singleLine,
        )
        DialogActions(cancel = cancel, onCancel = onDismiss, confirm = confirm, variant = ButtonVariant.Primary, tint = null, onConfirm = submit)
    }
}

@Composable
fun DialogWindow(
    onDismiss: () -> Unit,
    start: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = UiLook.current
    Dialog(onDismissRequest = onDismiss) {
        // Android lays a dialog window out left to right unless supportsRtl is set.
        LauncherDirection {
            Surface(
                Modifier
                    .fillMaxWidth()
                    .onKeyEvent { e ->
                        (e.key == Key.Escape).also { if (it && e.type == KeyEventType.KeyUp) onDismiss() }
                    }.holdsKeys(start),
                kind = SurfaceKind.Dialog,
            ) {
                Column(
                    Modifier.padding(look.space(20.dp)),
                    verticalArrangement = Arrangement.spacedBy(look.space(12.dp)),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun DialogTitle(
    text: String,
    verbatim: Boolean,
) {
    val look = UiLook.current
    BasicText(look.label(text, verbatim), style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Title)))
}

internal fun dialogButtonGap(style: ButtonStyle): Dp =
    when (style) {
        ButtonStyle.Bracket, ButtonStyle.Text -> 0.dp
        ButtonStyle.Outline, ButtonStyle.Filled, ButtonStyle.Tonal -> 8.dp
    }

@Composable
private fun DialogActions(
    cancel: String,
    onCancel: () -> Unit,
    confirm: String,
    variant: ButtonVariant,
    tint: Color?,
    onConfirm: () -> Unit,
) {
    val look = UiLook.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(look.space(dialogButtonGap(look.buttonStyle)), Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(cancel, onCancel, variant = ButtonVariant.Text)
        Button(confirm, onConfirm, variant = variant, tint = tint)
    }
}
