package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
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
import dev.omalauncher.ui.frame

enum class BadgeTone { Neutral, Accent, Success, Warning, Danger }

@Composable
fun StatusBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.Neutral,
    verbatim: Boolean = false,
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
        BasicText(look.label(text, verbatim), style = Mono.copy(color = content, fontSize = look.textSize(TextSize.Small)), maxLines = 1)
    }
}

@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
    tone: BadgeTone = BadgeTone.Accent,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val color = tone.fill() ?: Palette.foreground
    Box(
        modifier
            .frame(1.dp, color, color.copy(alpha = TAG_TINT), radius = 6.dp)
            .padding(horizontal = look.space(5.dp), vertical = look.space(1.dp)),
    ) {
        BasicText(look.label(text, verbatim), style = Mono.copy(color = color, fontSize = look.textSize(TextSize.Small)))
    }
}

private const val TAG_TINT = 0.15f
private const val BANNER_TINT = 0.12f

@Composable
fun Banner(
    text: String,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Accent,
    verbatim: Boolean = false,
) {
    Text(
        text,
        modifier.fillMaxWidth().background(tone.color().copy(alpha = BANNER_TINT)).padding(8.dp),
        tone = tone,
        size = TextSize.Small,
        verbatim = verbatim,
    )
}

private fun BadgeTone.fill(): Color? =
    when (this) {
        BadgeTone.Neutral -> null
        BadgeTone.Accent -> Palette.accent
        BadgeTone.Success -> Palette.success
        BadgeTone.Warning -> Palette.warning
        BadgeTone.Danger -> Palette.red
    }
