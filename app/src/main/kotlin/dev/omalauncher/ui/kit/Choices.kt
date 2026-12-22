package dev.omalauncher.ui.kit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.theme.ChipStyle
import dev.omalauncher.theme.NavigationLayout
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.SwitchStyle
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.ui.passesKeys
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

private const val CHIP_TINT = 0.15f

@Composable
fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    toggle: Boolean = true,
    verbatim: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    ChipFace(label, selected, modifier, UiLook.current.chipStyle, toggle, verbatim, highlighted, leading, radius = null, onClick = onClick)
}

@Composable
internal fun ChipFace(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    style: ChipStyle,
    toggle: Boolean,
    verbatim: Boolean,
    highlighted: Boolean,
    leading: (@Composable () -> Unit)?,
    radius: Dp?,
    onClick: (() -> Unit)?,
) {
    val look = UiLook.current
    val paint = chipPaint(style, selected)
    val source = remember { MutableInteractionSource() }
    val corners = radius ?: look.chipCorners
    val tap =
        when {
            onClick != null -> Modifier.pressMotion(source).chipTap(toggle, selected, source, onClick)
            toggle -> Modifier.semantics { role = Role.Checkbox; toggleableState = ToggleableState(selected) }
            else -> Modifier
        }
    val base = modifier.then(if (highlighted && !selected) Modifier.runningLine(Palette.accent, corners) else Modifier)
    val face =
        if (look.navigation == NavigationLayout.Pixel && style == ChipStyle.Filled) {
            base.pixelFrame(if (selected) Palette.accent else Palette.border, paint.fill, raised = !selected)
        } else {
            base.frame(
                width = if (paint.border == null) 0.dp else 1.dp,
                color = paint.border ?: Color.Transparent,
                fill = paint.fill,
                radius = corners,
            )
        }
    Row(
        face.then(tap)
            .padding(horizontal = look.space(12.dp), vertical = look.space(6.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(look.space(8.dp)))
        }
        BasicText(
            look.label(label, verbatim),
            style = Mono.copy(color = paint.content, fontSize = look.textSize(TextSize.Small)),
            softWrap = false,
        )
    }
}

@Composable
fun ActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Accent,
    size: TextUnit = TextSize.Body,
    line: FrameLine = FrameLine.Accent,
    fill: FrameFill = FrameFill.Surface,
    radius: Dp = 8.dp,
    verbatim: Boolean = false,
) {
    ActionChip(onClick, modifier, line, fill, radius) {
        Text(label, tone = tone, size = size, verbatim = verbatim)
    }
}

@Composable
fun ActionChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    line: FrameLine = FrameLine.Accent,
    fill: FrameFill = FrameFill.Surface,
    radius: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val look = UiLook.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .framed(line = line, fill = fill, radius = radius)
            .pressMotion(source)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = look.space(10.dp), vertical = look.space(5.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.space(4.dp)),
        content = content,
    )
}

@Composable
private fun Modifier.chipTap(
    toggle: Boolean,
    selected: Boolean,
    source: MutableInteractionSource,
    onClick: () -> Unit,
): Modifier =
    if (toggle) {
        toggleable(value = selected, interactionSource = source, indication = LocalIndication.current, role = Role.Checkbox, onValueChange = { onClick() })
    } else {
        clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
    }

@Composable
private fun Modifier.runningLine(
    color: Color,
    radius: Dp,
): Modifier {
    val look = UiLook.current
    val at = rememberInfiniteTransition(label = "running line").animateFloat(0f, 1f, infiniteRepeatable(tween(RUNNING_LINE_MS, easing = LinearEasing)), label = "running line")
    return drawWithCache {
        val w = 1.5.dp.toPx()
        val inner = Size(size.width - w, size.height - w)
        val outline = Path().apply { addOutline(look.shape(radius).createOutline(inner, layoutDirection, this@drawWithCache)) }
        outline.translate(Offset(w / 2, w / 2))
        val measure = PathMeasure().apply { setPath(outline, false) }
        val length = measure.length
        val stroke = Stroke(w)
        val line = Path()
        onDrawWithContent {
            drawContent()
            val start = at.value * length
            val end = start + length / 4
            line.reset()
            measure.getSegment(start, minOf(end, length), line, true)
            if (end > length) measure.getSegment(0f, end - length, line, true)
            drawPath(line, color, style = stroke)
        }
    }
}

