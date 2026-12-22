package dev.omalauncher.ui.settings.style

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.SegmentedRow
import dev.omalauncher.ui.kit.SliderRow
import dev.omalauncher.ui.kit.StepperRow
import dev.omalauncher.ui.kit.SwitchRow

internal typealias AgentStart = (title: String, prompt: () -> AgentPrompt) -> Unit

internal class StyleEnv(
    val runtime: Runtime,
    val linux: Boolean,
    val open: (SettingsPage) -> Unit,
    val onAgent: AgentStart,
    val dragging: SnapshotStateMap<String, Double>,
)

@Composable
internal fun rememberStyleEnv(
    runtime: Runtime,
    open: (SettingsPage) -> Unit,
    onAgent: AgentStart,
): StyleEnv {
    val linux = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed
    val dragging = remember { mutableStateMapOf<String, Double>() }
    return StyleEnv(runtime, linux, open, onAgent, dragging)
}

internal val Always: (Style, Boolean) -> Boolean = { _, _ -> true }

internal class StyleRow(
    val settings: List<Setting<*>>,
    private val condition: (Style, Boolean) -> Boolean,
    val draw: @Composable (StyleEnv) -> Unit,
) {
    fun holds(style: Style, linux: Boolean) = condition(style, linux)

    fun onlyWhen(condition: (Style, Boolean) -> Boolean) = StyleRow(settings, condition, draw)
}

internal class StyleGroup(
    @StringRes val title: Int?,
    val rows: List<StyleRow>,
)

internal class StylePage(
    @StringRes val title: Int,
    val groups: List<StyleGroup>,
    val monospaceFamilies: Boolean = false,
    val textFamilies: Boolean = false,
    val linuxOnly: Boolean = false,
) {
    val settings: List<Setting<*>> get() = groups.flatMap { group -> group.rows.flatMap { it.settings } }
}

