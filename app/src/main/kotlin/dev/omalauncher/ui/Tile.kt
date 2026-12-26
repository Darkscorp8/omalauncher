package dev.omalauncher.ui

import androidx.compose.runtime.Composable
import dev.omalauncher.widgets.render.frost
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.LauncherStyle
import androidx.compose.foundation.layout.padding

@Composable
fun Modifier.tile(
    focused: Boolean = false,
    glassByDefault: Boolean = true,
    shape: Shape = LauncherStyle.tileShape(LocalTileLook.current),
): Modifier {
    val look = LocalTileLook.current
    val glass = look.glass ?: glassByDefault
    val line = if (glass) LauncherStyle.tileLineWidth(look).toFloat().dp else 0.dp
    val framed =
        clip(shape).frost(if (glass && LauncherStyle.tileFrost(look)) Style.TILE_FROST_DP else 0.0) { 0f }.frame(
            if (focused) maxOf(line, 2.dp) else line,
            if (focused) LauncherStyle.focusBorder else LauncherStyle.tileLine(look),
            if (glass) LauncherStyle.tileColor(look).copy(alpha = LauncherStyle.tileOpacity(look).toFloat()) else Color.Transparent,
            shape,
        )
    return look.padding?.let { framed.padding(it.toFloat().dp) } ?: framed
}
