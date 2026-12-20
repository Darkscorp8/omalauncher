package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook

data class BarIcon(
    val painter: Painter,
    val description: String,
    val onClick: () -> Unit,
    val danger: Boolean = false,
)

@Composable
fun BottomBar(
    primary: String? = null,
    onPrimary: () -> Unit = {},
    modifier: Modifier = Modifier,
    icons: List<BarIcon> = emptyList(),
) {
    val look = UiLook.current
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val line = 1.dp.toPx()
                drawLine(Palette.border, Offset(0f, line / 2), Offset(size.width, line / 2), line)
            }.padding(horizontal = look.space(12.dp), vertical = look.space(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.space(4.dp)),
    ) {
        for (icon in icons) {
            IconButton(icon.painter, icon.description, icon.onClick, tone = if (icon.danger) TextTone.Danger else TextTone.Muted)
        }
        Spacer(Modifier.weight(1f))
        primary?.let { Button(it, onPrimary, variant = ButtonVariant.Primary) }
    }
}

@Composable
fun ProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(LauncherStyle.shape(2.dp))
            .background(Palette.muted.copy(alpha = TRACK_ALPHA)),
    ) {
        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Palette.accent))
    }
}

private const val TRACK_ALPHA = 0.25f