@Composable
internal fun StyleSubPage(
    page: StylePage,
    env: StyleEnv,
    onDismiss: () -> Unit,
) {
    OverlayPanel(stringResource(page.title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        if (page.monospaceFamilies || page.textFamilies) {
            LaunchedEffect(Unit) {
                if (page.monospaceFamilies) env.runtime.terminalFont.refreshFamilies(monospace = true)
                if (page.textFamilies) env.runtime.terminalFont.refreshFamilies(monospace = false)
            }
        }
        val style = env.runtime.style.style
        LazyColumn(contentPadding = LocalPanelScrollEnd.current) {
            items(page.groups) { group ->
                val rows = group.rows.filter { it.holds(style, env.linux) && (!page.linuxOnly || env.linux) }
                if (rows.isNotEmpty()) {
                    Group(group.title?.let { stringResource(it) }) {
                        for (row in rows) row.draw(env)
                    }
                }
            }
        }
    }
}

internal fun setDragging(
    env: StyleEnv,
    setting: Setting<Double>,
    value: Double?,
) {
    if (value == null) env.dragging.remove(setting.key) else env.dragging[setting.key] = value
}

internal fun hints(vararg parts: String?): String? = parts.filterNotNull().joinToString("\n").ifEmpty { null }

@Composable
internal fun hintText(@StringRes text: Int?): String? = text?.let { stringResource(it) }

internal fun flagRow(
    @StringRes label: Int,
    @StringRes on: Int,
    @StringRes off: Int,
    vararg settings: Setting.Flag,
    @StringRes hint: Int? = null,
): StyleRow {
    val all = settings.toList()
    return StyleRow(all, Always) { env ->
        val store = env.runtime.style
        val common = store.style.common(all)
        SwitchRow(
            label = stringResource(label),
            checked = common,
            onCheckedChange = { value -> store.update { it.with(all) { _ -> value } } },
            onLabel = stringResource(on),
            offLabel = stringResource(off),
            subtitle = hints(if (common == null) stringResource(R.string.style_differ) else null, hintText(hint)),
        )
    }
}

internal fun choiceRow(
    @StringRes label: Int,
    setting: Setting.Choice,
    names: Map<String, Int>,
    @StringRes hint: Int? = null,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val options = setting.options
        SegmentedRow(
            label = stringResource(label),
            options = options.map { stringResource(names.getValue(it)) },
            selected = options.indexOf(store.style[setting]),
            onSelect = { i -> store.update { it.with(setting, options[i]) } },
            subtitle = hintText(hint),
        )
    }

internal fun presetRow(
    @StringRes label: Int,
    setting: Setting.Number,
    presets: List<Pair<Int, Double>>,
    unit: String = "",
    note: @Composable (StyleEnv) -> String? = { null },
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val value = store.style[setting]
        val index = presets.indexOfFirst { it.second == value }
        val custom = if (index < 0) stringResource(R.string.style_custom, Toml.format(value) + unit) else null
        SegmentedRow(
            label = stringResource(label),
            options = presets.map { stringResource(it.first) },
            selected = index,
            onSelect = { i -> store.update { it.with(setting, presets[i].second) } },
            subtitle = hints(custom, note(env)),
        )
    }

internal fun countRow(
    @StringRes label: Int,
    setting: Setting.Count,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val counts = setting.range.toList()
        SegmentedRow(
            label = stringResource(label),
            options = counts.map(Int::toString),
            selected = counts.indexOf(store.style[setting]),
            onSelect = { i -> store.update { it.with(setting, counts[i]) } },
        )
    }

internal fun stepCountRow(
    @StringRes label: Int,
    setting: Setting.Count,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val value = store.style[setting]
        StepperRow(
            label = stringResource(label),
            value = value.toDouble(),
            range = setting.range.first.toDouble()..setting.range.last.toDouble(),
            onChange = { v -> store.update { it.with(setting, v.toInt()) } },
            format = { it.toInt().toString() },
            onReset = if (value != setting.default) ({ store.update { it.with(setting, setting.default) } }) else null,
        )
    }

internal fun stepRow(
    @StringRes label: Int,
    vararg settings: Setting.Number,
    @StringRes hint: Int? = null,
): StyleRow {
    val all = settings.toList()
    val first = all.first()
    return StyleRow(all, Always) { env ->
        val store = env.runtime.style
        val style = store.style
        val common = style.common(all)
        val differs = all.any { style[it] != it.default }
        StepperRow(
            label = stringResource(label),
            value = style[first],
            range = first.range,
            onChange = { v -> store.update { s -> s.with(all) { setting -> v.coerceIn(setting.range) } } },
            format = { Toml.format(it) + " dp" },
            subtitle = hints(if (common == null) stringResource(R.string.style_differ_step) else null, hintText(hint)),
            onReset = if (differs) ({ store.update { s -> s.with(all) { setting -> setting.default } } }) else null,
        )
    }
}

internal fun sliderRow(
    @StringRes label: Int,
    setting: Setting.Number,
    @StringRes hint: Int? = null,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        SliderRow(
            label = stringResource(label),
            value = store.style[setting],
            range = setting.range,
            onChange = { v -> store.update { it.with(setting, v) } },
            subtitle = hintText(hint),
            onReset = { store.update { it.with(setting, setting.default) } },
            onDrag = { v -> setDragging(env, setting, v) },
        )
    }

internal fun navRow(
    @StringRes label: Int,
    page: SettingsPage,
): StyleRow = StyleRow(emptyList(), Always) { env -> NavRow(stringResource(label), onClick = { env.open(page) }) }

internal fun pickerEntries(
    options: List<String>,
    selected: String?,
    text: (String) -> String,
    verbatim: (String) -> Boolean = { false },
    onPick: (String) -> Unit,
): List<MenuEntry> =
    options.map { option ->
        MenuEntry.Item(text(option), onClick = { onPick(option) }, current = option == selected, verbatim = verbatim(option))
    }
