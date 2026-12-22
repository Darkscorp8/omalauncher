package dev.omalauncher.ui.kit

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import dev.omalauncher.theme.NavigationLayout
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.TextAlignEnd
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import dev.omalauncher.theme.PanelStyle
import androidx.compose.ui.text.font.FontWeight
import dev.omalauncher.theme.GroupStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.dp

@Composable
fun Group(
    title: String? = null,
    modifier: Modifier = Modifier,
    card: Boolean = false,
    cardPadding: Dp = 14.dp,
    selected: Boolean? = null,
    verbatim: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val look = UiLook.current
    val padding =
        if (card) {
            PaddingValues(cardPadding)
        } else {
            PaddingValues(horizontal = look.space(14.dp), vertical = look.space(6.dp))
        }
    val frame = if (selected != null) GroupFrame.Outlined else groupFrame(look.groupStyle, card)
    val cardRows = rowsTakeCardPadding(card, frame)
    val gap = if (cardRows) look.space(8.dp) else 0.dp
    val tap = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    val inset = when (frame) {
        GroupFrame.Card, GroupFrame.Outlined -> Modifier.padding(padding)
        else -> Modifier
    }
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionHeader(title, verbatim = verbatim)
        Column(
            look.groupModifier(frame, selected).then(tap).fillMaxWidth().then(inset),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            CompositionLocalProvider(LocalCardRows provides cardRows) {
                if (look.rowDividers) DividedRows(gap, content) else content()
            }
        }
    }
}

private val LocalCardRows = compositionLocalOf { false }

@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    BasicText(
        look.label(text, verbatim),
        modifier.padding(top = look.space(12.dp), bottom = look.space(4.dp)),
        style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Body)),
    )
}

internal class NavigationItem(
    val title: String,
    val icon: Painter,
    val detail: String? = null,
    val modifier: Modifier = Modifier,
    val menu: (@Composable (() -> Unit) -> Unit)? = null,
    val onClick: () -> Unit,
)

internal fun tilesFit(width: Int, gap: Int, inset: Int, widestLabel: Int): Boolean =
    width >= gap + 2 * (widestLabel + 2 * inset)

