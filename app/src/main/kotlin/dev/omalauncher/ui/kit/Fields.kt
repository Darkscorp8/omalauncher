package dev.omalauncher.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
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

sealed interface FieldFrame {
    data object Look : FieldFrame

    data object Dialog : FieldFrame

    data object Bare : FieldFrame

    data object Underline : FieldFrame

    data class Framed(
        val line: FrameLine,
        val fill: FrameFill,
        val radius: Dp,
    ) : FieldFrame
}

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
    placeholder: String? = null,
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
    placeholder: String? = null,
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
    Field(
        value = value,
        onValueChange = onValueChange,
        textStyle = Mono.copy(fontSize = look.textSize(textSize)),
        placeholder = placeholder,
        modifier = modifier.leavesUpDown().focusRequester(focus).fillMaxWidth(),
        framing = framing,
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(imeAction = imeAction, autoCorrectEnabled = autoCorrect),
        keyboardActions = KeyboardActions(onAny = { onAction?.invoke() }),
        trailing = trailing,
    )
}

@Composable
fun SecureField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    textSize: TextUnit = TextSize.Item,
    imeAction: ImeAction = ImeAction.Default,
    onAction: (() -> Unit)? = null,
    framing: FieldFrame = FieldFrame.Look,
) {
    val look = UiLook.current
    var focused by remember { mutableStateOf(false) }
    BasicSecureTextField(
        state = state,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.fieldDecoration(look, framing, focused),
        textStyle = Mono.copy(color = Palette.foreground, fontSize = look.textSize(textSize)),
        cursorBrush = SolidColor(Palette.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = imeAction),
        onKeyboardAction = onAction?.let { action -> KeyboardActionHandler { action() } },
        textObfuscationMode = TextObfuscationMode.Hidden,
        decorator = { inner ->
            Box {
                if (placeholder != null && state.text.isEmpty()) Text(placeholder, tone = TextTone.Muted, size = textSize)
                inner()
            }
        },
    )
}

@Composable
fun Field(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    textStyle: TextStyle,
    placeholder: String? = null,
    modifier: Modifier = Modifier,
    framing: FieldFrame = FieldFrame.Look,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onTextLayout: (TextLayoutResult) -> Unit = {},
    trailing: (@Composable RowScope.() -> Unit)? = null,
    verbatim: Boolean = false,
    placeholderColor: Color = Palette.muted,
) {
    val look = UiLook.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = singleLine,
        maxLines = maxLines,
        textStyle = textStyle,
        cursorBrush = SolidColor(Palette.accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        onTextLayout = onTextLayout,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.fieldDecoration(look, framing, focused),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).then(if (trailing == null) Modifier else Modifier.padding(end = look.space(10.dp)))) {
                    if (value.text.isEmpty() && placeholder != null) {
                        BasicText(look.label(placeholder, verbatim), style = textStyle.copy(color = placeholderColor), maxLines = maxLines)
                    }
                    inner()
                }
                trailing?.invoke(this)
            }
        },
    )
}

private fun Modifier.fieldDecoration(
    look: UiLook,
    framing: FieldFrame,
    focused: Boolean,
): Modifier =
    when (framing) {
        FieldFrame.Bare -> this
        FieldFrame.Underline -> underline(look, focused)
        FieldFrame.Dialog ->
            frame(0.dp, Color.Transparent, look.dialogFieldBackground, radius = look.dialogFieldCorners)
                .padding(horizontal = look.space(14.dp), vertical = look.space(12.dp))
        is FieldFrame.Framed ->
            framed(line = framing.line, fill = framing.fill, radius = framing.radius)
                .padding(horizontal = look.space(10.dp), vertical = look.space(8.dp))
        FieldFrame.Look ->
            when (look.fieldStyle) {
                FieldStyle.Underline -> underline(look, focused)
                FieldStyle.Filled ->
                    frame(0.dp, Color.Transparent, Palette.surface, radius = look.fieldCorners).padding(fieldPadding(look))
                FieldStyle.Outline ->
                    frame(1.dp, Palette.border, radius = look.fieldCorners).padding(fieldPadding(look))
            }
    }

private fun Modifier.underline(
    look: UiLook,
    focused: Boolean,
): Modifier =
    padding(vertical = look.space(6.dp)).drawBehind {
        val w = 1.dp.toPx()
        drawRect(if (focused) Palette.accent else Palette.border, Offset(0f, size.height - w), Size(size.width, w))
    }

private fun fieldPadding(look: UiLook) =
    PaddingValues(
        start = look.space(18.dp),
        end = look.space(8.dp),
        top = look.space(12.dp),
        bottom = look.space(12.dp),
    )