private const val RUNNING_LINE_MS = 2400

private fun chipPaint(
    style: ChipStyle,
    selected: Boolean,
): Painted =
    when (style) {
        ChipStyle.Outline ->
            if (selected) {
                Painted(Palette.accent.copy(alpha = CHIP_TINT), Palette.accent, Palette.accent)
            } else {
                Painted(Color.Transparent, Palette.border, Palette.foreground)
            }
        ChipStyle.Tonal ->
            if (selected) {
                Painted(Palette.accent.copy(alpha = TONAL_ALPHA), null, Palette.accent)
            } else {
                Painted(Palette.surface2, null, Palette.foreground)
            }
        ChipStyle.Filled ->
            if (selected) {
                Painted(Palette.accent, null, Palette.onAccent)
            } else {
                Painted(Palette.surface2, null, Palette.foreground)
            }
    }

@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val labels = options.map { look.label(it, verbatim) }
    var picking by remember { mutableStateOf(false) }
    Layout(
        content = {
            labels.forEachIndexed { i, text ->
                SegmentLabel(text, active = i == selected) { onSelect(i) }
            }
            Box {
                ValueText(
                    text = labels.getOrElse(selected) { "" },
                    open = picking,
                    modifier = Modifier.clickable(role = Role.Button) { picking = !picking },
                )
                if (picking) {
                    Menu(
                        entries = labels.mapIndexed { i, text -> MenuEntry.Item(text, onClick = { onSelect(i) }, current = i == selected, verbatim = true) },
                        onDismiss = { picking = false },
                        position = BelowAnchorStart,
                    )
                }
            }
        },
        modifier = modifier.frame(1.dp, Palette.border, radius = look.controlCorners),
        measurePolicy = SegmentsPolicy,
    )
}

@Composable
private fun SegmentLabel(
    text: String,
    active: Boolean,
    onClick: (() -> Unit)?,
) {
    val look = UiLook.current
    BasicText(
        text,
        Modifier
            .background(if (active) Palette.accent else Color.Transparent)
            .then(if (onClick == null) Modifier else Modifier.selectable(selected = active, role = Role.RadioButton, onClick = onClick))
            .padding(horizontal = look.space(14.dp), vertical = look.space(8.dp)),
        style = Mono.copy(color = if (active) Palette.onAccent else Palette.foreground, fontSize = look.textSize(TextSize.Body)),
        softWrap = false,
    )
}

@Composable
internal fun ValueText(
    text: String,
    open: Boolean,
    modifier: Modifier = Modifier,
) {
    val look = UiLook.current
    Row(
        modifier.padding(start = look.space(14.dp), end = look.space(10.dp), top = look.space(8.dp), bottom = look.space(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text,
            Modifier.weight(1f, fill = false),
            style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Body)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = look.space(6.dp)))
    }
}

@Composable
fun Switch(
    checked: Boolean?,
    onCheckedChange: (Boolean) -> Unit,
    onLabel: String,
    offLabel: String,
    modifier: Modifier = Modifier,
) {
    when (UiLook.current.switchStyle) {
        SwitchStyle.Segments ->
            Segmented(
                listOf(onLabel, offLabel),
                selected =
                    when (checked) {
                        true -> 0
                        false -> 1
                        null -> -1
                    },
                onSelect = { if ((it == 0) != checked) onCheckedChange(it == 0) },
                modifier = modifier,
            )
        SwitchStyle.Track ->
            Track(checked == true, modifier, Modifier.toggleable(value = checked == true, role = Role.Switch, onValueChange = onCheckedChange))
    }
}

