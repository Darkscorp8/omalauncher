package dev.omalauncher.ui.settings.style

import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.linux.LauncherFont
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.kit.PickerRow

internal fun fontRow(
    @StringRes label: Int,
    setting: Setting.Text,
    families: (StyleEnv) -> List<String>,
    special: Pair<String, Int>? = null,
    @StringRes hint: Int? = null,
): StyleRow =
    StyleRow(listOf(setting), Always) { env ->
        val store = env.runtime.style
        val selected = store.style[setting]
        val specialText = special?.let { stringResource(it.second) }
        val text = { family: String -> if (family == special?.first) specialText.orEmpty() else family }
        PickerRow(
            label = stringResource(label),
            value = text(selected),
            entries =
                pickerEntries(families(env), selected, text, verbatim = { family -> family != special?.first }) { family ->
                    store.update { it.with(setting, family) }
                },
            subtitle = hintText(hint),
        )
    }

internal val TEXT_GROUPS =
    listOf(
        StyleGroup(
            null,
            listOf(
                fontRow(R.string.style_font, Style.FONT, { env -> listOf(Style.SYSTEM_FONT) + env.runtime.terminalFont.families }, Style.SYSTEM_FONT to R.string.style_system_font)
                    .onlyWhen { _, linux -> linux },
                fontRow(
                    R.string.style_ui_font,
                    Style.UI_FONT,
                    { env -> listOf(Style.SAME) + (LauncherFont.SYSTEM_FAMILIES + env.runtime.terminalFont.textFamilies).distinct() },
                    Style.SAME to R.string.style_same_font,
                ),
                sliderRow(R.string.style_text_scale, Style.UI_TEXT_SCALE),
            ),
        ),
        StyleGroup(
            null,
            listOf(
                choiceRow(
                    R.string.style_case,
                    Style.UI_CASE,
                    mapOf("as-written" to R.string.style_case_as_written, "lower" to R.string.style_case_lower),
                ),
                choiceRow(
                    R.string.style_density,
                    Style.UI_DENSITY,
                    mapOf("compact" to R.string.style_density_compact, "normal" to R.string.style_density_normal, "roomy" to R.string.style_density_roomy),
                ),
            ),
        ),
    )

internal val textPage = StylePage(R.string.style_text, TEXT_GROUPS, monospaceFamilies = true, textFamilies = true)
