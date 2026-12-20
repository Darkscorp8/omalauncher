package dev.omalauncher.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import androidx.compose.ui.window.PopupPositionProvider
import dev.omalauncher.linux.JobState
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.Icon
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.color
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.FieldFrame
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.MenuList
import dev.omalauncher.ui.kit.MenuRowSize
import dev.omalauncher.ui.kit.Scrim
import dev.omalauncher.ui.kit.SearchField as KitSearchField
import dev.omalauncher.ui.kit.Segmented
import dev.omalauncher.ui.kit.TextField
import dev.omalauncher.ui.kit.cardFill
import dev.omalauncher.ui.kit.screenPanel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
fun OverlayPanel(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    contentWidth: Dp = Dp.Unspecified,
    onBack: (() -> Unit)? = LocalPanelBack.current,
    scrollsUnderBars: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val close = remember { FocusRequester() }
    Scrim(Modifier.focusProperties { canFocus = false }.clickable(onClick = onDismiss)) {
        Box(Modifier.fillMaxSize().panelInsets()) {
            PanelFrame(
                onClose = onDismiss.takeIf { onBack == null },
                modifier = Modifier.pointerInput(Unit) { detectTapGestures { } }.holdsKeys(start = close),
                closeFocus = close,
                scrollsUnderBars = scrollsUnderBars,
                title = { BackTitle(title, onBack) },
                actions = {
                    actions()
                    if (onBack != null) {
                        Symbol(
                            Glyph.Close,
                            Color.Transparent,
                            Modifier.layout { m, c -> m.measure(c).let { p -> layout(0, p.height) {} } }.padding(8.dp),
                            TextSize.Title,
                        )
                    }
                },
                contentWidth = contentWidth,
                content = content,
            )
        }
    }
}

@Composable
fun PanelFrame(
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    closeFocus: FocusRequester? = null,
    title: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    contentWidth: Dp = Dp.Unspecified,
    scrollsUnderBars: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val wrap = LauncherStyle.panelsWrapScreen
    val underBars = wrap && scrollsUnderBars
    val barsBelowKeyboard = WindowInsets.navigationBars.exclude(WindowInsets.ime).only(WindowInsetsSides.Bottom)
    val scrollEnd = PaddingValues(bottom = barsBelowKeyboard.asPaddingValues().calculateBottomPadding() + PanelPadding)
    Column(
        modifier
            .fillMaxSize()
            .screenPanel(if (underBars) WindowInsets.safeDrawing.exclude(barsBelowKeyboard) else WindowInsets.safeDrawing)
            .padding(start = PanelPadding, end = PanelPadding, top = if (wrap) 0.dp else PanelPadding, bottom = if (underBars) 0.dp else PanelPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { title() }
            actions()
            if (onClose != null) {
                val focus = closeFocus?.let { Modifier.focusRequester(it) } ?: Modifier
                Symbol(Glyph.Close, TextTone.Danger, focus.clickable(onClick = onClose).padding(8.dp), TextSize.Title)
            }
        }
        Spacer(Modifier.height(8.dp))
        CompositionLocalProvider(LocalPanelScrollEnd provides if (underBars) scrollEnd else PaddingValues()) {
            if (contentWidth == Dp.Unspecified) {
                content()
            } else {
                Column(Modifier.weight(1f).widthIn(max = contentWidth).fillMaxWidth().align(Alignment.CenterHorizontally), content = content)
            }
        }
    }
}

val LocalPanelScrollEnd = compositionLocalOf { PaddingValues() }

@Composable
fun PanelTitle(text: String) = Text(text, tone = TextTone.Accent, size = TextSize.Title, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.SearchField",
    replaceWith = ReplaceWith("SearchField(query, onChange, onGo, placeholder)", "dev.omalauncher.ui.kit.SearchField"),
)
@Composable
fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    onGo: () -> Unit,
    placeholder: String,
) {
    KitSearchField(query, onChange, onGo, placeholder)
}

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.TextField with framing = FieldFrame.Bare",
    replaceWith = ReplaceWith(
        "TextField(value, onValueChange, hint, textSize = TextSize.Title, imeAction = ImeAction.Search, autoCorrect = autoCorrect, onAction = onSearch, framing = FieldFrame.Bare, requestFocus = true)",
        "dev.omalauncher.ui.kit.TextField",
        "dev.omalauncher.ui.kit.FieldFrame",
    ),
)
@Composable
fun PanelSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    onSearch: () -> Unit = {},
    autoCorrect: Boolean? = null,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = hint,
        textSize = TextSize.Title,
        imeAction = ImeAction.Search,
        autoCorrect = autoCorrect,
        onAction = onSearch,
        framing = FieldFrame.Bare,
        requestFocus = true,
    )
}