@Composable
internal fun NavigationGroup(items: List<NavigationItem>, allowPairs: Boolean = true) {
    val look = UiLook.current
    val tileCandidates = look.navigation == NavigationLayout.Tiles && allowPairs &&
        items.isNotEmpty() && items.size % 2 == 0 && items.none { it.menu != null || it.detail != null }
    if (!tileCandidates) {
        NavigationList(items, look)
        return
    }
    val measurer = rememberTextMeasurer()
    val gap = look.space(8.dp)
    val inset = look.space(10.dp)
    val style = Mono.copy(fontSize = look.textSize(TextSize.Item), fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widest = items.maxOf { measurer.measure(look.label(it.title), style).size.width }
        val fits = with(LocalDensity.current) {
            tilesFit(constraints.maxWidth, gap.roundToPx(), inset.roundToPx(), widest) && maxWidth >= 220.dp * fontScale
        }
        if (!fits) {
            NavigationList(items, look)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                for (pair in items.chunked(2)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (item in pair) {
                            Column(
                                Modifier.weight(1f).then(item.modifier).then(look.cardFill())
                                    .clickable(role = Role.Button, onClick = item.onClick)
                                    .padding(horizontal = inset, vertical = look.space(9.dp)),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(item.icon, null, Modifier.size(24.dp), tone = TextTone.Accent)
                                BasicText(look.label(item.title), style = style)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationList(items: List<NavigationItem>, look: UiLook) {
    Group(card = look.navigation == NavigationLayout.Classic && items.any { it.detail != null }, cardPadding = look.space(8.dp)) {
        for (item in items) NavigationRow(item, look)
    }
}

@Composable
private fun NavigationRow(item: NavigationItem, look: UiLook) {
    val layout = look.navigation
    val pixel = layout == NavigationLayout.Pixel
    val metro = layout == NavigationLayout.Metro
    var open by remember(item.title) { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val pressed by source.collectIsPressedAsState()
    val active = focused || open || pressed
    val focus = when {
        !active -> Modifier
        pixel -> Modifier.pixelFrame(Palette.accent, Palette.accent.copy(alpha = 0.14f))
        else -> Modifier.background(Palette.accent.copy(alpha = 0.1f), look.shape(look.controlCorners))
    }
    Row(
        item.modifier.fillMaxWidth().rowTouch().then(focus)
            .onFocusChanged { focused = it.isFocused }
            .glassLight(source)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button) {
                if (item.menu == null) item.onClick() else open = !open
            }
            .padding(horizontal = if (pixel) 8.dp else 0.dp, vertical = look.space(if (metro) 6.dp else 9.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.space(10.dp)),
    ) {
        when (layout) {
            NavigationLayout.List -> Unit
            NavigationLayout.Metro -> Box(Modifier.size(40.dp).background(Palette.accent), contentAlignment = Alignment.Center) {
                KitIcon(item.icon, Palette.onAccent)
            }
            NavigationLayout.Pixel -> {
                if (active) PixelCursor() else KitIcon(item.icon, Palette.accent)
            }
            NavigationLayout.Classic -> KitIcon(item.icon, Palette.accent)
            NavigationLayout.Tiles, NavigationLayout.Glass -> Frame(
                modifier = Modifier.size(34.dp),
                line = FrameLine.None,
                fill = FrameFill.Tint,
                radius = if (layout == NavigationLayout.Glass) 17.dp else 10.dp,
                contentAlignment = Alignment.Center,
            ) { KitIcon(item.icon, Palette.accent) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, size = if (metro) TextSize.Title else TextSize.Item, weight = if (metro) FontWeight.Normal else FontWeight.Medium)
            item.detail?.let { Text(it, tone = TextTone.Muted, verbatim = true) }
        }
        Box {
            when {
                item.menu != null -> Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted)
                pixel -> PixelCursor(if (active) Palette.accent else Palette.muted, hollow = true)
                !metro -> Symbol(Glyph.ChevronRight, Palette.muted)
            }
            if (open) item.menu?.invoke { open = false }
        }
    }
}

@Composable
internal fun PixelCursor(color: Color = Palette.accent, hollow: Boolean = false) {
    Box(
        Modifier.size(20.dp).drawBehind {
            val unit = (size.minDimension / 10f).toInt().coerceAtLeast(1).toFloat()
            for (row in 0..6) {
                val step = 3 - kotlin.math.abs(row - 3)
                val width = if (hollow) 2 else 2 + step
                val start = if (hollow) 2 + step else 2
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - (start + width) * unit else start * unit
                drawRect(color, Offset(x, (row + 1) * unit), Size(width * unit, unit))
            }
        },
    )
}

@Composable
fun NavRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    chevron: Boolean = true,
    icon: Painter? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowTouch().clickable(role = Role.Button, onClick = onClick).rowPadding(look),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    KitIcon(icon, Palette.accent, Modifier.padding(end = look.space(10.dp)))
                }
                RowLabel(label, verbatim = verbatim)
            }
        },
        control = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value != null) {
                    BasicText(value, style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Small)))
                    if (chevron) Spacer(Modifier.width(look.space(6.dp)))
                }
                if (chevron) Symbol(Glyph.ChevronRight, Palette.muted)
            }
        },
    )
}

@Composable
fun ValueRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleTone: TextTone = TextTone.Muted,
    onReset: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowTouch().clickable(role = Role.Button, onClick = onClick).rowPadding(look),
        label = { RowLabel(label, subtitle, subtitleTone, verbatim) },
        control = {
            WithReset(onReset) {
                ValueText(
                    text = value,
                    open = false,
                    modifier = Modifier.frame(1.dp, Palette.border, radius = look.controlCorners),
                )
            }
        },
    )
}

@Composable
fun SwitchRow(
    label: String,
    checked: Boolean?,
    onCheckedChange: (Boolean) -> Unit,
    onLabel: String,
    offLabel: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleTone: TextTone = TextTone.Muted,
    onReset: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label, subtitle, subtitleTone, verbatim) },
        control = {
            WithReset(onReset) { Switch(checked, onCheckedChange, onLabel, offLabel) }
        },
    )
}

@Composable
fun StepperRow(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    modifier: Modifier = Modifier,
    format: (Double) -> String = { Toml.format(it) },
    subtitle: String? = null,
    onReset: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label, subtitle, verbatim = verbatim) },
        control = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stepper(value, range, onChange, format = format)
                if (onReset != null) ResetButton(onReset)
            }
        },
    )
}