@Composable
internal fun SwitchFace(
    checked: Boolean,
    onLabel: String,
    offLabel: String,
    modifier: Modifier = Modifier,
) {
    val look = UiLook.current
    val state = Modifier.clearAndSetSemantics { role = Role.Switch; toggleableState = ToggleableState(checked) }
    when (look.switchStyle) {
        SwitchStyle.Segments ->
            Row(modifier.frame(1.dp, Palette.border, radius = look.controlCorners).then(state)) {
                SegmentLabel(look.label(onLabel), active = checked, onClick = null)
                SegmentLabel(look.label(offLabel), active = !checked, onClick = null)
            }
        SwitchStyle.Track -> Track(checked, modifier, state)
    }
}

@Composable
fun Checkbox(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val fill by animateColorAsState(if (checked) Palette.accent else Color.Transparent, label = "checkbox")
    Box(
        modifier.size(CHECKBOX_SIZE).frame(1.5.dp, if (checked) Palette.accent else Palette.border, fill, radius = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) BasicText("✓", style = Mono.copy(color = Palette.background, fontSize = 13.sp, fontWeight = FontWeight.Bold))
    }
}

private val CHECKBOX_SIZE = 22.dp

@Composable
private fun Track(
    on: Boolean,
    modifier: Modifier,
    toggle: Modifier,
) {
    val look = UiLook.current
    Box(
        modifier
            .width(look.space(40.dp))
            .height(look.space(22.dp))
            .frame(
                width = if (on) 0.dp else 1.dp,
                color = Palette.border,
                fill = if (on) Palette.accent else Palette.surface2,
                radius = look.controlCorners,
            ).then(toggle)
            .padding(look.space(3.dp)),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Frame(
            Modifier.size(look.space(16.dp)),
            line = FrameLine.None,
            fill = if (on) Palette.onAccent else Palette.foreground,
            shape = FrameShape.Circle,
        ) {}
    }
}

@Composable
fun Stepper(
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    modifier: Modifier = Modifier,
    format: (Double) -> String = { Toml.format(it) },
) {
    val look = UiLook.current
    val minus = remember { FocusRequester() }
    val plus = remember { FocusRequester() }
    val down = value > range.start
    val up = value < range.endInclusive
    LeftToRight {
        Row(
            modifier.frame(1.dp, Palette.border, radius = look.controlCorners),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepButton("−", down, Modifier.focusRequester(minus).passesKeys(plus)) {
                onChange(ceil(value - 1).coerceIn(range))
            }
            BasicText(format(value), Modifier.widthIn(min = look.space(64.dp)), style = Mono.copy(textAlign = TextAlign.Center), softWrap = false)
            StepButton("+", up, Modifier.focusRequester(plus).passesKeys(minus)) {
                onChange(floor(value + 1).coerceIn(range))
            }
        }
    }
}

@Composable
private fun StepButton(
    glyph: String,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val look = UiLook.current
    BasicText(
        glyph,
        modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = look.space(16.dp), vertical = look.space(8.dp)),
        style = Mono.copy(color = if (enabled) Palette.foreground else Palette.muted),
    )
}

