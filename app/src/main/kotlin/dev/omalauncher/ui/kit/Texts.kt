package dev.omalauncher.ui.kit

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.foundation.Image
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize

enum class TextTone { Foreground, Subtle, Hint, Muted, Accent, Positive, Warning, Danger, Background }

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
    weight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    shrinkTo: TextUnit = TextUnit.Unspecified,
) {
    val look = UiLook.current
    val style =
        Mono.copy(
            color = tone.color(),
            fontSize = look.textSize(size),
            fontWeight = weight,
            lineHeight = if (lineHeight.isSpecified) look.textSize(lineHeight) else lineHeight,
        )
    BasicText(
        look.label(text, verbatim),
        modifier,
        style = if (align == null) style else style.copy(textAlign = align),
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
        autoSize = if (shrinkTo.isSpecified) TextAutoSize.StepBased(minFontSize = look.textSize(shrinkTo), maxFontSize = look.textSize(size)) else null,
    )
}

@Composable
fun Note(
    text: String,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Muted,
    verbatim: Boolean = false,
) = Text(text, modifier, tone = tone, size = TextSize.Small, verbatim = verbatim)

@Composable
fun uiString(
    @StringRes id: Int,
    vararg args: Any,
): String = UiLook.current.format(stringResource(id), args, LocalConfiguration.current.locales[0])

@Composable
fun uiPlural(
    @PluralsRes id: Int,
    quantity: Int,
    vararg args: Any,
): String = UiLook.current.format(pluralStringResource(id, quantity), args, LocalConfiguration.current.locales[0])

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
        TextTone.Hint -> Palette.foreground.copy(alpha = HINT_ALPHA)
        TextTone.Muted -> Palette.muted
        TextTone.Accent -> Palette.accent
        TextTone.Positive -> Palette.green
        TextTone.Warning -> Palette.warning
        TextTone.Danger -> Palette.red
        TextTone.Background -> Palette.background
    }

private const val SUBTLE_ALPHA = 0.8f
private const val HINT_ALPHA = 0.6f
