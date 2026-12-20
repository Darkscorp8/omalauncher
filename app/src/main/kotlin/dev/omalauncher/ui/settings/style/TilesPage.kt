package dev.omalauncher.ui.settings.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.kit.ScreenPreview
import dev.omalauncher.ui.tile


internal val TILES_GROUPS =
    listOf(
        StyleGroup(
            R.string.style_preview,
            listOf(StyleRow(emptyList(), Always) { env -> WidgetPreview(env.dragging[Style.TILE_OPACITY.key]) }),
        ),
        StyleGroup(
            R.string.style_widgets,
            listOf(
                stepRow(R.string.style_gaps_in, Style.GAPS_IN),
                stepRow(R.string.style_gaps_out, Style.GAPS_OUT),
                stepRow(R.string.style_border_width, Style.TILE_BORDER_WIDTH),
                sliderRow(R.string.style_opacity, Style.TILE_OPACITY),
                flagRow(R.string.style_frosted_glass, R.string.style_on, R.string.style_off, Style.TILE_FROST),
            ),
        ),
        StyleGroup(
            R.string.style_home_apps,
            listOf(
                flagRow(R.string.style_home_apps, R.string.style_boxed, R.string.style_icon_only, Style.APP_TILES),
            ),
        ),
    )

internal val tilesPage = StylePage(R.string.style_page_tiles, TILES_GROUPS)

@Composable
private fun WidgetPreview(opacity: Double?) {
    ScreenPreview(opacity) {
        Box(Modifier.fillMaxWidth().height(40.dp).tile())
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(HomeGap)) {
            Box(Modifier.weight(1f).fillMaxHeight().tile())
            Box(Modifier.weight(1f).fillMaxHeight().tile(focused = true))
        }
    }
}