@Composable
fun Slider(
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
    modifier: Modifier = Modifier.height(UiLook.current.space(40.dp)),
    onDrag: (Double?) -> Unit = {},
    step: Double? = null,
    keys: Boolean = true,
    color: () -> Color = { Palette.accent },
    track: () -> Color = { Palette.surface },
) {
    val look = UiLook.current
    var dragged by remember { mutableStateOf<Double?>(null) }
    val shown = dragged ?: value
    val commit by rememberUpdatedState(onChange)
    val report by rememberUpdatedState(onDrag)
    fun at(
        x: Float,
        width: Int,
    ): Double {
        val f = (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        return snapped(range.start + f * (range.endInclusive - range.start), range, step)
    }

    fun drop() {
        dragged?.let(commit)
        dragged = null
        report(null)
    }
    Box(
        modifier
            .then(
                if (keys) {
                    Modifier.keyStepped(vertical = false) { by, fine ->
                        val to = (value + by * (step ?: ((range.endInclusive - range.start) / if (fine) 100 else 20))).coerceIn(range)
                        if (to == value) return@keyStepped false
                        commit(to)
                        true
                    }
                } else {
                    Modifier
                },
            ).pointerInput(range, step) {
                detectTapGestures { tap -> commit(at(tap.x, size.width)) }
            }.pointerInput(range, step) {
                detectHorizontalDragGestures(onDragEnd = { drop() }, onDragCancel = { drop() }) { change, _ ->
                    change.consume()
                    dragged = at(change.position.x, size.width)
                    report(dragged)
                }
            }.drawBehind {
                val f = ((shown - range.start) / (range.endInclusive - range.start)).toFloat().coerceIn(0f, 1f)
                val line = 4.dp.toPx()
                val thumbW = 10.dp.toPx()
                val thumbH = minOf(size.height, 20.dp.toPx())
                val cy = size.height / 2
                drawRect(track(), Offset(0f, cy - line / 2), Size(size.width, line))
                drawRect(color(), Offset(0f, cy - line / 2), Size(size.width * f, line))
                drawRoundRect(color(), Offset((size.width - thumbW) * f, cy - thumbH / 2), Size(thumbW, thumbH), CornerRadius(3.dp.toPx() * look.cornerScale))
            }.semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), range.start.toFloat()..range.endInclusive.toFloat())
            },
    )
}

internal fun snapped(
    v: Double,
    range: ClosedFloatingPointRange<Double>,
    step: Double?,
): Double = if (step == null) v else (range.start + ((v - range.start) / step).roundToLong() * step).coerceIn(range)

internal const val MAX_SEGMENT_ROWS = 2

internal fun segmentRows(
    widths: List<Int>,
    maxWidth: Int,
): List<List<Int>>? {
    if (widths.any { it > maxWidth }) return null
    val rows = mutableListOf<MutableList<Int>>()
    var used = 0
    for ((i, w) in widths.withIndex()) {
        if (rows.isEmpty() || used + w > maxWidth) {
            rows.add(mutableListOf())
            used = 0
        }
        rows.last().add(i)
        used += w
    }
    return rows
}

internal fun segmentsFallBack(
    widths: List<Int>,
    maxWidth: Int,
): Boolean {
    val rows = segmentRows(widths, maxWidth) ?: return true
    return rows.size > MAX_SEGMENT_ROWS
}

private object SegmentsPolicy : MeasurePolicy {
    override fun MeasureScope.measure(
        measurables: List<Measurable>,
        constraints: Constraints,
    ): MeasureResult {
        val options = measurables.dropLast(1).map { it.measure(Constraints()) }
        val picker = measurables.last().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val rows = segmentRows(options.map { it.width }, constraints.maxWidth)
        if (rows == null || rows.size > MAX_SEGMENT_ROWS) {
            return layout(picker.width, picker.height) { picker.placeRelative(0, 0) }
        }
        val rowHeights = rows.map { row -> row.maxOf { options[it].height } }
        val width = rows.maxOfOrNull { row -> row.sumOf { options[it].width } } ?: 0
        return layout(width, rowHeights.sum()) {
            var y = 0
            rows.forEachIndexed { r, row ->
                var x = 0
                for (i in row) {
                    options[i].placeRelative(x, y)
                    x += options[i].width
                }
                y += rowHeights[r]
            }
        }
    }

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(
        measurables: List<IntrinsicMeasurable>,
        height: Int,
    ): Int = measurables.dropLast(1).sumOf { it.maxIntrinsicWidth(height) }
}
