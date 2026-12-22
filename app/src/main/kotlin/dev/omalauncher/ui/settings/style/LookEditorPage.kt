package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.shareTextFile
import dev.omalauncher.theme.Corners
import dev.omalauncher.theme.LookChoice
import dev.omalauncher.theme.LookPresets
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Input
import dev.omalauncher.ui.kit.LookPreview
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.PreviewBackdrop

private val PANEL_STYLES = mapOf("outline" to R.string.look_opt_outline, "filled" to R.string.look_opt_filled, "glass" to R.string.look_opt_glass)
private val BUTTON_STYLES =
    mapOf(
        "bracket" to R.string.look_opt_bracket,
        "text" to R.string.look_opt_text,
        "outline" to R.string.look_opt_outline,
        "filled" to R.string.look_opt_filled,
        "tonal" to R.string.look_opt_tonal,
    )
private val CHIP_STYLES = mapOf("outline" to R.string.look_opt_outline, "tonal" to R.string.look_opt_tonal, "filled" to R.string.look_opt_filled)
private val SWITCH_STYLES = mapOf("segments" to R.string.look_opt_segments, "track" to R.string.look_opt_track)
private val FIELD_STYLES = mapOf("underline" to R.string.look_opt_underline, "filled" to R.string.look_opt_filled, "outline" to R.string.look_opt_outline)
private val LAYOUTS =
    mapOf(
        "auto" to R.string.style_labels_auto,
        "list" to R.string.look_opt_list,
        "tiles" to R.string.style_page_tiles,
        "pixel" to R.string.look_layout_pixel,
        "metro" to R.string.look_layout_metro,
    )
private val GROUP_STYLES =
    mapOf("none" to R.string.look_opt_none, "lines" to R.string.look_opt_lines, "cards" to R.string.look_opt_cards, "outlined" to R.string.look_opt_outlined)
private val MENU_STYLES = mapOf("list" to R.string.look_opt_list, "sheet" to R.string.look_opt_sheet)
private val MOTION_STYLES = mapOf("none" to R.string.look_opt_none, "subtle" to R.string.look_opt_subtle, "normal" to R.string.style_density_normal)

private val CORNER_PRESETS = Corners.entries.map { it.label to it.scale.toDouble() }

internal val LOOK_EDITOR_GROUPS =
    listOf(
        StyleGroup(
            R.string.style_preview,
            listOf(
                StyleRow(emptyList(), Always) { env ->
                    PreviewBackdrop(env.runtime.themes.backdrop, Modifier.fillMaxWidth()) { LookPreview(Modifier.fillMaxWidth(), env.open) }
                },
            ),
        ),
        StyleGroup(null, listOf(StyleRow(emptyList(), Always) { env -> LookActions(env.runtime) })),
        StyleGroup(R.string.style_corners, listOf(lookPresets(R.string.style_corners, Style.CORNER_SCALE, CORNER_PRESETS))),
        StyleGroup(
            R.string.look_group_panels,
            listOf(
                lookChoice(R.string.look_style, Style.PANELS_STYLE, PANEL_STYLES),
                lookStep(R.string.style_corners, Style.PANELS_CORNERS),
                lookColor(R.string.style_bars_background, Style.PANELS_BACKGROUND),
                lookColor(R.string.look_border, Style.PANELS_BORDER),
                lookStep(R.string.look_blur, Style.PANELS_FROST),
                lookSlider(R.string.look_dim, Style.PANELS_DIM),
            ),
        ),
        StyleGroup(
            R.string.look_group_dialogs,
            listOf(
                lookStep(R.string.style_corners, Style.DIALOGS_CORNERS),
                lookColor(R.string.style_bars_background, Style.DIALOGS_BACKGROUND),
                lookStep(R.string.look_field_corners, Style.DIALOGS_FIELD_CORNERS),
                lookColor(R.string.look_field_background, Style.DIALOGS_FIELD_BACKGROUND),
            ),
        ),
        StyleGroup(
            R.string.look_group_buttons,
            listOf(
                lookChoice(R.string.look_style, Style.BUTTONS_STYLE, BUTTON_STYLES),
                lookSlider(R.string.style_corners, Style.BUTTONS_CORNERS),
                lookFlag(R.string.style_icons, Style.BUTTONS_ICONS),
            ),
        ),
        StyleGroup(
            R.string.look_group_chips,
            listOf(
                lookChoice(R.string.look_style, Style.CHIPS_STYLE, CHIP_STYLES),
                lookStep(R.string.style_corners, Style.CHIPS_CORNERS),
            ),
        ),
        StyleGroup(
            R.string.look_group_controls,
            listOf(
                lookStep(R.string.style_corners, Style.CONTROLS_CORNERS),
                lookChoice(R.string.look_switches, Style.SWITCHES_STYLE, SWITCH_STYLES),
            ),
        ),
        StyleGroup(
            R.string.look_group_fields,
            listOf(
                lookChoice(R.string.look_style, Style.FIELDS_STYLE, FIELD_STYLES),
                lookStep(R.string.style_corners, Style.FIELDS_CORNERS),
            ),
        ),
        StyleGroup(
            R.string.look_group_groups,
            listOf(
                lookChoice(R.string.look_layout, Style.UI_LAYOUT, LAYOUTS),
                lookChoice(R.string.look_style, Style.GROUPS_STYLE, GROUP_STYLES),
                lookStep(R.string.style_corners, Style.GROUPS_CORNERS),
                lookColor(R.string.style_bars_background, Style.GROUPS_BACKGROUND),
                lookFlag(R.string.look_dividers, Style.ROWS_DIVIDERS),
            ),
        ),
        StyleGroup(
            R.string.look_group_menus,
            listOf(
                lookChoice(R.string.look_style, Style.MENUS_STYLE, MENU_STYLES),
                lookStep(R.string.style_corners, Style.MENUS_CORNERS),
                lookColor(R.string.look_border, Style.MENUS_BORDER),
                lookSlider(R.string.look_dim, Style.MENUS_DIM),
            ),
        ),
        StyleGroup(
            R.string.style_widgets,
            listOf(
                lookColor(R.string.look_border, Style.TILE_BORDER),
                lookColor(R.string.look_border_focused, Style.TILE_BORDER_FOCUSED),
            ),
        ),
        StyleGroup(
            R.string.style_status_bar,
            listOf(
                lookColor(R.string.style_bars_background, Style.STATUS_BAR.background),
                lookSlider(R.string.style_opacity, Style.STATUS_BAR.opacity),
                lookColor(R.string.look_border, Style.STATUS_BAR.border),
            ),
        ),
        StyleGroup(
            R.string.look_group_navigation_bar,
            listOf(
                lookColor(R.string.style_bars_background, Style.NAVIGATION_BAR.background),
                lookSlider(R.string.style_opacity, Style.NAVIGATION_BAR.opacity),
                lookColor(R.string.look_border, Style.NAVIGATION_BAR.border),
            ),
        ),
        StyleGroup(
            R.string.look_motion,
            listOf(lookChoice(R.string.look_motion, Style.MOTION_UI, MOTION_STYLES)),
        ),
    )

