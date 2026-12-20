package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.familiarApps
import dev.omalauncher.apps.icons
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.kit.ScreenPreview
import dev.omalauncher.ui.home.showsLabel
import dev.omalauncher.ui.home.tileFrame
import dev.omalauncher.ui.home.tileIconSize
import dev.omalauncher.ui.home.TileLabel
import dev.omalauncher.ui.kit.PreviewIcon
import dev.omalauncher.ui.tile


private val labelNames = mapOf(Style.AUTO to R.string.style_labels_auto, Style.ON to R.string.style_on, Style.OFF to R.string.style_off)

private val pageTurnNames = mapOf("flat" to R.string.style_page_turn_flat, "curl" to R.string.style_page_turn_curl)

internal val HOME_GROUPS =
    listOf(
        StyleGroup(R.string.style_preview, listOf(StyleRow(emptyList(), Always) { env -> HomePreview(env.runtime) })),
        StyleGroup(null, listOf(countRow(R.string.style_columns, Style.COLUMNS))),
        StyleGroup(
            R.string.style_pages,
            listOf(
                flagRow(R.string.style_pages, R.string.style_pages_one, R.string.style_pages_auto, Style.FORCE_SINGLE_PAGE),
                flagRow(R.string.style_cover_screen, R.string.style_cover_upright, R.string.style_cover_turned, Style.COVER_SCREEN),
                flagRow(R.string.style_unfolded, R.string.style_unfolded_own, R.string.style_unfolded_pages, Style.UNFOLDED_LAYOUT),
                countRow(R.string.style_unfolded_columns, Style.UNFOLDED_COLUMNS).onlyWhen { style, _ -> style[Style.UNFOLDED_LAYOUT] },
                flagRow(R.string.style_landscape, R.string.style_unfolded_own, R.string.style_unfolded_pages, Style.LANDSCAPE_LAYOUT),
                countRow(R.string.style_landscape_columns, Style.LANDSCAPE_COLUMNS).onlyWhen { style, _ -> style[Style.LANDSCAPE_LAYOUT] },
            ),
        ),
        StyleGroup(
            null,
            listOf(
                stepCountRow(R.string.style_home_page, Style.HOME_PAGE),
                flagRow(R.string.style_empty_page_left, R.string.style_shown, R.string.style_hidden, Style.EMPTY_PAGE_LEFT),
                flagRow(R.string.style_empty_page_right, R.string.style_shown, R.string.style_hidden, Style.EMPTY_PAGE_RIGHT),
                flagRow(R.string.style_parallax, R.string.style_on, R.string.style_off, Style.PARALLAX),
                choiceRow(R.string.style_page_turn, Style.PAGE_TURN, pageTurnNames),
            ),
        ),
        StyleGroup(
            null,
            listOf(
                choiceRow(R.string.style_home_labels, Style.HOME_LABELS, labelNames),
                choiceRow(R.string.style_drawer_labels, Style.DRAWER_LABELS, labelNames),
            ),
        ),
        StyleGroup(
            R.string.style_recent_apps,
            listOf(
                flagRow(R.string.style_recent_apps, R.string.style_shown, R.string.style_hidden, Style.RECENT_APPS),
                barFileRow(STRIP_TEXTS).onlyWhen { style, _ -> style[Style.RECENT_APPS] },
            ),
        ),
    )

internal val homeStylePage = StylePage(R.string.style_home_screen, HOME_GROUPS)

@Composable
private fun HomePreview(runtime: Runtime) {
    val columns = runtime.style.style[Style.COLUMNS]
    val apps by remember(columns) { derivedStateOf { familiarApps(runtime, columns + 4) } }
    val mono = LauncherStyle.monochromeIcons
    val bare = LauncherStyle.bareAppIcons
    ScreenPreview(opacity = null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            for (i in 0 until columns) {
                val app = apps.getOrNull(i)
                PreviewApp(app?.label ?: stringResource(R.string.style_preview_app), app?.icons(runtime)?.let { if (mono) it.second else it.first }, Modifier.weight(1f).aspectRatio(1f))
            }
        }
        if (LauncherStyle.recentApps) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .then(if (bare) Modifier else Modifier.tile())
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (app in apps.drop(columns)) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                        PreviewIcon(app.label, app.icons(runtime).let { if (mono) it.second else it.first }, 30.dp, strip = true)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(32.dp).tile())
    }
}

@Composable
private fun PreviewApp(
    label: String,
    icon: ImageBitmap?,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier.tileFrame(focused = false).padding(4.dp)) {
        val showLabel = showsLabel()
        val iconSize = tileIconSize(showLabel)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            PreviewIcon(label, icon, iconSize)
            if (showLabel) TileLabel(label)
        }
    }
}
