package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Corners
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.TileLook
import dev.omalauncher.theme.TileShape
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.LocalTileLook
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.FrameFill
import dev.omalauncher.ui.kit.FrameLine
import dev.omalauncher.ui.kit.framed
import dev.omalauncher.ui.kit.LabelRow
import dev.omalauncher.ui.kit.PreviewBackdrop
import dev.omalauncher.ui.kit.RowLabel
import dev.omalauncher.ui.kit.SegmentedRow
import dev.omalauncher.ui.kit.SliderRow
import dev.omalauncher.ui.kit.StepperRow
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.tile
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.StackItem
import dev.omalauncher.widgets.WidgetItem

@Composable
internal fun TileLookEditor(
    runtime: Runtime,
    state: LauncherState,
) {
    val key = state.lookEditing ?: return
    val engine = runtime.widgets
    val item = engine.pages.flatMap(engine::itemsOn).firstOrNull { it.key == key }?.takeIf(engine::canHaveLook)
    LaunchedEffect(item == null) { if (item == null) state.lookEditing = null }
    LaunchedEffect(key) { item?.let { state.restoredPage = it.page } }
    if (item == null) return
    BackHandler { state.lookEditing = null }
    val look = engine.layout.look(key)
    fun set(next: TileLook) = engine.setLook(key, next)
    val name = tileName(item)
    OverlayPanel(
        stringResource(R.string.home_look_title, name),
        { state.lookEditing = null },
        actions = { if (!look.isEmpty) Button(stringResource(R.string.style_reset), { set(TileLook.NONE) }, variant = ButtonVariant.Text) },
        contentWidth = ReadingWidth,
        scrollsUnderBars = true,
    ) {
        LookedAtTile(runtime, state.lookTile, item, name, look)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.home_look_intro), Modifier.padding(vertical = 8.dp), tone = TextTone.Muted, size = TextSize.Small)
            LookFlag(stringResource(R.string.home_look_glass), look.glass) { set(look.copy(glass = it)) }
            LookColor(stringResource(R.string.home_look_background), look.background) { set(look.copy(background = it)) }
            SliderRow(
                label = stringResource(R.string.style_opacity),
                value = LauncherStyle.tileOpacity(look),
                range = TileLook.OPACITY.range,
                onChange = { set(look.copy(opacity = it)) },
                onReset = look.opacity?.let { { set(look.copy(opacity = null)) } },
            )
            LookFlag(stringResource(R.string.style_frosted_glass), look.frost) { set(look.copy(frost = it)) }
            LookColor(stringResource(R.string.home_look_border), look.border) { set(look.copy(border = it)) }
            StepperRow(
                label = stringResource(R.string.style_border_width),
                value = LauncherStyle.tileLineWidth(look),
                range = TileLook.BORDER_WIDTH.range,
                onChange = { set(look.copy(borderWidth = it.coerceIn(TileLook.BORDER_WIDTH.range))) },
                format = { Toml.format(it) + " dp" },
                onReset = look.borderWidth?.let { { set(look.copy(borderWidth = null)) } },
            )
            LookShape(look.shape) { set(look.copy(shape = it)) }
            SegmentedRow(
                label = stringResource(R.string.style_corners),
                options = listOf(stringResource(R.string.home_look_as_style)) + Corners.entries.map { stringResource(it.label) },
                selected = look.corners?.let { c -> Corners.entries.indexOfFirst { it.scale.toDouble() == c }.let { if (it < 0) -1 else it + 1 } } ?: 0,
                onSelect = { i -> set(look.copy(corners = if (i == 0) null else Corners.entries[i - 1].scale.toDouble())) },
            )
            StepperRow(
                label = stringResource(R.string.home_look_padding),
                value = look.padding ?: TileLook.PADDING.default,
                range = TileLook.PADDING.range,
                onChange = { set(look.copy(padding = it.coerceIn(TileLook.PADDING.range))) },
                format = { Toml.format(it) + " dp" },
                onReset = look.padding?.let { { set(look.copy(padding = null)) } },
            )
        }
    }
}

