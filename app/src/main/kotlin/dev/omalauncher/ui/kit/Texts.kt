package dev.omalauncher.ui.kit

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.foundation.Image
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

enum class TextTone { Foreground, Subtle, Muted, Accent, Positive, Warning, Danger }

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Foreground,
    size: TextUnit = TextSize.Body,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    align: TextAlign? = null,
    softWrap: Boolean = true,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val style = Mono.copy(color = tone.color(), fontSize = look.textSize(size))
    BasicText(
        look.label(text, verbatim),
        modifier,
        style = if (align == null) style else style.copy(textAlign = align),
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
    )
}

@Composable
fun Icon(
    icon: Painter,
    description: String?,
    modifier: Modifier = Modifier,
    tone: TextTone? = null,
) {
    Image(icon, description, modifier, colorFilter = tone?.let { ColorFilter.tint(it.color()) })
}

@Composable
fun Icon(
    icon: ImageBitmap,
    description: String?,
    modifier: Modifier = Modifier,
    tone: TextTone? = null,
) {
    Image(icon, description, modifier, colorFilter = tone?.let { ColorFilter.tint(it.color()) })
}

internal fun TextTone.color(): Color =
    when (this) {
        TextTone.Foreground -> Palette.foreground
        TextTone.Subtle -> Palette.foreground.copy(alpha = SUBTLE_ALPHA)
        TextTone.Muted -> Palette.muted
        TextTone.Accent -> Palette.accent
        TextTone.Positive -> Palette.green
        TextTone.Warning -> Palette.warning
        TextTone.Danger -> Palette.red
    }

private const val SUBTLE_ALPHA = 0.8f
