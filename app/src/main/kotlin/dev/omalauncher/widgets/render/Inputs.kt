package dev.omalauncher.widgets.render

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.home.TileField
import dev.omalauncher.ui.kit.Field
import dev.omalauncher.ui.kit.FieldFrame
import dev.omalauncher.ui.kit.Slider
import dev.omalauncher.ui.leavesUpDown
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.textOrNull
import dev.omalauncher.widgets.lang.num
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun SliderNode(
    p: Props,
    mod: Modifier,
    sized: Boolean,
) {
    // Finite, or a step rounds NaN in at(), which throws.
    val min = p.observe("min")?.num()?.takeIf { it.isFinite() } ?: 0.0
    val max = (p.observe("max")?.num()?.takeIf { it.isFinite() } ?: 100.0).let { if (it <= min) min + 1 else it }
    val step = p.observe("step")?.num()?.takeIf { it > 0 }
    val live = p.observe("live")?.truthy == true
    val value = p.observe("value")?.num()
    val color = p.color("color") { Palette.themeAccent }
    val track = p.color("track") { Palette.surface }
    val onChange = p.el.handlers["onChange"]

    var held by remember { mutableStateOf<Double?>(null) }
    var touching by remember { mutableStateOf(false) }
    val sent = remember { arrayOfNulls<Double>(1) }
    LaunchedEffect(value) { if (!touching) held = null }
    LaunchedEffect(touching, held) {
        if (!touching && held != null) {
            delay(1500)
            held = null
        }
    }

    fun send(v: Double) {
        sent[0] = v
        onChange?.run(p.env, listOf(Num(v)))
    }

    fun sendIfNew(v: Double) {
        if (sent[0] != v) send(v)
    }

    Slider(
        value = held ?: value ?: min,
        range = min..max,
        onChange = { v ->
            held = v
            if (touching) sendIfNew(v) else send(v)
        },
        modifier =
            mod
                .then(if (sized) Modifier else Modifier.fillMaxWidth())
                .then(if (p.has("height") || p.has("size") || p.has("fill")) Modifier else Modifier.height(28.dp)),
        onDrag = { now ->
            if (now == null) {
                touching = false
            } else {
                if (!touching) {
                    touching = true
                    sent[0] = null
                }
                held = now
                if (live) sendIfNew(now)
            }
        },
        step = step,
        keys = onChange != null,
        color = color,
        track = track,
    )
}

@Composable
private fun Modifier.leavesFromEdgeLines(state: () -> Pair<TextLayoutResult?, TextRange>): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val (layout, selection) = state()
        val line = layout?.getLineForOffset(selection.end.coerceIn(0, layout.layoutInput.text.length))
        when (e.key) {
            Key.DirectionUp -> line == 0 && focusManager.moveFocus(FocusDirection.Up)
            Key.DirectionDown -> layout != null && line == layout.lineCount - 1 && focusManager.moveFocus(FocusDirection.Down)
            else -> false
        }
    }
}

@Composable
internal fun InputNode(
    p: Props,
    mod: Modifier,
    sized: Boolean,
) {
    val given = p.observe("text").textOrNull()
    val placeholder = p.observe("placeholder")?.toString().orEmpty()
    val clear = p.observe("clear")?.truthy == true
    val underline = p.observe("underline")?.truthy != false
    val password = p.observe("password")?.truthy == true
    val lines = if (password) 1 else p.observe("lines")?.num()?.toInt()?.coerceIn(1, 100) ?: 1
    val multiLine = lines > 1
    val color = p.color("color") { Palette.foreground }
    val style =
        WidgetMono.copy(fontFamily = fontFamily(p.observe("font"), p.inst)).let { mono ->
            p.observe("fontSize")?.num()?.let { mono.copy(fontSize = it.sp) } ?: mono
        }
    val onChange = p.el.handlers["onChange"]
    val onSubmit = p.el.handlers["onSubmit"]
    val focus = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    val claim = LocalLongPressClaim.current?.takeIf { LocalLongPress.current }
    val want = LocalInputFocus.current && p.observe("focus")?.truthy == true
    val requester = remember { FocusRequester() }
    LaunchedEffect(want) { if (want) requester.requestFocus() }

    val nodeKey = rowNodeKey(p.inst, p.el, LocalForKey.current)
    val rowFocus = LocalForRowFocus.current
    var field by remember(p.inst, nodeKey) {
        nodeKey?.let { p.inst.inputState(it, given.orEmpty()) } ?: mutableStateOf(TextFieldValue(given.orEmpty()))
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val tiles = LocalHomeTiles.current
    val tile = remember(tiles, p.inst.focusGeneration) { tiles?.let { TileField(p.inst) { focus.clearFocus() } } }
    DisposableEffect(tile) { onDispose { tile?.let { tiles?.unfocused(it) } } }
    LaunchedEffect(given) { if (given != null && given != field.text) field = TextFieldValue(given, TextRange(given.length)) }

    fun edit(v: TextFieldValue) {
        val changed = v.text != field.text
        field = v
        if (changed) onChange?.run(p.env, listOf(Str(v.text)))
    }

    fun submit() {
        onSubmit?.run(p.env, listOf(Str(field.text)))
        if (clear) edit(TextFieldValue(""))
        if (inputMode.inputMode != InputMode.Keyboard) focus.clearFocus()
    }

    key(multiLine) {
        Field(
            value = field,
            onValueChange = ::edit,
            textStyle = style.copy(color = color()),
            placeholder = placeholder,
            placeholderColor = Palette.themeMuted,
            verbatim = true,
            modifier =
                (if (sized) mod else mod.fillMaxWidth())
                    // Compose's BasicTextField consumes long-presses on Main before onLongPress can claim them (#454).
                    .then(
                        if (claim == null) {
                            Modifier
                        } else {
                            Modifier.pointerInput(claim) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    val held =
                                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                            while (true) {
                                                val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull
                                                if (!c.pressed || (c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull
                                            }
                                        } == null
                                    if (held) claim.claim()
                                }
                            }
                        },
                    )
                    .then(if (multiLine) Modifier.leavesFromEdgeLines { layout to field.selection } else Modifier.leavesUpDown())
                    // Compose's field of more lines takes a keyboard's Enter as a new line, never as the keyboard's action.
                    .onPreviewKeyEvent { e ->
                        val enter = multiLine && onSubmit != null && (e.key == Key.Enter || e.key == Key.NumPadEnter)
                        if (enter && e.type == KeyEventType.KeyDown) {
                            if (e.isShiftPressed) {
                                val sel = field.selection
                                edit(TextFieldValue(field.text.replaceRange(sel.min, sel.max, "\n"), TextRange(sel.min + 1)))
                            } else {
                                submit()
                            }
                        }
                        enter
                    }
                    .focusRequester(requester)
                    .onFocusChanged {
                        rowFocus?.invoke(it.isFocused)
                        tile?.let { t -> if (it.isFocused) tiles?.focused(t) else tiles?.unfocused(t) }
                    }
                    .then(if (underline) Modifier else Modifier.padding(vertical = 6.dp)),
            framing = if (underline) FieldFrame.Underline else FieldFrame.Bare,
            singleLine = !multiLine,
            maxLines = lines,
            onTextLayout = { layout = it },
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password else KeyboardType.Unspecified,
                    imeAction = if (onSubmit != null) ImeAction.Send else if (multiLine) ImeAction.Default else ImeAction.Done,
                ),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardActions = KeyboardActions(onAny = { submit() }),
        )
    }
}
