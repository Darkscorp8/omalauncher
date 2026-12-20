package dev.omalauncher.ui.settings.style

import dev.omalauncher.R
import dev.omalauncher.theme.Style

internal val BARS_GROUPS =
    listOf(
        StyleGroup(
            R.string.style_keybar,
            listOf(
                barFileRow(KEYBAR_TEXTS),
                stepRow(R.string.style_gaps_out, Style.KEYBAR_GAPS_OUT),
                stepRow(R.string.style_border_width, Style.KEYBAR_BORDER_WIDTH),
            ),
        ),
        StyleGroup(
            R.string.style_screens,
            listOf(
                flagRow(R.string.style_screens_frame, R.string.style_screens_wrap, R.string.style_screens_inset, Style.SCREEN_WRAP),
                stepRow(R.string.style_gaps_out, Style.SCREEN_GAPS_OUT).onlyWhen { style, _ -> !style[Style.SCREEN_WRAP] },
                stepRow(R.string.style_border_width, Style.SCREEN_BORDER_WIDTH),
            ),
        ),
        StyleGroup(
            R.string.style_system_bars,
            listOf(
                flagRow(R.string.style_status_bar, R.string.style_shown, R.string.style_hidden, Style.STATUS_BAR_SHOWN),
                flagRow(
                    R.string.style_bars_background,
                    R.string.style_shown,
                    R.string.style_hidden,
                    Style.STATUS_BAR.framed,
                    Style.NAVIGATION_BAR.framed,
                ),
                stepRow(R.string.style_border_width, Style.STATUS_BAR.borderWidth, Style.NAVIGATION_BAR.borderWidth),
            ),
        ),
    )

internal val barsPage = StylePage(R.string.style_page_bars, BARS_GROUPS)
