package dev.omalauncher.theme

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import dev.omalauncher.search.TargetSearchSource
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

fun hexColor(hex: String?): Color? {
    val h = hex?.trim()?.removePrefix("#") ?: return null
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        6 -> Color(0xFF000000 or v)
        8 -> Color(v)
        else -> null
    }
}

internal fun contrast(
    a: Color,
    b: Color,
): Float {
    val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (light + 0.05f) / (dark + 0.05f)
}

internal const val MIN_TEXT_CONTRAST = 4.5f

internal fun readableOn(
    fill: Color,
    background: Color,
    foreground: Color,
): Color {
    val theme = listOf(background, foreground).maxBy { contrast(it, fill) }
    if (contrast(theme, fill) >= MIN_TEXT_CONTRAST) return theme
    return listOf(Color.Black, Color.White).maxBy { contrast(it, fill) }
}

private const val MOST_TOWARD_TEXT = 0.6f

internal fun readable(
    color: Color,
    on: Color,
    text: Color,
    alsoOn: Color = on,
): Color {
    fun reads(ink: Color) = minOf(contrast(ink, on), contrast(ink, alsoOn)) >= MIN_TEXT_CONTRAST

    val most = if (reads(text)) 1f else MOST_TOWARD_TEXT
    var toward = 0f
    while (toward < most && !reads(lerp(color, text, toward))) toward += 0.05f
    return lerp(color, text, toward.coerceAtMost(most))
}

@Immutable
class ThemePalette(
    colors: Map<String, String>,
) {
    val named: Map<String, Color> = colors.mapNotNull { (k, v) -> hexColor(v)?.let { k to it } }.toMap()

    private fun color(
        key: String,
        fallback: Long,
    ) = named[key] ?: Color(fallback)

    val isLight = colors["mode"] == "light"
    val background = color("background", 0xFF1A1B26)
    val surface = color("lighter_background", 0xFF24283B)
    val overlay = background.copy(alpha = 0.9f)
    val foreground = color("foreground", 0xFFC0CAF5)
    val themeMuted =
        color("dark_foreground", 0xFF565F89).let { m ->
            // Omarchy's White theme: its dark_foreground is its lighter_background too.
            if (contrast(m, surface) < 1.2f) lerp(foreground, background, 0.5f) else m
        }
    val muted = readable(themeMuted, surface, foreground, alsoOn = background)
    val subtle = readable(lerp(background, foreground, 0.6f), surface, foreground, alsoOn = background)
    val themeAccent = color("accent", 0xFF7AA2F7)
    val accent = readable(themeAccent, surface, foreground, alsoOn = background)
    val border = color("muted", 0xFF414868)
    val red = readable(color("red", 0xFFF7768E), surface, foreground, alsoOn = background)
    val green = readable(color("green", 0xFF9ECE6A), surface, foreground, alsoOn = background)
    val success = green
    val warning = color("yellow", 0xFFE0AF68)
    val surface2 = lerp(surface, foreground, 0.1f)
    val scrim = background
    val onAccent = onFill(accent)

    fun onFill(fill: Color): Color = readableOn(fill, background, foreground)
}

/** The defaults above match Tokyo Night. */
object Palette {
    var current by mutableStateOf(ThemePalette(emptyMap()))
        private set

    fun apply(theme: Map<String, String>) {
        current = ThemePalette(theme)
    }

    fun restore(palette: ThemePalette) {
        current = palette
    }

    fun named(name: String): Color? = current.named[name]

    val isLight get() = current.isLight
    val background get() = current.background
    val surface get() = current.surface
    val overlay get() = current.overlay
    val foreground get() = current.foreground
    val muted get() = current.muted
    val themeMuted get() = current.themeMuted
    val subtle get() = current.subtle
    val themeAccent get() = current.themeAccent
    val accent get() = current.accent
    val border get() = current.border
    val red get() = current.red
    val green get() = current.green
    val success get() = current.success
    val warning get() = current.warning
    val surface2 get() = current.surface2
    val scrim get() = current.scrim
    val onAccent get() = current.onAccent

    fun onFill(fill: Color): Color = current.onFill(fill)

    val glass get() = background.copy(alpha = LauncherStyle.style[Style.TILE_OPACITY].toFloat())
}

object LauncherStyle {
    var style by mutableStateOf(Style())

    var font by mutableStateOf<FontFamily>(FontFamily.Monospace)

    var uiFont by mutableStateOf<FontFamily?>(null)

    val monochromeIcons get() = style[Style.MONOCHROME_ICONS]

    val monochromeDrawer get() = style[Style.MONOCHROME_DRAWER].let { if (it == Style.SAME) monochromeIcons else it == Style.ON }

    val homeLabels get() = style[Style.HOME_LABELS]

    val drawerLabels get() = style[Style.DRAWER_LABELS] != Style.OFF
    val pixelIcons get() = style[Style.ICON_STYLE] == Style.PIXEL_ICONS

    val bareAppIcons get() = !style[Style.APP_TILES]

    val recentApps get() = style[Style.RECENT_APPS]

