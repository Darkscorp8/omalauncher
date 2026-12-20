package dev.omalauncher.ui.settings.style

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.kit.PickerRow
import dev.omalauncher.ui.kit.SegmentedRow
import dev.omalauncher.ui.kit.SliderRow
import dev.omalauncher.ui.kit.StepperRow
import dev.omalauncher.ui.kit.SwitchRow

private class LookState(
    val note: String?,
    val reset: (() -> Unit)?,
)

@Composable
private fun lookState(
    env: StyleEnv,
    setting: Setting<*>,
): LookState {
    val store = env.runtime.style
    val own = store.style.has(setting)
    return LookState(
        note = if (!own && store.presetStyle.has(setting)) stringResource(R.string.look_from_preset) else null,
        reset = if (own) ({ store.update { it.without(listOf(setting)) } }) else null,
    )
}

internal fun lookChoice(
    @StringRes label: Int,
    setting: Setting.Choice,
    names: Map<String, Int>,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        val options = setting.options
        SegmentedRow(
            label = stringResource(label),
            options = options.map { stringResource(names.getValue(it)) },
            selected = options.indexOf(store.style[setting]),
            onSelect = { i -> store.update { it.with(setting, options[i]) } },
            subtitle = state.note,
            onReset = state.reset,
        )
    }

internal fun lookFlag(
    @StringRes label: Int,
    setting: Setting.Flag,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        SwitchRow(
            label = stringResource(label),
            checked = store.style[setting],
            onCheckedChange = { value -> store.update { it.with(setting, value) } },
            onLabel = stringResource(R.string.style_on),
            offLabel = stringResource(R.string.style_off),
            subtitle = state.note,
            onReset = state.reset,
        )
    }

internal fun lookStep(
    @StringRes label: Int,
    setting: Setting.Number,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        StepperRow(
            label = stringResource(label),
            value = store.style[setting],
            range = setting.range,
            onChange = { v -> store.update { it.with(setting, v) } },
            format = { Toml.format(it) + " dp" },
            subtitle = state.note,
            onReset = state.reset,
        )
    }

internal fun lookSlider(
    @StringRes label: Int,
    setting: Setting.Number,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        SliderRow(
            label = stringResource(label),
            value = store.style[setting],
            range = setting.range,
            onChange = { v -> store.update { it.with(setting, v) } },
            subtitle = state.note,
            onReset = state.reset,
            onDrag = { v -> setDragging(env, setting, v) },
        )
    }

internal fun lookPresets(
    @StringRes label: Int,
    setting: Setting.Number,
    presets: List<Pair<Int, Double>>,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        val value = store.style[setting]
        val index = presets.indexOfFirst { it.second == value }
        val custom = if (index < 0) stringResource(R.string.style_custom, Toml.format(value)) else null
        SegmentedRow(
            label = stringResource(label),
            options = presets.map { stringResource(it.first) },
            selected = index,
            onSelect = { i -> store.update { it.with(setting, presets[i].second) } },
            subtitle = hints(custom, state.note),
            onReset = state.reset,
        )
    }

internal fun lookColor(
    @StringRes label: Int,
    setting: Setting.Color,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val state = lookState(env, setting)
        PickerRow(
            label = stringResource(label),
            value = store.style[setting],
            entries =
                pickerEntries(colorChoices(setting), store.style[setting], { it }) { picked ->
                    store.update { it.with(setting, picked) }
                },
            subtitle = state.note,
            onReset = state.reset,
        )
    }

private val LOOK_COLORS = listOf(ColorSpec.THEME, "background", "foreground", "accent", "muted", "red", "green", "yellow", "blue", "magenta", "cyan")

private fun colorChoices(setting: Setting.Color): List<String> = if (setting.noneAllowed) LOOK_COLORS + ColorSpec.NONE else LOOK_COLORS
