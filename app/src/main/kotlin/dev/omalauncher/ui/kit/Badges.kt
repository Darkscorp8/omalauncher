package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

enum class BadgeTone { Neutral, Accent, Success, Warning, Danger }

@Composable
fun StatusBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.Neutral,
) {
    val look = UiLook.current
    val fill = tone.fill()
    val content = if (fill == null) Palette.foreground else Palette.onFill(fill)
    Box(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(fill ?: Palette.surface2)
            .padding(horizontal = look.space(8.dp), vertical = look.space(2.dp)),
    ) {
        BasicText(look.label(text), style = Mono.copy(color = content, fontSize = look.textSize(TextSize.Small)), maxLines = 1)
    }
}

private fun BadgeTone.fill(): Color? =
    when (this) {
        BadgeTone.Neutral -> null
        BadgeTone.Accent -> Palette.accent
        BadgeTone.Success -> Palette.success
        BadgeTone.Warning -> Palette.warning
        BadgeTone.Danger -> Palette.red
    }