@Composable
private fun LookedAtTile(
    runtime: Runtime,
    mirror: TileMirror?,
    item: HomeItem,
    name: String,
    look: TileLook,
) {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    PreviewBackdrop(
        runtime.themes.backdrop,
        Modifier.fillMaxWidth().height(minOf(PREVIEW_HEIGHT, window * PREVIEW_SHARE)).semantics { contentDescription = name },
    ) {
        if (mirror != null) {
            MirroredTile(mirror, Modifier.padding(12.dp))
        } else {
            CompositionLocalProvider(LocalTileLook provides look) {
                Box(Modifier.align(Alignment.Center).padding(12.dp).fillMaxWidth().height(72.dp).tile(glassByDefault = item !is AndroidWidgetItem), contentAlignment = Alignment.Center) {
                    Text(name, tone = TextTone.Foreground, size = TextSize.Item, verbatim = true)
                }
            }
        }
    }
}

@Composable
private fun tileName(item: HomeItem): String =
    when (item) {
        is WidgetItem -> item.spec.name
        is AndroidWidgetItem -> item.label ?: item.provider.shortClassName.removePrefix(".")
        is StackItem -> stringResource(R.string.home_look_stack)
        is Shortcut, is Folder -> item.key
    }

@Composable
private fun LookFlag(
    label: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
) = SegmentedRow(
    label = label,
    options = listOf(stringResource(R.string.home_look_as_style), stringResource(R.string.style_on), stringResource(R.string.style_off)),
    selected =
        when (value) {
            null -> 0
            true -> 1
            false -> 2
        },
    onSelect = { i -> onChange(if (i == 0) null else i == 1) },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookShape(
    value: String?,
    onChange: (String?) -> Unit,
) {
    LabelRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { RowLabel(stringResource(R.string.home_look_shape)) }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Button(stringResource(R.string.home_look_as_style), { onChange(null) }, variant = if (value == null) ButtonVariant.Primary else ButtonVariant.Text)
            Button(stringResource(TileShape.None.label), { onChange(TileShape.None.id) }, variant = if (value == TileShape.None.id) ButtonVariant.Primary else ButtonVariant.Text)
            for (shape in TileShape.entries - TileShape.None) {
                val picked = shape.id == value
                val name = stringResource(shape.label)
                Box(
                    Modifier
                        .size(56.dp, 48.dp)
                        .framed(
                            line = if (picked) FrameLine.Accent else FrameLine.Border,
                            width = if (picked) 2.dp else 1.dp,
                            fill = if (picked) FrameFill.Tint else FrameFill.Surface,
                            outline = shape.outline(12.dp, 0.75f),
                        )
                        .selectable(picked, role = Role.RadioButton) { onChange(shape.id) }
                        .semantics { contentDescription = name },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookColor(
    label: String,
    value: String?,
    onChange: (String?) -> Unit,
) {
    LabelRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { RowLabel(label) }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Button(stringResource(R.string.home_look_as_style), { onChange(null) }, variant = if (value == null) ButtonVariant.Primary else ButtonVariant.Text)
            for (color in SWATCHES) {
                val picked = value == color
                Box(
                    Modifier
                        .size(28.dp)
                        .framed(
                            line = if (picked) FrameLine.Accent else FrameLine.Border,
                            width = if (picked) 2.dp else 1.dp,
                            fill = Palette.named(color) ?: Color.Transparent,
                            radius = 8.dp,
                        )
                        .semantics { contentDescription = color }
                        .clickable { onChange(color) },
                )
            }
        }
    }
}

private val PREVIEW_HEIGHT = 220.dp

private const val PREVIEW_SHARE = 0.3f

private val SWATCHES = listOf("background", "foreground", "accent", "red", "orange", "yellow", "green", "cyan", "blue", "magenta")
