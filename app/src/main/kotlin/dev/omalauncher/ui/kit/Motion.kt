package dev.omalauncher.ui.kit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import dev.omalauncher.theme.PanelStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.LocalEffectQuality
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.omalauncher.system.animatorsOff
import dev.omalauncher.theme.Motion
import dev.omalauncher.theme.UiLook

private const val ENTER_SUBTLE_MS = 150
private const val ENTER_NORMAL_MS = 240
private const val PRESS_MS = 90
private const val SLIDE_DP = 16f
private const val PRESS_SHRINK = 0.04f
private const val PRESS_FADE = 0.3f

@Composable
internal fun effectiveMotion(look: UiLook): Motion = motionFor(look.motion, animatorsOff(LocalContext.current.contentResolver))

internal fun motionFor(
    motion: Motion,
    animationsOff: Boolean,
): Motion = if (animationsOff) Motion.None else motion

@Composable
internal fun Modifier.enterMotion(slides: Boolean): Modifier {
    val motion = effectiveMotion(UiLook.current)
    if (motion == Motion.None) return this
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val progress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (motion == Motion.Normal) ENTER_NORMAL_MS else ENTER_SUBTLE_MS),
        label = "enter",
    )
    val slide = with(LocalDensity.current) { SLIDE_DP.dp.toPx() }
    val slideIn = slides && motion == Motion.Normal
    return graphicsLayer {
        alpha = progress
        if (slideIn) translationY = (1f - progress) * slide
    }
}

@Composable
internal fun Modifier.pressMotion(source: InteractionSource): Modifier {
    if (UiLook.current.panelStyle == PanelStyle.Glass) return glassLight(source)
    if (effectiveMotion(UiLook.current) == Motion.None) return this
    val pressed by source.collectIsPressedAsState()
    val down by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(PRESS_MS),
        label = "press",
    )
    return graphicsLayer {
        val scale = 1f - PRESS_SHRINK * down
        scaleX = scale
        scaleY = scale
        alpha = 1f - PRESS_FADE * down
    }
}

@Composable
internal fun Modifier.glassLight(source: InteractionSource): Modifier {
    val look = UiLook.current
    if (look.panelStyle != PanelStyle.Glass || !LocalEffectQuality.current.glassEffects || effectiveMotion(look) == Motion.None) return this
    var origin by remember(source) { mutableStateOf(Offset.Unspecified) }
    var held by remember(source) { mutableStateOf<PressInteraction.Press?>(null) }
    LaunchedEffect(source) {
        source.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press -> {
                    origin = event.pressPosition
                    held = event
                }
                is PressInteraction.Release -> if (held === event.press) held = null
                is PressInteraction.Cancel -> if (held === event.press) held = null
            }
        }
    }
    val strength by animateFloatAsState(if (held == null) 0f else 1f, tween(if (held == null) 160 else 60), label = "glass")
    val light = if (Palette.isLight) Palette.accent else Color.White
    return drawWithCache {
        val brushes = GlassLightBrushes()
        onDrawBehind {
            val alpha = strength
            if (alpha > 0f) {
                val spot = if (origin == Offset.Unspecified) center else origin
                drawRect(brushes.at(light, spot, 88.dp.toPx(), size), alpha = alpha)
            } else {
                brushes.clear()
            }
        }
    }
}
