package dev.omalauncher.widgets.render

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.ButtonStyle
import dev.omalauncher.theme.ChipStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.kit.ButtonFace
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.ChipFace
import dev.omalauncher.ui.kit.SwitchFace
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.lang.text

@Composable
internal fun ButtonVariantNode(
    p: Props,
    mod: Modifier,
) {
    val color = p.color("color") { Palette.accent }
    ButtonFace(
        label = p.observe("text")?.text().orEmpty(),
        modifier = mod,
        variant = ButtonVariant.Primary,
        style = ButtonStyle.named(p.observe("variant")?.toString()),
        icon = null,
        tint = color(),
        verbatim = true,
        radius = radiusOf(p),
        onClick = null,
    )
}

@Composable
internal fun ChipNode(
    p: Props,
    mod: Modifier,
) {
    ChipFace(
        label = p.observe("text")?.text().orEmpty(),
        selected = p.observe("selected")?.truthy == true,
        modifier = mod,
        style = ChipStyle.named(p.observe("variant")?.toString()),
        toggle = p.has("selected"),
        verbatim = true,
        highlighted = false,
        leading = null,
        radius = radiusOf(p),
        onClick = null,
    )
}

@Composable
internal fun SwitchNode(
    p: Props,
    mod: Modifier,
) {
    SwitchFace(
        checked = p.observe("selected")?.truthy == true,
        onLabel = stringResource(R.string.kit_on),
        offLabel = stringResource(R.string.kit_off),
        modifier = mod,
    )
}

@Composable
private fun radiusOf(p: Props): Dp? = p.observe("radius")?.num()?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()?.dp
