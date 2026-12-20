package dev.omalauncher.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.FieldStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.ClearTextButton
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.leavesUpDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

enum class FieldFrame { Look, Dialog, Bare }

@Composable
fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    onGo: () -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    TextField(
        value = query,
        onValueChange = onChange,
        placeholder = placeholder,
        modifier = modifier,
        imeAction = ImeAction.Go,
        onAction = onGo,
        trailing = { if (query.isNotEmpty()) ClearTextButton { onChange("") } },
    )
}

@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    textSize: TextUnit = TextSize.Item,
    imeAction: ImeAction = ImeAction.Done,
    autoCorrect: Boolean? = null,
    onAction: (() -> Unit)? = null,
    framing: FieldFrame = FieldFrame.Look,
    requestFocus: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
    singleLine: Boolean = true,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    TextField(
        value = field,
        onValueChange = {
            field = it
            onValueChange(it.text)
        },
        placeholder = placeholder,
        modifier = modifier,
        textSize = textSize,
        imeAction = imeAction,
        autoCorrect = autoCorrect,
        onAction = onAction,
        framing = framing,
        requestFocus = requestFocus,
        trailing = trailing,
        singleLine = singleLine,
    )
}

@Composable
fun TextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    textSize: TextUnit = TextSize.Item,
    imeAction: ImeAction = ImeAction.Done,
    autoCorrect: Boolean? = null,
    onAction: (() -> Unit)? = null,
    framing: FieldFrame = FieldFrame.Look,
    requestFocus: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
    singleLine: Boolean = true,
) {
    val look = UiLook.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(requestFocus) { if (requestFocus) focus.requestFocus() }
    val fontSize = look.textSize(textSize)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        textStyle = Mono.copy(fontSize = fontSize),
        cursorBrush = SolidColor(Palette.accent),
        keyboardOptions = KeyboardOptions(imeAction = imeAction, autoCorrectEnabled = autoCorrect),
        keyboardActions = KeyboardActions(onAny = { onAction?.invoke() }),
        modifier =
            modifier
                .leavesUpDown()
                .focusRequester(focus)
                .fillMaxWidth()
                .fieldDecoration(look, framing),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = look.space(10.dp))) {
                    if (value.text.isEmpty()) BasicText(placeholder, style = Mono.copy(color = Palette.muted, fontSize = fontSize))
                    inner()
                }
                trailing()
            }
        },
    )
}

private fun Modifier.fieldDecoration(
    look: UiLook,
    framing: FieldFrame,
): Modifier =
    when (framing) {
        FieldFrame.Bare -> this
        FieldFrame.Dialog ->
            frame(0.dp, Color.Transparent, look.dialogFieldBackground, radius = look.dialogFieldCorners)
                .padding(horizontal = look.space(14.dp), vertical = look.space(12.dp))
        FieldFrame.Look ->
            when (look.fieldStyle) {
                FieldStyle.Underline ->
                    drawBehind {
                        val w = 1.dp.toPx()
                        drawLine(Palette.border, Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w)
                    }.padding(vertical = look.space(10.dp))
                FieldStyle.Filled ->
                    frame(0.dp, Color.Transparent, Palette.surface, radius = look.fieldCorners).padding(fieldPadding(look))
                FieldStyle.Outline ->
                    frame(1.dp, Palette.border, radius = look.fieldCorners).padding(fieldPadding(look))
            }
    }

private fun fieldPadding(look: UiLook) =
    PaddingValues(
        start = look.space(18.dp),
        end = look.space(8.dp),
        top = look.space(12.dp),
        bottom = look.space(12.dp),
    )
