package dev.omalauncher.ui.settings.style

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.apps.IconPack
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.PickerRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val sameNames = mapOf(Style.SAME to R.string.style_same, Style.ON to R.string.style_on, Style.OFF to R.string.style_off)

private val shapeNames =
    mapOf(
        Style.SHAPE_NONE to R.string.style_shape_none,
        "circle" to R.string.style_shape_circle,
        "squircle" to R.string.style_shape_squircle,
        "rounded" to R.string.style_shape_rounded,
    )

private val launcherIconNames =
    mapOf(
        Style.SMOOTH_ICONS to R.string.style_icons_smooth,
        Style.PIXEL_ICONS to R.string.style_icons_pixel,
    )

internal val ICONS_GROUPS =
    listOf(
        StyleGroup(
            null,
            listOf(
                flagRow(R.string.style_icons, R.string.style_monochrome, R.string.style_colored, Style.MONOCHROME_ICONS),
                StyleRow(listOf(Style.ICON_PACK), Always) { env -> IconPackRow(env.runtime) },
                navRow(R.string.icons_row, SettingsPage.Icons),
                choiceRow(R.string.style_icons_drawer, Style.MONOCHROME_DRAWER, sameNames),
            ),
        ),
        StyleGroup(
            null,
            listOf(
                choiceRow(R.string.style_shape, Style.ICON_SHAPE, shapeNames),
                flagRow(R.string.style_backplate, R.string.style_on, R.string.style_off, Style.ICON_BACKPLATE),
            ),
        ),
        StyleGroup(
            null,
            listOf(choiceRow(R.string.style_launcher_icons, Style.ICON_STYLE, launcherIconNames)),
        ),
    )

internal val iconsPage = StylePage(R.string.style_icons, ICONS_GROUPS)

@Composable
private fun IconPackRow(runtime: Runtime) {
    val store = runtime.style
    val context = LocalContext.current
    val packs by produceState(emptyList<Pair<String, String>>()) { value = withContext(Dispatchers.IO) { IconPack.installed(context) } }
    val selected = store.style[Style.ICON_PACK]
    val none = stringResource(R.string.style_icon_pack_none)
    val names = packs.toMap()
    val label = { pkg: String? -> if (pkg == null) none else names[pkg] ?: pkg }
    val options = listOf<String?>(null) + packs.map { it.first } + listOfNotNull(selected?.takeIf { it !in names })
    PickerRow(
        label = stringResource(R.string.style_icon_pack),
        value = label(selected),
        entries =
            options.map { pkg ->
                MenuEntry.Item(label(pkg), onClick = { store.update { it.with(Style.ICON_PACK, pkg) } }, current = pkg == selected, verbatim = pkg != null)
            },
    )
}
