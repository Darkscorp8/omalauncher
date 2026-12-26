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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import dev.omalauncher.theme.NavigationLayout
import dev.omalauncher.ui.tile
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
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
    val shape = look.shape(look.panelCorners)
    if (look.panelStyle == PanelStyle.Glass) {
        return glassPanel(look, shape, look.panelCorners.value * look.cornerScale).enterMotion(slides = true)
    }
    return frame(
        width = if (border == null) 0.dp else look.panelBorderWidth,
        color = border ?: Color.Transparent,
        fill = look.panelFill(),
        shape = shape,
    ).enterMotion(slides = true)
}

@Composable
internal fun Modifier.glassPanel(
    look: UiLook,
    shape: Shape,
    radius: Float,
    edge: Color? = look.panelBorder,
    width: Dp = look.panelBorderWidth,
    base: Color = look.panelBackground,
    frost: Double = look.panelFrost.value.toDouble(),
    opacity: Float = look.glassOpacity,
): Modifier {
    val shade = opacity.coerceIn(0.8f, 1f)
    val center = base.copy(alpha = shade)
    val lip = base.copy(alpha = if (shade == 1f) 1f else shade * 0.64f)
    val highlight = Color.White.copy(alpha = if (Palette.isLight) 0.2f else 0.045f)
    val glass =
        clip(shape).background(base.copy(alpha = 1f), shape)
            .frost(frost, refract = true) { radius }
            .drawWithCache {
                val band = (10.dp.toPx() / size.height.coerceAtLeast(1f)).coerceIn(0.001f, 0.25f)
                val tint = Brush.verticalGradient(0f to lip, band to center, 1f - band to center, 1f to lip)
                val glint = Brush.linearGradient(listOf(highlight, Color.Transparent, Palette.accent.copy(alpha = 0.04f)))
                onDrawBehind {
                    drawRect(tint)
                    drawRect(glint)
                }
            }
    if (edge == null || width <= 0.dp) return glass
    val rim = Brush.linearGradient(
        listOf(Color.White.copy(alpha = 0.68f), edge.copy(alpha = 0.32f), edge.copy(alpha = 0.12f), Color.White.copy(alpha = 0.42f)),
    )
    return glass.border(width, rim, shape)
}

@Composable
internal fun Modifier.promptSurface(focused: Boolean): Modifier {
    val look = UiLook.current
    if (look.navigation == NavigationLayout.Pixel) {
        return pixelFrame(if (focused) Palette.accent else Palette.border, Palette.background)
    }
    if (look.panelStyle != PanelStyle.Glass) return tile(focused)
    val radius = look.controlCorners * look.cornerScale
    return glassPanel(
        look, look.shape(look.controlCorners), radius.value,
        edge = if (focused) LauncherStyle.focusBorder else look.panelBorder,
        width = if (focused) 2.dp else look.panelBorderWidth,
        frost = if (LauncherStyle.tileFrost(dev.omalauncher.ui.LocalTileLook.current)) look.panelFrost.value.toDouble() else 0.0,
    )
}

internal fun Modifier.pixelFrame(edge: Color, fill: Color, raised: Boolean = false): Modifier =
    drawWithCache {
        val step = minOf(2.dp.roundToPx().toFloat(), size.minDimension / 8f)
        val height = size.height - if (raised) step else 0f
        fun Path.stairs(inset: Float, offset: Float = 0f) {
            val a = inset
            val b = size.width - inset
            val top = inset + offset
            val bottom = height - inset + offset
            val s = step
            moveTo(a + 2 * s, top)
            lineTo(b - 2 * s, top)
            lineTo(b - 2 * s, top + s)
            lineTo(b - s, top + s)
            lineTo(b - s, top + 2 * s)
            lineTo(b, top + 2 * s)
            lineTo(b, bottom - 2 * s)
            lineTo(b - s, bottom - 2 * s)
            lineTo(b - s, bottom - s)
            lineTo(b - 2 * s, bottom - s)
            lineTo(b - 2 * s, bottom)
            lineTo(a + 2 * s, bottom)
            lineTo(a + 2 * s, bottom - s)
            lineTo(a + s, bottom - s)
            lineTo(a + s, bottom - 2 * s)
            lineTo(a, bottom - 2 * s)
            lineTo(a, top + 2 * s)
            lineTo(a + s, top + 2 * s)
            lineTo(a + s, top + s)
            lineTo(a + 2 * s, top + s)
            close()
        }
        val outer = Path().apply {
            fillType = PathFillType.EvenOdd
            stairs(0f)
            stairs(step)
        }
        val inside = Path().apply { stairs(step) }
        val shadow = if (raised) Path().apply { stairs(0f, step) } else null
        onDrawBehind {
            if (shadow != null) drawPath(shadow, edge.copy(alpha = 0.55f))
            drawPath(outer, edge)
            drawPath(inside, fill)
        }
    }

@Composable
fun Modifier.screenPanel(keepClearOf: WindowInsets): Modifier {
    val look = UiLook.current
    if (!look.panelsWrapScreen) return panelFrame()
    val screen = LocalScreenShape.current
    val density = LocalDensity.current
    val border = look.panelBorder
    val bordered =
        when {
            look.panelStyle == PanelStyle.Glass -> glassPanel(look, screen, with(density) { screen.radius.toDp().value })
            border == null -> background(look.panelFill(), screen)
            else -> background(look.panelFill(), screen).screenBorder(look.panelBorderWidth, border, screen)
        }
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

fun Modifier.framed(
    line: FrameLine,
    width: Dp,
    fill: FrameFill,
    outline: Shape,
): Modifier = frame(width, line.color(), fill.color(), outline)

fun Modifier.screenBackground(): Modifier = background(Palette.background)

fun Modifier.screenFade(): Modifier = background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Palette.background.copy(alpha = 0.9f)))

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
    if (look.navigation == NavigationLayout.Pixel) return pixelFrame(border ?: Palette.border, look.dialogBackground)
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
        PanelStyle.Glass -> panelBackground
    }
