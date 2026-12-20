package dev.omalauncher.ui.kit

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.ButtonStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

enum class ButtonVariant { Primary, Secondary, Text, Danger }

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
) {
    val look = UiLook.current
    val color = tint ?: variant.role()
    val text = look.label(label)
    val source = remember { MutableInteractionSource() }
    if (look.buttonStyle == ButtonStyle.Bracket) {
        Box(
            modifier
                .pressMotion(source)
                .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
                .padding(horizontal = look.space(8.dp), vertical = look.space(6.dp)),
        ) {
            BasicText("[ $text ]", style = Mono.copy(color = color, fontSize = look.textSize(TextSize.Body)))
        }
        return
    }
    val painted = paint(look, variant, color)
    Row(
        modifier
            .frame(
                width = if (painted.border == null) 0.dp else 1.dp,
                color = painted.border ?: Color.Transparent,
                fill = painted.fill,
                radius = look.buttonCorners,
                corners = 1f,
            ).pressMotion(source)
            .clickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick)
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
fun IconButton(
    icon: Painter,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Palette.muted,
    badge: Boolean = false,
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
    ) {
        KitIcon(icon, tint)
        if (badge) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(8.dp)
                    .background(Palette.red, CircleShape),
            )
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
    }

private fun paint(
    look: UiLook,
    variant: ButtonVariant,
    color: Color,
): Painted {
    val strong = variant == ButtonVariant.Primary || variant == ButtonVariant.Danger
    val quiet = variant == ButtonVariant.Text
    val clear = Color.Transparent
    return when (look.buttonStyle) {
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
