package dev.omalauncher.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.PanelStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.LocalScreenShape
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.screenBorder
import dev.omalauncher.widgets.render.frost

enum class SurfaceKind { Panel, Dialog }

@Composable
fun Surface(
    modifier: Modifier = Modifier,
    kind: SurfaceKind = SurfaceKind.Panel,
    content: @Composable BoxScope.() -> Unit,
) {
    val frame =
        when (kind) {
            SurfaceKind.Panel -> Modifier.panelFrame()
            SurfaceKind.Dialog -> Modifier.dialogFrame(UiLook.current)
        }
    Box(modifier.then(frame), content = content)
}

@Composable
fun Modifier.panelFrame(): Modifier {
    val look = UiLook.current
    val border = look.panelBorder
    return frost(if (look.panelStyle == PanelStyle.Glass) look.panelFrost.value.toDouble() else 0.0) { look.panelCorners.value * look.cornerScale }
        .frame(
            width = if (border == null) 0.dp else look.panelBorderWidth,
            color = border ?: Color.Transparent,
            fill = look.panelFill(),
            radius = look.panelCorners,
        ).enterMotion(slides = true)
}

@Composable
fun Modifier.screenPanel(keepClearOf: WindowInsets): Modifier {
    val look = UiLook.current
    if (!look.panelsWrapScreen) return panelFrame()
    val screen = LocalScreenShape.current
    val density = LocalDensity.current
    val border = look.panelBorder
    val blur = if (look.panelStyle == PanelStyle.Glass) look.panelFrost.value.toDouble() else 0.0
    val filled =
        frost(blur) { with(density) { screen.radius.toDp().value } }
            .background(look.panelFill(), screen)
    val bordered = if (border == null) filled else filled.screenBorder(look.panelBorderWidth, border, screen)
    return bordered.windowInsetsPadding(keepClearOf).enterMotion(slides = true)
}

@Composable
fun Scrim(
    modifier: Modifier = Modifier,
    dim: Float = UiLook.current.panelDim,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().background(Palette.scrim.copy(alpha = dim)).enterMotion(slides = false), content = content)
}

enum class FrameLine { None, Border, Faint, Muted, Accent, Danger }

enum class FrameFill { Clear, Surface, Background, Glass, Overlay, Tint, Accent, Danger }

enum class FrameShape { Rounded, Circle }

@Composable
fun Frame(
    modifier: Modifier = Modifier,
    radius: Dp = 12.dp,
    line: FrameLine = FrameLine.Border,
    width: Dp = 1.dp,
    fill: FrameFill = FrameFill.Clear,
    fillAlpha: Float = 1f,
    lineAlpha: Float = 1f,
    shape: FrameShape = FrameShape.Rounded,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.framed(line, width, fill, radius, fillAlpha, lineAlpha, shape), contentAlignment, content = content)
}

@Composable
fun Frame(
    modifier: Modifier = Modifier,
    radius: Dp = 12.dp,
    line: FrameLine = FrameLine.Border,
    width: Dp = 1.dp,
    fill: Color,
    fillAlpha: Float = 1f,
    lineAlpha: Float = 1f,
    shape: FrameShape = FrameShape.Rounded,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.framed(line, width, fill, radius, fillAlpha, lineAlpha, shape), contentAlignment, content = content)
}

fun Modifier.framed(
    line: FrameLine = FrameLine.Border,
    width: Dp = 1.dp,
    fill: FrameFill = FrameFill.Clear,
    radius: Dp = 12.dp,
    fillAlpha: Float = 1f,
    lineAlpha: Float = 1f,
    shape: FrameShape = FrameShape.Rounded,
): Modifier = framed(line, width, fill.color(), radius, fillAlpha, lineAlpha, shape)

fun Modifier.framed(
    line: FrameLine = FrameLine.Border,
    width: Dp = 1.dp,
    fill: Color,
    radius: Dp = 12.dp,
    fillAlpha: Float = 1f,
    lineAlpha: Float = 1f,
    shape: FrameShape = FrameShape.Rounded,
): Modifier {
    val lineColor = line.color()
    val clipShape = if (shape == FrameShape.Circle) CircleShape else LauncherStyle.shape(radius)
    return frame(
        width = if (line == FrameLine.None) 0.dp else width,
        color = lineColor.copy(alpha = lineColor.alpha * lineAlpha),
        fill = fill.copy(alpha = fill.alpha * fillAlpha),
        shape = clipShape,
    )
}

fun Modifier.screenBackground(): Modifier = background(Palette.background)

fun Modifier.screenBackground(alpha: Float): Modifier = background(Palette.background.copy(alpha = alpha))

fun Modifier.frameBorder(
    line: FrameLine,
    width: Dp,
    radius: Dp,
): Modifier = border(width, line.color(), LauncherStyle.shape(radius))

private const val FAINT_ALPHA = 0.4f

private fun FrameLine.color(): Color =
    when (this) {
        FrameLine.None -> Color.Transparent
        FrameLine.Border -> Palette.border
        FrameLine.Faint -> Palette.border.copy(alpha = FAINT_ALPHA)
        FrameLine.Muted -> Palette.muted
        FrameLine.Accent -> Palette.accent
        FrameLine.Danger -> Palette.red
    }

private fun FrameFill.color(): Color =
    when (this) {
        FrameFill.Clear -> Color.Transparent
        FrameFill.Surface -> Palette.surface
        FrameFill.Background -> Palette.background
        FrameFill.Glass -> Palette.glass
        FrameFill.Overlay -> Palette.overlay
        FrameFill.Tint -> Palette.accent.copy(alpha = TONAL_ALPHA)
        FrameFill.Accent -> Palette.accent
        FrameFill.Danger -> Palette.red
    }

@Composable
private fun Modifier.dialogFrame(look: UiLook): Modifier {
    val border = look.panelBorder
    return frame(
        width = if (border == null) 0.dp else look.panelBorderWidth,
        color = border ?: Color.Transparent,
        fill = look.dialogBackground,
        radius = look.dialogCorners,
    ).enterMotion(slides = true)
}

private fun UiLook.panelFill(): Color =
    when (panelStyle) {
        PanelStyle.Outline -> panelBackground
        PanelStyle.Filled -> Palette.surface
        PanelStyle.Glass -> panelBackground.copy(alpha = glassOpacity)
    }
