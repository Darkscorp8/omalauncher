package dev.omalauncher.ui.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.ButtonStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.theme.NavigationLayout

enum class ButtonVariant { Primary, Secondary, Text, Danger, Positive }

internal const val TONAL_ALPHA = 0.18f

internal class Painted(
    val fill: Color,
    val border: Color?,
    val content: Color,
)

@Composable
fun Button(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Secondary,
    icon: String? = null,
    tint: Color? = null,
    verbatim: Boolean = false,
) {
    ButtonFace(label, modifier, variant, UiLook.current.buttonStyle, icon, tint, verbatim, radius = null, onClick = onClick)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ButtonRow(
    modifier: Modifier = Modifier,
    align: Alignment.Horizontal = Alignment.Start,
    content: @Composable FlowRowScope.() -> Unit,
) {
    val gap = UiLook.current.buttonGap()
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(gap, align),
        verticalArrangement = Arrangement.spacedBy(gap),
        itemVerticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

internal fun UiLook.buttonGap(): Dp = if (buttonStyle == ButtonStyle.Bracket) 0.dp else space(8.dp)

internal fun Modifier.bracketsFlush(look: UiLook): Modifier = if (look.buttonStyle == ButtonStyle.Bracket) offset(x = -look.space(8.dp)) else this

@Composable
internal fun ButtonFace(
    label: String,
    modifier: Modifier,
    variant: ButtonVariant,
    style: ButtonStyle,
    icon: String?,
    tint: Color?,
    verbatim: Boolean,
    radius: Dp?,
    onClick: (() -> Unit)?,
) {
    val look = UiLook.current
    val color = tint ?: variant.role()
    val text = look.label(label, verbatim)
    val source = remember { MutableInteractionSource() }
    val tap =
        if (onClick == null) {
            Modifier
        } else {
            Modifier.pressMotion(source).clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
        }
    if (style == ButtonStyle.Bracket) {
        Box(
            modifier
                .then(tap)
                .padding(horizontal = look.space(8.dp), vertical = look.space(6.dp)),
        ) {
            BasicText("[ $text ]", style = Mono.copy(color = color, fontSize = look.textSize(TextSize.Body)))
        }
        return
    }
    val painted = paint(style, variant, color)
    val face =
        if (look.navigation == NavigationLayout.Pixel && style == ButtonStyle.Filled && variant != ButtonVariant.Text) {
            modifier.pixelFrame(if (variant == ButtonVariant.Secondary) Palette.border else color, painted.fill, raised = true)
        } else {
            modifier.frame(
                width = if (painted.border == null) 0.dp else 1.dp,
                color = painted.border ?: Color.Transparent,
                fill = painted.fill,
                radius = radius ?: look.buttonCorners,
                corners = 1f,
            )
        }
    Row(
        face.then(tap)
            .padding(horizontal = look.space(14.dp), vertical = look.space(8.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null && look.buttonIcons) {
            Symbol(icon, painted.content, Modifier.padding(end = look.space(6.dp)), look.textSize(TextSize.Body))
        }
        BasicText(text, style = Mono.copy(color = painted.content, fontSize = look.textSize(TextSize.Body)))
    }
}

@Composable
fun PlainButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Foreground,
    small: Boolean = false,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val source = remember { MutableInteractionSource() }
    val padding = if (small) PaddingValues(horizontal = look.space(8.dp), vertical = look.space(6.dp)) else PaddingValues(horizontal = look.space(12.dp), vertical = look.space(8.dp))
    BasicText(
        look.label(label, verbatim),
        modifier
            .pressMotion(source)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(padding),
        style = Mono.copy(color = tone.color(), fontSize = look.textSize(if (small) TextSize.Small else TextSize.Body), textAlign = TextAlign.Center),
    )
}

@Composable
fun BlockButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Secondary,
    filled: Boolean = false,
    verbatim: Boolean = false,
) {
    val look = UiLook.current
    val tint = variant.role()
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .frame(
                width = if (filled) 0.dp else 1.dp,
                color = tint.copy(alpha = BLOCK_OUTLINE_ALPHA),
                fill = if (filled) tint else Color.Transparent,
                radius = 8.dp,
            ).pressMotion(source)
            .clickable(interactionSource = source, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(vertical = look.space(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(look.label(label, verbatim), style = Mono.copy(color = if (filled) Palette.background else tint, fontSize = look.textSize(TextSize.Body)))
    }
}

private const val BLOCK_OUTLINE_ALPHA = 0.6f

@Composable
fun IconButton(
    icon: Painter,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: TextTone = TextTone.Muted,
    badge: Boolean = false,
    tint: Color? = null,
) {
    val look = UiLook.current
    Box(
        modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
                role = Role.Button
            }.padding(look.space(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        KitIcon(icon, tint ?: tone.color())
        if (badge) {
            Frame(
                Modifier.align(Alignment.TopEnd).size(8.dp),
                line = FrameLine.None,
                fill = FrameFill.Danger,
                shape = FrameShape.Circle,
            ) {}
        }
    }
}

@Composable
internal fun KitIcon(
    icon: Painter,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Image(icon, null, modifier.size(20.dp), colorFilter = ColorFilter.tint(tint))
}

private fun ButtonVariant.role(): Color =
    when (this) {
        ButtonVariant.Primary -> Palette.accent
        ButtonVariant.Secondary -> Palette.foreground
        ButtonVariant.Text -> Palette.muted
        ButtonVariant.Danger -> Palette.red
        ButtonVariant.Positive -> Palette.green
    }

private fun paint(
    style: ButtonStyle,
    variant: ButtonVariant,
    color: Color,
): Painted {
    val strong = variant == ButtonVariant.Primary || variant == ButtonVariant.Danger || variant == ButtonVariant.Positive
    val quiet = variant == ButtonVariant.Text
    val clear = Color.Transparent
    return when (style) {
        ButtonStyle.Bracket, ButtonStyle.Text -> Painted(clear, null, color)
        ButtonStyle.Outline ->
            Painted(
                clear,
                when {
                    quiet -> null
                    strong -> color
                    else -> Palette.border
                },
                color,
            )
        ButtonStyle.Filled ->
            when {
                strong -> Painted(color, null, Palette.onFill(color))
                quiet -> Painted(clear, null, color)
                else -> Painted(Palette.surface2, null, color)
            }
        ButtonStyle.Tonal ->
            when {
                strong -> Painted(color.copy(alpha = TONAL_ALPHA), null, color)
                quiet -> Painted(clear, null, color)
                else -> Painted(Palette.surface2, null, color)
            }
    }
}