val LocalPanelBack = compositionLocalOf<(() -> Unit)?> { null }

@Composable
fun BackTitle(
    text: String,
    onBack: (() -> Unit)?,
) {
    if (onBack == null) return PanelTitle(text)
    Row(Modifier.clickable(onClick = onBack).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        // The font subset has no left chevron; the right one turned around is the same shape.
        Symbol(Glyph.ChevronRight, TextTone.Accent, Modifier.padding(end = 6.dp).rotate(180f), TextSize.Title)
        PanelTitle(text)
    }
}

@Composable
fun PanelIcon(
    icon: Painter,
    description: String,
    rotation: Float = 0f,
    onClick: () -> Unit,
) {
    Box(Modifier.clip(CircleShape).clickable(onClick = onClick).padding(6.dp)) {
        Icon(icon, description, Modifier.size(20.dp).rotate(rotation), tone = TextTone.Muted)
    }
}

@Composable
fun ClearTextButton(onClear: () -> Unit) {
    Box(
        Modifier
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minHeight = 0))
                layout(p.width, 0) { p.placeRelative(0, -p.height / 2) }
            }.clip(CircleShape)
            .clickable(onClick = onClear)
            .padding(6.dp),
    ) {
        Icon(Icons.Close, stringResource(R.string.home_clear_text), Modifier.size(20.dp), tone = TextTone.Muted)
    }
}

@Composable
fun RefreshButton(
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    Box(Modifier.clip(CircleShape).clickable(enabled = !loading, onClick = onRefresh).padding(6.dp)) {
        val turn =
            if (loading) {
                val angle by rememberInfiniteTransition(label = "refresh")
                    .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "turn")
                Modifier.graphicsLayer { rotationZ = angle }
            } else {
                Modifier
            }
        Icon(
            Icons.Refresh,
            stringResource(if (loading) R.string.home_refreshing else R.string.home_refresh),
            Modifier.size(20.dp).then(turn),
            tone = if (loading) TextTone.Accent else TextTone.Muted,
        )
    }
}

val PanelPadding = 12.dp

fun Modifier.bleed(gutter: Dp) =
    layout { measurable, constraints ->
        val extra = gutter.roundToPx() * 2
        val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
        layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
    }

fun Modifier.card(
    padding: Dp = 14.dp,
    onClick: (() -> Unit)? = null,
): Modifier =
    fillMaxWidth()
        .then(UiLook.current.cardFill())
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(padding)

/**
 * Compose can't lay out a line wider than about 16M px, which a 1 MB widget's one-line data string can be: lines are
 * cut at [MAX_CODE_LINE].
 */
@Composable
fun CodeBlock(text: String) =
    LeftToRight {
        BasicText(remember(text) { text.cutLongLines() }, Modifier.fillMaxWidth().framed(line = FrameLine.None, fill = FrameFill.Surface, radius = 0.dp).horizontalScroll(rememberScrollState()).keyScrolled().padding(6.dp), style = MonoLtr.copy(fontSize = TextSize.Small))
    }

private const val MAX_CODE_LINE = 10_000

private fun String.cutLongLines(): String =
    if (lineSequence().none { it.length > MAX_CODE_LINE }) this else lineSequence().joinToString("\n") { if (it.length > MAX_CODE_LINE) it.take(MAX_CODE_LINE) + "…" else it }

val BelowAnchorStart: PopupPositionProvider = BelowAnchor(end = false)

val BelowAnchorEnd: PopupPositionProvider = BelowAnchor(end = true)