    val appAnimation get() = style[Style.ANIMATION_PRESET] != "none" || style[Style.APP_ANIMATION]

    fun appTransition(
        bounds: dev.omalauncher.apps.BoundRect? = null,
        reduceMotion: Boolean = false,
    ): dev.omalauncher.apps.AppTransition =
        dev.omalauncher.apps.AppTransition.resolve(style, bounds, reduceMotion)

    val emptyPageLeft get() = style[Style.EMPTY_PAGE_LEFT]

    val emptyPageRight get() = style[Style.EMPTY_PAGE_RIGHT]

    val parallax get() = style[Style.PARALLAX]

    val pageTurn get() = style[Style.PAGE_TURN]

    val searchSources get() = style[Style.SEARCH_SOURCES]

    val activeSearchSources get() = if (style[Style.SEARCH_APPS]) searchSources + TargetSearchSource.ID else searchSources

    val searchWebEngine get() = style[Style.SEARCH_WEB_ENGINE]
    val searchAiEngine get() = style[Style.SEARCH_AI_ENGINE]

    val searchExplicitOnly get() = style[Style.SEARCH_INPUT_MODE] == Style.INPUT_MODE_EXPLICIT

    val homeBackgroundDim get() = style[Style.HOME_BACKGROUND_DIM]

    val homePage get() = style[Style.HOME_PAGE]

    val forceSinglePage get() = style[Style.FORCE_SINGLE_PAGE]

    /** A foldable's cover screen's window is wider than tall while the phone stands upright. */
    val coverScreen get() = style[Style.COVER_SCREEN]

    val unfoldedLayout get() = style[Style.UNFOLDED_LAYOUT]

    val landscapeLayout get() = style[Style.LANDSCAPE_LAYOUT]

    fun columnsFor(
        widthDp: Int,
        heightDp: Int,
    ): Int {
        if (widthDp >= 600 && unfoldedLayout) return style[Style.UNFOLDED_COLUMNS]
        if (widthDp > heightDp && landscapeLayout) return style[Style.LANDSCAPE_COLUMNS]
        return style[Style.COLUMNS]
    }

    val tileBorder: Color get() = color(style[Style.TILE_BORDER], Palette.border)

    val focusBorder: Color get() = color(style[Style.TILE_BORDER_FOCUSED], Palette.accent)

    val borderWidth: Dp get() = style[Style.TILE_BORDER_WIDTH].toFloat().dp

    val panelBorderWidth: Dp get() = UiLook.current.panelBorderWidth

    val panelsWrapScreen: Boolean get() = UiLook.current.panelsWrapScreen

    val focusWidth: Dp get() = maxOf(borderWidth, 2.dp)

    val cornerScale get() = UiLook.current.cornerScale

    fun shape(
        radius: Dp = 16.dp,
        scale: Float = cornerScale,
    ): Shape = UiLook.current.shape(radius, scale)

    fun tileColor(look: TileLook): Color = color(look.background ?: ColorSpec.THEME, Palette.background)

    fun tileOpacity(look: TileLook): Double = look.opacity ?: style[Style.TILE_OPACITY]

    fun tileFrost(look: TileLook): Boolean = look.frost ?: style[Style.TILE_FROST]

    fun tileLine(look: TileLook): Color = look.border?.let { color(it, Palette.border) } ?: tileBorder

    fun tileLineWidth(look: TileLook): Double = look.borderWidth ?: style[Style.TILE_BORDER_WIDTH]

    fun cornerScale(look: TileLook): Float = look.corners?.toFloat() ?: cornerScale

    fun tileShape(look: TileLook): Shape {
        val shape = TileShape.of(look.shape)
        return shape.outline(16.dp, if (shape == TileShape.Rounded) cornerScale(look) else ownCornerScale(look))
    }

    fun ownCornerScale(look: TileLook): Float = look.corners?.toFloat() ?: 1f

    fun barFill(bar: Style.Bar): Color? {
        if (!style[bar.framed]) return null
        return color(style[bar.background], Palette.background).copy(alpha = style[bar.opacity].toFloat())
    }

    fun barLineWidth(bar: Style.Bar): Dp = style[bar.borderWidth].toFloat().dp

    fun barLine(bar: Style.Bar): Color? =
        when (val spec = style[bar.border]) {
            ColorSpec.NONE -> null
            ColorSpec.THEME -> tileBorder
            else -> color(spec, Palette.border)
        }

    internal fun color(
        spec: String,
        theme: Color,
    ): Color =
        when {
            spec == ColorSpec.THEME -> theme
            spec.startsWith("#") -> hexColor(spec) ?: theme
            else -> Palette.named(spec) ?: theme
        }
}

enum class Corners(
    /** What launchers before style.toml saved. */
    val id: String,
    @StringRes val label: Int,
    val scale: Float,
) {
    Edge("edge", R.string.style_corners_edge, 0f),
    Soft("soft", R.string.style_corners_soft, 0.5f),
    Round("round", R.string.style_corners_round, 1f),
    ;

    companion object {
        /** Also takes the enum names ("Round") launchers before versioning saved. */
        fun of(id: String?) = entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Edge
    }
}
