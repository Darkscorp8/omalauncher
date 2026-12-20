package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.GroupStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

@Composable
fun Group(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val look = UiLook.current
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionHeader(title)
        Column(look.groupModifier().fillMaxWidth()) {
            if (look.rowDividers) DividedRows(content) else content()
        }
    }
}

@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    val look = UiLook.current
    BasicText(
        look.label(text),
        modifier.padding(top = look.space(12.dp), bottom = look.space(4.dp)),
        style = Mono.copy(color = Palette.muted, fontSize = look.textSize(TextSize.Body)),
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
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).rowPadding(look),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    KitIcon(icon, Palette.foreground, Modifier.padding(end = look.space(10.dp)))
                }
                RowLabel(label)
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
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).rowPadding(look),
        label = { RowLabel(label) },
        control = {
            ValueText(
                text = value,
                open = false,
                modifier = Modifier.frame(1.dp, Palette.border, radius = look.controlCorners),
            )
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
    subtitleColor: Color = Palette.muted,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label, subtitle, subtitleColor) },
        control = { Switch(checked, onCheckedChange, onLabel, offLabel) },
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
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label) },
        control = { Stepper(value, range, onChange, format = format) },
    )
}

@Composable
fun SegmentedRow(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = UiLook.current
    LabelRow(
        modifier.fillMaxWidth().rowPadding(look),
        label = { RowLabel(label) },
        control = { Segmented(options, selected, onSelect) },
    )
}

@Composable
fun DisclosureRow(
    label: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val look = UiLook.current
    Column(modifier.fillMaxWidth()) {
        LabelRow(
            Modifier.fillMaxWidth().toggleable(value = expanded, role = Role.Button, onValueChange = { onToggle() }).rowPadding(look),
            label = { RowLabel(label) },
            control = { Symbol(if (expanded) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted) },
        )
        if (expanded) content?.invoke()
    }
}

@Composable
private fun RowLabel(
    text: String,
    detail: String? = null,
    detailColor: Color = Palette.muted,
) {
    val look = UiLook.current
    Column {
        BasicText(look.label(text), style = Mono.copy(color = Palette.foreground, fontSize = look.textSize(TextSize.Item)))
        detail?.let { BasicText(look.label(it), style = Mono.copy(color = detailColor, fontSize = look.textSize(TextSize.Small))) }
    }
}

private fun Modifier.rowPadding(look: UiLook): Modifier = padding(vertical = look.space(8.dp))

internal fun UiLook.cardFill(): Modifier = Modifier.frame(0.dp, Color.Transparent, groupBackground, radius = groupCorners)

private fun UiLook.groupModifier(): Modifier {
    val inner = PaddingValues(horizontal = space(14.dp), vertical = space(6.dp))
    return when (groupStyle) {
        GroupStyle.None -> Modifier
        GroupStyle.Lines ->
            Modifier
                .drawBehind {
                    val w = 1.dp.toPx()
                    drawLine(Palette.border, Offset(0f, w / 2), Offset(size.width, w / 2), w)
                }.padding(top = 1.dp)
        GroupStyle.Cards -> cardFill().padding(inner)
        GroupStyle.Outlined -> Modifier.frame(1.dp, Palette.border, radius = groupCorners).padding(inner)
    }
}

@Composable
private fun DividedRows(content: @Composable () -> Unit) {
    SubcomposeLayout { constraints ->
        val rows = subcompose("rows", content).map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val width = rows.maxOfOrNull { it.width } ?: 0
        val line = 1.dp.roundToPx()
        val dividers =
            List(maxOf(rows.size - 1, 0)) { i ->
                subcompose("divider$i") { Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.border)) {} }
                    .first()
                    .measure(Constraints.fixed(width, line))
            }
        val totalHeight = rows.sumOf { it.height } + dividers.size * line
        layout(width, totalHeight) {
            var y = 0
            rows.forEachIndexed { i, row ->
                if (i > 0) {
                    dividers[i - 1].placeRelative(0, y)
                    y += line
                }
                row.placeRelative(0, y)
                y += row.height
            }
        }
    }
}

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
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val labelNatural = labelPart.first().maxIntrinsicWidth(Constraints.Infinity)
        val controlNatural = controlPart.first().maxIntrinsicWidth(Constraints.Infinity)
        val labelPlaced = labelPart.first().measure(Constraints(maxWidth = width))
        val controlPlaced = controlPart.first().measure(Constraints(maxWidth = width))
        if (labelBeside(labelNatural, controlNatural, width, gap)) {
            val height = maxOf(labelPlaced.height, controlPlaced.height)
            layout(width, height) {
                labelPlaced.placeRelative(0, (height - labelPlaced.height) / 2)
                controlPlaced.placeRelative(width - controlPlaced.width, (height - controlPlaced.height) / 2)
            }
        } else {
            layout(width, labelPlaced.height + gap + controlPlaced.height) {
                labelPlaced.placeRelative(0, 0)
                controlPlaced.placeRelative(0, labelPlaced.height + gap)
            }
        }
    }
}

internal fun labelBeside(
    labelWidth: Int,
    controlWidth: Int,
    available: Int,
    gap: Int,
): Boolean = labelWidth + gap + controlWidth <= available