private class BelowAnchor(
    private val end: Boolean,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        (if (end == (layoutDirection == LayoutDirection.Ltr)) anchorBounds.right - popupContentSize.width else anchorBounds.left)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
        (anchorBounds.bottom + 8).coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0)),
    )
}

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.Menu with MenuEntry.Item",
    replaceWith = ReplaceWith(
        "Menu(options.map { MenuEntry.Item(label(it), onClick = { onPick(it) }, current = it == selected) }, onDismiss, position, markerColumn = true)",
        "dev.omalauncher.ui.kit.Menu",
        "dev.omalauncher.ui.kit.MenuEntry",
    ),
)
@Composable
fun <T> ChoicePopup(
    options: List<T>,
    selected: T?,
    position: PopupPositionProvider,
    onDismiss: () -> Unit,
    onPick: (T) -> Unit,
    label: (T) -> String,
    minWidth: Dp = 180.dp,
    sublabel: ((T) -> String?)? = null,
    enabled: (T) -> Boolean = { true },
    icon: ((T) -> ImageBitmap?)? = null,
    verbatim: Boolean = false,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    Menu(
        entries =
            options.map { option ->
                MenuEntry.Item(
                    label = label(option),
                    onClick = { onPick(option) },
                    sublabel = sublabel?.invoke(option),
                    current = option == selected,
                    enabled = enabled(option),
                    leading = icon?.let { picture -> menuPicture(picture(option)) },
                    verbatim = verbatim,
                )
            },
        onDismiss = onDismiss,
        position = position,
        minWidth = minWidth,
        markerColumn = true,
        footer = footer,
    )
}

private fun menuPicture(picture: ImageBitmap?): @Composable () -> Unit = { MenuPicture(picture) }

@Composable
private fun MenuPicture(picture: ImageBitmap?) {
    Box(Modifier.size(24.dp)) {
        picture?.let { Icon(it, null, Modifier.size(24.dp), tone = if (LauncherStyle.monochromeIcons) TextTone.Accent else null) }
    }
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
) = SectionHeader(text, modifier)

@Composable
fun Symbol(
    glyph: String,
    tone: TextTone,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextSize.Body,
) = Symbol(glyph, tone.color(), modifier, fontSize)

@Composable
fun Symbol(
    glyph: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextSize.Body,
) {
    val turned = glyph == Glyph.ChevronRight && LocalLayoutDirection.current == LayoutDirection.Rtl
    val shown = if (turned) modifier.scale(scaleX = -1f, scaleY = 1f) else modifier
    val pixel = Glyph.PIXEL[glyph]
    if (LauncherStyle.pixelIcons && pixel != null) return PixelMark(pixel, color, shown, fontSize)
    BasicText(glyph, shown, style = Mono.copy(color = color, fontSize = fontSize, fontFamily = NerdSymbols))
}

@Composable
private fun PixelMark(
    pixel: String,
    color: Color,
    modifier: Modifier,
    fontSize: TextUnit,
) {
    val side = with(LocalDensity.current) { fontSize.toDp() } * 1.2f
    Image(rememberPixelPainter(pixel), null, modifier.size(side), colorFilter = ColorFilter.tint(color))
}

@Composable
fun Mark(
    text: String,
    pixel: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextSize.Body,
) {
    if (LauncherStyle.pixelIcons) return PixelMark(pixel, color, modifier, fontSize)
    BasicText(text, modifier, style = Mono.copy(color = color, fontSize = fontSize))
}

@Composable
fun Mark(
    text: String,
    pixel: String,
    tone: TextTone,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextSize.Body,
) = Mark(text, pixel, tone.color(), modifier, fontSize)

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.Button",
    replaceWith = ReplaceWith("Button(label, onClick, modifier, tint = color)", "dev.omalauncher.ui.kit.Button"),
)
@Composable
fun BracketAction(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(label, onClick, modifier, tint = color)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActionsRow(
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(content, { FlowRow(horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically, content = actions) }),
        modifier = modifier,
    ) { (contentPart, actionsPart), constraints ->
        val width = constraints.maxWidth
        val buttons = actionsPart.first().measure(Constraints(maxWidth = width))
        val text = contentPart.first()
        if (width - buttons.width >= text.minIntrinsicWidth(Constraints.Infinity)) {
            val placed = text.measure(Constraints.fixedWidth(width - buttons.width))
            val height = maxOf(placed.height, buttons.height)
            layout(width, height) {
                placed.placeRelative(0, (height - placed.height) / 2)
                buttons.placeRelative(width - buttons.width, (height - buttons.height) / 2)
            }
        } else {
            val placed = text.measure(Constraints.fixedWidth(width))
            layout(width, placed.height + buttons.height) {
                placed.placeRelative(0, 0)
                buttons.placeRelative(width - buttons.width, placed.height)
            }
        }
    }
}

