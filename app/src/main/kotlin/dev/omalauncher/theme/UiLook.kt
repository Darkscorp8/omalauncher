package dev.omalauncher.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.compose.ui.unit.sp

enum class Density { Compact, Normal, Roomy }

enum class LetterCase { AsWritten, Lower }

enum class PanelStyle { Outline, Filled, Glass }

enum class ButtonStyle {
    Bracket,
    Text,
    Outline,
    Filled,
    Tonal,
    ;

    companion object {
        fun named(word: String?): ButtonStyle = entries.firstOrNull { it.name.lowercase() == word } ?: Bracket
    }
}

enum class ChipStyle {
    Outline,
    Tonal,
    Filled,
    ;

    companion object {
        fun named(word: String?): ChipStyle = entries.firstOrNull { it.name.lowercase() == word } ?: Outline
    }
}

enum class SwitchStyle { Segments, Track }

enum class FieldStyle { Underline, Filled, Outline }

enum class GroupStyle { None, Lines, Cards, Outlined }

enum class MenuStyle { List, Sheet }

enum class NavigationLayout { Classic, List, Tiles, Glass, Pixel, Metro }

enum class Motion { None, Subtle, Normal }

class UiLook(
    private val style: Style,
) {
    val cornerScale: Float get() = style[Style.CORNER_SCALE].toFloat()

    val panelBorderWidth: Dp get() = style[Style.SCREEN_BORDER_WIDTH].toFloat().dp

    val panelsWrapScreen: Boolean get() = style[Style.SCREEN_WRAP]

    fun shape(
        radius: Dp,
        scale: Float = cornerScale,
    ): Shape = if (scale == 0f) RectangleShape else RoundedCornerShape(radius * scale)

    val density: Density
        get() =
            when (style[Style.UI_DENSITY]) {
                "compact" -> Density.Compact
                "roomy" -> Density.Roomy
                else -> Density.Normal
            }

    val spaceScale: Float
        get() =
            when (density) {
                Density.Compact -> 0.75f
                Density.Normal -> 1f
                Density.Roomy -> 1.25f
            }

    fun space(dp: Dp): Dp = dp * spaceScale

    val fontFamily: String? get() = style[Style.UI_FONT].takeUnless { it == Style.SAME }

    val textScale: Float get() = style[Style.UI_TEXT_SCALE].toFloat()

    fun textSize(size: TextUnit): TextUnit = (size.value * textScale).sp

    val letterCase: LetterCase get() = if (style[Style.UI_CASE] == "lower") LetterCase.Lower else LetterCase.AsWritten

    fun label(
        text: String,
        verbatim: Boolean = false,
    ): String = if (verbatim || letterCase == LetterCase.AsWritten) text else text.lowercase()

    fun format(
        template: String,
        args: Array<out Any>,
        locale: Locale,
    ): String = formatTemplate(template, letterCase == LetterCase.Lower, args, locale)

    val glassOpacity: Float get() = style[Style.TILE_OPACITY].toFloat()

    val panelStyle: PanelStyle
        get() =
            when (style[Style.PANELS_STYLE]) {
                "filled" -> PanelStyle.Filled
                "glass" -> PanelStyle.Glass
                else -> PanelStyle.Outline
            }

    val panelCorners: Dp get() = style[Style.PANELS_CORNERS].toFloat().dp

    val panelBackground: Color get() = LauncherStyle.color(style[Style.PANELS_BACKGROUND], Palette.background)

    val panelBorder: Color? get() = line(style[Style.PANELS_BORDER], Palette.accent)

    val panelFrost: Dp get() = style[Style.PANELS_FROST].toFloat().dp

    val panelDim: Float get() = style[Style.PANELS_DIM].toFloat()

    val dialogCorners: Dp get() = style[Style.DIALOGS_CORNERS].toFloat().dp

    val dialogBackground: Color get() = LauncherStyle.color(style[Style.DIALOGS_BACKGROUND], Palette.surface)

    val dialogFieldCorners: Dp get() = style[Style.DIALOGS_FIELD_CORNERS].toFloat().dp

    val dialogFieldBackground: Color get() = LauncherStyle.color(style[Style.DIALOGS_FIELD_BACKGROUND], Palette.background)

    val buttonStyle: ButtonStyle get() = ButtonStyle.named(style[Style.BUTTONS_STYLE])

    val buttonCorners: Dp get() = style[Style.BUTTONS_CORNERS].toFloat().dp

    val buttonIcons: Boolean get() = style[Style.BUTTONS_ICONS]

    val chipStyle: ChipStyle get() = ChipStyle.named(style[Style.CHIPS_STYLE])

    val chipCorners: Dp get() = style[Style.CHIPS_CORNERS].toFloat().dp

    val controlCorners: Dp get() = style[Style.CONTROLS_CORNERS].toFloat().dp

    val switchStyle: SwitchStyle get() = if (style[Style.SWITCHES_STYLE] == "track") SwitchStyle.Track else SwitchStyle.Segments

    val fieldStyle: FieldStyle
        get() =
            when (style[Style.FIELDS_STYLE]) {
                "underline" -> FieldStyle.Underline
                "outline" -> FieldStyle.Outline
                else -> FieldStyle.Filled
            }

    val fieldCorners: Dp get() = style[Style.FIELDS_CORNERS].toFloat().dp

    val navigation: NavigationLayout
        get() =
            when (style[Style.UI_LAYOUT]) {
                "list" -> NavigationLayout.List
                "tiles" -> NavigationLayout.Tiles
                "pixel" -> NavigationLayout.Pixel
                "metro" -> NavigationLayout.Metro
                else -> when {
                    panelStyle == PanelStyle.Glass -> NavigationLayout.Glass
                    groupStyle == GroupStyle.Lines -> NavigationLayout.List
                    groupStyle == GroupStyle.Cards -> NavigationLayout.Tiles
                    else -> NavigationLayout.Classic
                }
            }

    val groupStyle: GroupStyle
        get() =
            when (style[Style.GROUPS_STYLE]) {
                "lines" -> GroupStyle.Lines
                "cards" -> GroupStyle.Cards
                "outlined" -> GroupStyle.Outlined
                else -> GroupStyle.None
            }

    val groupCorners: Dp get() = style[Style.GROUPS_CORNERS].toFloat().dp

    val groupBackground: Color get() = LauncherStyle.color(style[Style.GROUPS_BACKGROUND], Palette.surface)

    val rowDividers: Boolean get() = style[Style.ROWS_DIVIDERS]

    val menuStyle: MenuStyle get() = if (style[Style.MENUS_STYLE] == "sheet") MenuStyle.Sheet else MenuStyle.List

    val menuCorners: Dp get() = style[Style.MENUS_CORNERS].toFloat().dp

    val menuBorder: Color? get() = line(style[Style.MENUS_BORDER], Palette.accent)

    val menuDim: Float get() = style[Style.MENUS_DIM].toFloat()

    val motion: Motion
        get() =
            when (style[Style.MOTION_UI]) {
                "subtle" -> Motion.Subtle
                "normal" -> Motion.Normal
                else -> Motion.None
            }

    private fun line(
        spec: String,
        theme: Color,
    ): Color? = if (spec == ColorSpec.NONE) null else LauncherStyle.color(spec, theme)

    companion object {
        val current: UiLook get() = UiLook(LauncherStyle.style)
    }
}

private val FORMAT_SPECIFIER = Regex("""%(\d+\$)?[-#+ 0,(<]*\d*(\.\d+)?[tT]?[a-zA-Z%]""")

internal fun formatTemplate(
    template: String,
    lower: Boolean,
    args: Array<out Any>,
    locale: Locale,
): String {
    val cased = if (lower) lowerOutsideSpecifiers(template) else template
    return if (args.isEmpty()) cased else String.format(locale, cased, *args)
}

private fun lowerOutsideSpecifiers(template: String): String {
    val out = StringBuilder()
    var from = 0
    for (match in FORMAT_SPECIFIER.findAll(template)) {
        out.append(template.substring(from, match.range.first).lowercase()).append(match.value)
        from = match.range.last + 1
    }
    return out.append(template.substring(from).lowercase()).toString()
}