internal val lookEditorPage = StylePage(R.string.look_editor_title, LOOK_EDITOR_GROUPS)

private class PresetSave(
    val name: String,
    val file: String,
)

@Composable
private fun LookActions(runtime: Runtime) {
    val store = runtime.style
    val context = LocalContext.current
    val looks by produceState(emptyList<LookChoice>(), runtime.themes.picked) { LookPresets.listing(context, runtime.themes.picked).collect { value = it } }
    var resetting by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf<PresetSave?>(null) }

    fun save(save: PresetSave) {
        val text = LookPresets.encode(save.name, LOOK_DESCRIPTION, store.style)
        store.savePreset(save.file, text)
    }

    NavRow(stringResource(R.string.look_reset_preset), onClick = { resetting = true }, chevron = false)
    NavRow(stringResource(R.string.look_save_preset), onClick = { saving = true }, chevron = false)
    NavRow(
        stringResource(R.string.look_share),
        onClick = {
            val selected = LookPresets.selectedChoice(store.style[Style.UI_LOOK], looks)
            val name = looks.firstOrNull { it.choice == selected }?.name ?: selected
            context.shareTextFile(LookPresets.shareFileName(name), LookPresets.encode(name, LOOK_DESCRIPTION, store.style))
        },
        chevron = false,
    )
    if (resetting) {
        Confirm(
            title = stringResource(R.string.look_reset_title),
            message = stringResource(R.string.look_reset_message),
            onDismiss = { resetting = false },
            onConfirm = {
                resetting = false
                store.update { it.without(Style.LOOK) }
            },
            confirm = stringResource(R.string.kit_reset),
            danger = true,
        )
    }
    if (saving) {
        Input(
            title = stringResource(R.string.look_save_preset),
            message = stringResource(R.string.look_save_hint),
            onDismiss = { saving = false },
            onConfirm = { typed ->
                val file = LookPresets.fileName(typed) ?: return@Input
                val save = PresetSave(typed, file)
                if (looks.any { it.choice == file }) {
                    replacing = save
                } else {
                    saving = false
                    save(save)
                }
            },
        )
    }
    replacing?.let { pending ->
        Confirm(
            title = stringResource(R.string.look_overwrite_title, pending.file),
            message = stringResource(R.string.look_overwrite_message),
            onDismiss = { replacing = null },
            onConfirm = {
                replacing = null
                saving = false
                save(pending)
            },
            confirm = stringResource(R.string.style_replace),
            danger = true,
            verbatim = true,
        )
    }
}

private const val LOOK_DESCRIPTION = "saved from the look editor"