@Composable
fun SliderRow(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    modifier: Modifier = Modifier,
    format: (Double) -> String = { Toml.format(it) },
    subtitle: String? = null,
    onReset: (() -> Unit)? = null,
    onDrag: (Double?) -> Unit = {},
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    var dragged by remember { mutableStateOf<Double?>(null) }
    Column(modifier.fillMaxWidth().rowPadding(look)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { RowLabel(label, subtitle, verbatim = verbatim) }
            BasicText(
                format(dragged ?: value),
                Modifier.widthIn(min = look.space(56.dp)).padding(start = look.space(12.dp)),
                style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Body), textAlign = TextAlignEnd),
                softWrap = false,
            )
            if (onReset != null) ResetButton(onReset)
        }
        Slider(
            value = dragged ?: value,
            range = range,
            onChange = { onChange(hundredths(it)) },
            modifier = Modifier.fillMaxWidth().padding(top = look.space(4.dp)).height(look.space(40.dp)),
            onDrag = { now ->
                dragged = now?.let(::hundredths)
                onDrag(dragged)
            },
        )
    }
}

private fun hundredths(v: Double): Double = Math.round(v * 100) / 100.0

@Composable
fun PickerRow(
    label: String,
    value: String,
    entries: List<MenuEntry>,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    danger: Boolean = false,
    onReset: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth()) {
        ValueRow(
            label = label,
            value = value,
            onClick = { open = true },
            subtitle = subtitle,
            subtitleTone = if (danger) TextTone.Danger else TextTone.Muted,
            onReset = onReset,
            verbatim = verbatim,
        )
        if (open) Menu(entries, onDismiss = { open = false }, position = BelowAnchorStart)
    }
}

@Composable
fun SegmentedRow(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onReset: (() -> Unit)? = null,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label, subtitle, verbatim = verbatim) },
        control = {
            WithReset(onReset) { Segmented(options, selected, onSelect, verbatim = verbatim) }
        },
    )
}

@Composable
private fun WithReset(
    onReset: (() -> Unit)?,
    control: @Composable () -> Unit,
) {
    if (onReset == null) {
        control()
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            control()
            ResetButton(onReset)
        }
    }
}

@Composable
private fun ResetButton(onReset: () -> Unit) {
    Button(stringResource(R.string.kit_reset), onReset, variant = ButtonVariant.Text, tint = Palette.muted)
}

@Composable
fun DisclosureRow(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    verbatim: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val look = UiLook.current
    Column(modifier.fillMaxWidth()) {
        LabelRow(
            Modifier.fillMaxWidth().rowTouch().toggleable(value = expanded, role = Role.Button, onValueChange = { onToggle() }).rowPadding(look),
            label = { RowLabel(label, verbatim = verbatim) },
            control = { Symbol(if (expanded) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted) },
        )
        if (expanded) content?.invoke()
    }
}

@Composable
fun InfoRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    detailTone: TextTone = TextTone.Muted,
    onClick: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    verbatim: Boolean = false,
    content: (@Composable () -> Unit)? = null,
) {
    val look = UiLook.current
    val tapped = if (onClick == null) modifier else modifier.rowTouch().clickable(role = Role.Button, onClick = onClick)
    Column(tapped.fillMaxWidth().rowPadding(look), verticalArrangement = Arrangement.spacedBy(look.space(6.dp), Alignment.CenterVertically)) {
        if (actions == null) {
            RowLabel(title, detail, detailTone, verbatim)
        } else {
            LabelRow(Modifier.fillMaxWidth(), label = { RowLabel(title, detail, detailTone, verbatim) }, control = actions)
        }
        content?.invoke()
    }
}

@Composable
private fun RowLabel(
    text: String,
    detail: String? = null,
    detailTone: TextTone = TextTone.Muted,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(look.label(text, verbatim), style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Item), fontWeight = FontWeight.Medium))
        detail?.let { Text(it, tone = detailTone, size = TextSize.Body, verbatim = verbatim) }
    }
}

@Composable
private fun Modifier.rowPadding(look: UiLook): Modifier = if (LocalCardRows.current) this else padding(vertical = look.space(8.dp))

@Composable
private fun Modifier.rowTouch(): Modifier = defaultMinSize(minHeight = ROW_TOUCH)

internal fun UiLook.cardFill(): Modifier = Modifier.frame(0.dp, Color.Transparent, groupBackground, radius = groupCorners)

