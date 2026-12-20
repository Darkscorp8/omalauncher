package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Corners
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.TileLook
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.LocalTileLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Segments
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.settings.NumberSlider
import dev.omalauncher.ui.settings.NumberStepper
import dev.omalauncher.ui.settings.OptionLabel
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
    if (item == null) return
    BackHandler { state.lookEditing = null }
    val look = engine.layout.look(key)
    fun set(next: TileLook) = engine.setLook(key, next)
    val name = tileName(item)
    OverlayPanel(
        stringResource(R.string.home_look_title, name),
        { state.lookEditing = null },
        actions = { if (!look.isEmpty) BracketAction(stringResource(R.string.style_reset), Palette.muted) { set(TileLook.NONE) } },
        contentWidth = ReadingWidth,
        scrollsUnderBars = true,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CompositionLocalProvider(LocalTileLook provides look) {
                Box(Modifier.fillMaxWidth().height(72.dp).tile(glassByDefault = item !is AndroidWidgetItem), contentAlignment = Alignment.Center) {
                    BasicText(name, style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
                }
            }
            BasicText(stringResource(R.string.home_look_intro), Modifier.padding(vertical = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            LookFlag(stringResource(R.string.home_look_glass), look.glass) { set(look.copy(glass = it)) }
            LookColor(stringResource(R.string.home_look_background), look.background) { set(look.copy(background = it)) }
            NumberSlider(
                stringResource(R.string.style_opacity),
                LauncherStyle.tileOpacity(look),
                TileLook.OPACITY.range,
                set = { set(look.copy(opacity = it)) },
                reset = look.opacity?.let { { set(look.copy(opacity = null)) } },
            )
            LookFlag(stringResource(R.string.style_frosted_glass), look.frost) { set(look.copy(frost = it)) }
            LookColor(stringResource(R.string.home_look_border), look.border) { set(look.copy(border = it)) }
            NumberStepper(
                stringResource(R.string.style_border_width),
                LauncherStyle.tileLineWidth(look),
                TileLook.BORDER_WIDTH.range,
                set = { set(look.copy(borderWidth = it.coerceIn(TileLook.BORDER_WIDTH.range))) },
                reset = look.borderWidth?.let { { set(look.copy(borderWidth = null)) } },
            )
            LookChoice(
                stringResource(R.string.style_corners),
                listOf(stringResource(R.string.home_look_as_style)) + Corners.entries.map { stringResource(it.label) },
                look.corners?.let { c -> Corners.entries.indexOfFirst { it.scale.toDouble() == c }.let { if (it < 0) -1 else it + 1 } } ?: 0,
            ) { i -> set(look.copy(corners = if (i == 0) null else Corners.entries[i - 1].scale.toDouble())) }
            NumberStepper(
                stringResource(R.string.home_look_padding),
                look.padding ?: TileLook.PADDING.default,
                TileLook.PADDING.range,
                set = { set(look.copy(padding = it.coerceIn(TileLook.PADDING.range))) },
                reset = look.padding?.let { { set(look.copy(padding = null)) } },
            )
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
private fun LookChoice(
    label: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        Segments(options, selected, onSelect)
    }
}

@Composable
private fun LookFlag(
    label: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
) = LookChoice(
    label,
    listOf(stringResource(R.string.home_look_as_style), stringResource(R.string.style_on), stringResource(R.string.style_off)),
    when (value) {
        null -> 0
        true -> 1
        false -> 2
    },
) { i -> onChange(if (i == 0) null else i == 1) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookColor(
    label: String,
    value: String?,
    onChange: (String?) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OptionLabel(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            BracketAction(stringResource(R.string.home_look_as_style), if (value == null) Palette.accent else Palette.muted) { onChange(null) }
            for (color in SWATCHES) {
                val picked = value == color
                Box(
                    Modifier
                        .size(28.dp)
                        .frame(if (picked) 2.dp else 1.dp, if (picked) Palette.accent else Palette.border, Palette.named(color) ?: Color.Transparent, radius = 8.dp)
                        .semantics { contentDescription = color }
                        .clickable { onChange(color) },
                )
            }
        }
    }
}

private val SWATCHES = listOf("background", "foreground", "accent", "red", "orange", "yellow", "green", "cyan", "blue", "magenta")