/** pacman's and mise's errors, mise's ✗, a shell's "not found". */
private val ERROR_LINE = Regex("""(?i)\berror\b|✗|\bfailed\b|not found|no space left|permission denied""")

@Composable
fun JobLog(
    state: JobState,
) {
    val log =
        when (state) {
            is JobState.Working -> state.log
            is JobState.Failed -> listOf(stringResource(R.string.home_job_failed)) + state.log
            JobState.Idle -> return
        }
    if (log.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(6.dp))
    val tone = if (state is JobState.Failed) TextTone.Danger else TextTone.Muted
    val toggle = stringResource(if (expanded) R.string.home_job_less else R.string.home_job_whole_log)
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = toggle) { expanded = !expanded }) {
        if (expanded) {
            log.forEachIndexed { i, line ->
                val failure = state is JobState.Failed && (i == 0 || ERROR_LINE.containsMatchIn(line))
                Text(line, tone = if (failure) TextTone.Danger else TextTone.Muted, size = TextSize.Small, verbatim = true)
            }
        } else {
            for (line in log.takeLast(4)) Text(line, tone = tone, size = TextSize.Small, maxLines = if (state is JobState.Failed) 3 else 1, overflow = TextOverflow.Ellipsis, verbatim = true)
        }
    }
    if (!expanded && (log.size > 4 || state is JobState.Failed)) Button(toggle, { expanded = true }, variant = ButtonVariant.Primary)
    if (expanded) {
        val context = LocalContext.current
        Row {
            Button(stringResource(R.string.home_job_copy), {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", log.joinToString("\n")))
            }, variant = ButtonVariant.Primary)
            Button(toggle, { expanded = false }, variant = ButtonVariant.Text)
        }
    }
}

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.MenuList",
    replaceWith =
        ReplaceWith(
            "MenuList(items.map { MenuEntry.Item(it.first, it.second) }, onDismiss, MenuRowSize(horizontal = 18.dp, vertical = itemPadding, text = TextSize.Item, glyph = TextSize.Item), Modifier.width(IntrinsicSize.Max).widthIn(min = minWidth).framed(line = FrameLine.Accent, width = 2.dp, fill = FrameFill.Background, radius = 16.dp).padding(vertical = 6.dp), top)",
            "dev.omalauncher.ui.kit.MenuList",
            "dev.omalauncher.ui.kit.MenuEntry",
            "dev.omalauncher.ui.kit.MenuRowSize",
        ),
)
@Composable
fun MenuItems(
    items: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    minWidth: Dp,
    itemPadding: Dp,
    top: @Composable ColumnScope.() -> Unit = {},
) {
    MenuList(
        items.map { (label, action) -> MenuEntry.Item(label, action) },
        onDismiss,
        MenuRowSize(horizontal = 18.dp, vertical = itemPadding, text = TextSize.Item, glyph = TextSize.Item),
        Modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = minWidth)
            .framed(line = FrameLine.Accent, width = 2.dp, fill = FrameFill.Background, radius = 16.dp)
            .padding(vertical = 6.dp),
        top,
    )
}

fun Modifier.panelInsets(): Modifier = if (LauncherStyle.panelsWrapScreen) this else safeDrawingPadding().padding(PanelGap)

@Deprecated(
    message = "Use dev.omalauncher.ui.kit.Segmented",
    replaceWith = ReplaceWith("Segmented(options, selected, onSelect)", "dev.omalauncher.ui.kit.Segmented"),
)
@Composable
internal fun Segments(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Segmented(options, selected, onSelect)
}