private fun UiLook.groupModifier(
    frame: GroupFrame,
    selected: Boolean?,
): Modifier =
    when (frame) {
        GroupFrame.None -> Modifier
        GroupFrame.Lines ->
            Modifier
                .drawBehind {
                    val w = 1.dp.toPx()
                    drawLine(Palette.border, Offset(0f, w / 2), Offset(size.width, w / 2), w)
                }.padding(top = 1.dp)
        GroupFrame.Card -> cardFill()
        GroupFrame.Outlined -> if (navigation == NavigationLayout.Pixel) {
            Modifier.pixelFrame(if (selected == true) Palette.accent else Palette.border, groupBackground)
        } else {
            val glass = panelStyle == PanelStyle.Glass
            Modifier.frame(
                width = 1.dp,
                color = when {
                    selected == true -> Palette.accent
                    glass -> Palette.foreground.copy(alpha = 0.15f)
                    else -> Palette.border
                },
                fill = if (glass) groupBackground.copy(alpha = 0.88f) else Color.Transparent,
                radius = groupCorners,
            )
        }
    }

@Composable
fun Divider(
    modifier: Modifier = Modifier,
    orientation: Orientation = Orientation.Horizontal,
) {
    val line = if (orientation == Orientation.Vertical) modifier.fillMaxHeight().width(1.dp) else modifier.fillMaxWidth().height(1.dp)
    Box(line.background(Palette.border))
}

@Composable
private fun DividedRows(
    gap: Dp,
    content: @Composable () -> Unit,
) {
    SubcomposeLayout { constraints ->
        val rows = subcompose("rows", content).map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = rows.maxOfOrNull { it.width } ?: 0
        val line = 1.dp.roundToPx()
        val spacing = gap.roundToPx()
        val dividers =
            List(maxOf(rows.size - 1, 0)) { i ->
                subcompose("divider$i") { Box(Modifier.background(Palette.foreground.copy(alpha = 0.14f))) }
                    .first()
                    .measure(Constraints.fixed(width, line))
            }
        val totalHeight = rows.sumOf { it.height } + dividers.size * (line + 2 * spacing)
        layout(width, totalHeight) {
            var y = 0
            rows.forEachIndexed { i, row ->
                if (i > 0) {
                    y += spacing
                    dividers[i - 1].placeRelative(0, y)
                    y += line + spacing
                }
                row.placeRelative(0, y)
                y += row.height
            }
        }
    }
}

@Composable
internal fun RowLabel(text: String) = BasicText(text, style = Mono.copy(color = Palette.muted))

@Composable
internal fun LabelRow(
    modifier: Modifier = Modifier,
    label: @Composable () -> Unit,
    control: @Composable () -> Unit,
) {
    Layout(
        contents = listOf(label, control),
        modifier = modifier,
    ) { (labelPart, controlPart), constraints ->
        val gap = 8.dp.roundToPx()
        val labelNatural = labelPart.first().maxIntrinsicWidth(Constraints.Infinity)
        val controlNatural = controlPart.first().maxIntrinsicWidth(Constraints.Infinity)
        val width = labelRowWidth(constraints, labelNatural + gap + controlNatural)
        val labelPlaced = labelPart.first().measure(Constraints(maxWidth = width))
        val controlPlaced = controlPart.first().measure(Constraints(maxWidth = width))
        if (labelBeside(labelNatural, controlNatural, width, gap)) {
            val height = maxOf(labelPlaced.height, controlPlaced.height, constraints.minHeight)
            layout(width, height) {
                labelPlaced.placeRelative(0, (height - labelPlaced.height) / 2)
                controlPlaced.placeRelative(width - controlPlaced.width, (height - controlPlaced.height) / 2)
            }
        } else {
            layout(width, maxOf(labelPlaced.height + gap + controlPlaced.height, constraints.minHeight)) {
                labelPlaced.placeRelative(0, 0)
                controlPlaced.placeRelative(0, labelPlaced.height + gap)
            }
        }
    }
}

internal enum class GroupFrame { None, Lines, Outlined, Card }

internal val ROW_TOUCH = 48.dp

internal fun rowsTakeCardPadding(
    card: Boolean,
    frame: GroupFrame,
): Boolean = card && (frame == GroupFrame.Card || frame == GroupFrame.Outlined)

internal fun groupFrame(
    style: GroupStyle,
    card: Boolean,
): GroupFrame =
    when (style) {
        GroupStyle.None -> if (card) GroupFrame.Card else GroupFrame.None
        GroupStyle.Lines -> GroupFrame.Lines
        GroupStyle.Cards -> GroupFrame.Card
        GroupStyle.Outlined -> GroupFrame.Outlined
    }

internal fun labelRowWidth(
    constraints: Constraints,
    natural: Int,
): Int = if (constraints.hasBoundedWidth) constraints.maxWidth else maxOf(natural, constraints.minWidth)

internal fun labelBeside(
    labelWidth: Int,
    controlWidth: Int,
    available: Int,
    gap: Int,
): Boolean = labelWidth + gap + controlWidth <= available
