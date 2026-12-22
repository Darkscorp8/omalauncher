package dev.omalauncher.ui.settings.style

import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import org.junit.Assert.assertEquals
import org.junit.Test

class StylePagesTest {
    private val pages = listOf(lookPage, lookEditorPage, homeStylePage, tilesPage, iconsPage, textPage, animationPage, searchPage, terminalPage, barsPage)

    private val oldPage: List<Setting<*>> =
        listOf(
            Style.MONOCHROME_ICONS, Style.ICON_PACK, Style.MONOCHROME_DRAWER, Style.ICON_SHAPE, Style.ICON_BACKPLATE,
            Style.HOME_LABELS, Style.DRAWER_LABELS, Style.ICON_STYLE, Style.APP_TILES, Style.RECENT_APPS,
            Style.EMPTY_PAGE_LEFT, Style.EMPTY_PAGE_RIGHT, Style.PARALLAX, Style.HOME_BACKGROUND, Style.HOME_BACKGROUND_DIM,
            Style.PAGE_TURN, Style.APP_ANIMATION, Style.ANIMATION_PRESET, Style.ANIMATION_SPEED, Style.ANIMATION_RADIUS,
            Style.ANIMATION_DIM, Style.ANIMATION_BLUR, Style.COLUMNS, Style.FORCE_SINGLE_PAGE, Style.COVER_SCREEN,
            Style.UNFOLDED_LAYOUT, Style.UNFOLDED_COLUMNS, Style.LANDSCAPE_LAYOUT, Style.LANDSCAPE_COLUMNS, Style.CORNER_SCALE,
            Style.SEARCH_SOURCES, Style.SEARCH_WEB_ENGINE, Style.SEARCH_AI_ENGINE, Style.SEARCH_INPUT_MODE, Style.SEARCH_APPS, Style.SEARCH_APPS_OFF, Style.GAPS_IN, Style.GAPS_OUT,
            Style.TILE_BORDER_WIDTH, Style.TILE_OPACITY, Style.TILE_FROST, Style.SCREEN_WRAP, Style.SCREEN_GAPS_OUT,
            Style.SCREEN_BORDER_WIDTH, Style.KEYBAR_GAPS_OUT, Style.KEYBAR_BORDER_WIDTH, Style.STATUS_BAR_SHOWN,
            Style.STATUS_BAR.framed, Style.NAVIGATION_BAR.framed, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.borderWidth,
            Style.FONT, Style.TERMINAL_BUILT_IN, Style.TERMINAL_SPLASH, Style.TERMINAL_BUBBLES, Style.TERMINAL_FONT, Style.TERMINAL_TEXT,
            Style.TERMINAL_OPACITY, Style.TERMINAL_SUGGESTIONS, Style.KEYBOARD_BUTTON, Style.CLIPBOARD_PRIMARY, Style.GAMEPAD,
            Style.EXTERNAL_DISPLAY, Style.THEME, Style.BACKGROUND, Style.WALLPAPER, Style.LOCK_WALLPAPER,
        )

    private val noRow: List<Setting<*>> =
        listOf(
            Style.SWIPE_UP, Style.SWIPE_DOWN, Style.DOUBLE_TAP, Style.TWO_FINGER_UP, Style.TWO_FINGER_DOWN, Style.TWO_FINGER_TAP,
            Style.PINCH_IN, Style.PINCH_OUT, Style.ASSISTANT,
        )

    private fun pagesOf(): Map<String, List<Int>> =
        pages
            .flatMap { page -> page.settings.map { it.key to page.title } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, titles) -> titles.distinct() }

    @Test
    fun everySettingOfTheOldPageIsOnExactlyOneNewPage() {
        val onPages = pagesOf()
        for (setting in oldPage) {
            assertEquals("${setting.key} must be on exactly one style page", 1, onPages[setting.key].orEmpty().size)
        }
    }

    @Test
    fun noSettingIsOnTwoPages() {
        val onMore = pagesOf().filterValues { it.size > 1 }.keys
        assertEquals("settings on more than one style page", emptySet<String>(), onMore)
    }

    private val lookKeysOnOtherPages: List<Setting<*>> =
        listOf(
            Style.TILE_OPACITY, Style.TILE_FROST, Style.TILE_BORDER_WIDTH, Style.GAPS_IN, Style.GAPS_OUT,
            Style.SCREEN_GAPS_OUT, Style.SCREEN_BORDER_WIDTH, Style.SCREEN_WRAP, Style.FONT, Style.ICON_STYLE,
            Style.STATUS_BAR.framed, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.framed, Style.NAVIGATION_BAR.borderWidth,
            Style.UI_DENSITY, Style.UI_FONT, Style.UI_TEXT_SCALE, Style.UI_CASE,
        )

    @Test
    fun everyLookKeyHasOneRowAndTheEditorHoldsTheRest() {
        val onPages = pagesOf()
        val editor = lookEditorPage.settings.map { it.key }.toSet()
        for (setting in Style.LOOK) {
            assertEquals("${setting.key} must be on exactly one style page", 1, onPages[setting.key].orEmpty().size)
        }
        assertEquals(
            "look keys that are not on the look editor, so each has its row on the page that owns it",
            lookKeysOnOtherPages.map { it.key }.sorted(),
            Style.LOOK.map { it.key }.filter { it !in editor }.sorted(),
        )
    }

    @Test
    fun theSettingsWithoutARowAreExactlyTheListedOnes() {
        val shown = pagesOf().keys
        val withoutRow = StyleFile.ALL.map { it.key }.filter { it !in shown }.sorted()
        assertEquals("settings with no row on any style page", noRow.map { it.key }.sorted(), withoutRow)
    }
}
