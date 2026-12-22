package dev.omalauncher.widgets.android

import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import kotlin.math.roundToInt

internal object OneUiWidgetOptions {
    private const val HOST_HOME = 1
    private const val STYLE_COLORFUL = 1

    private const val COLUMN_DP = 88.9f
    private const val COLUMN_GAP_DP = 21.3f
    private const val ROW_DP = 90f

    private const val TINY = 1
    private const val SMALL = 2
    private const val WIDE_SMALL = 4
    private const val MEDIUM = 8
    private const val LARGE = 16
    private const val EXTRA_LARGE = 32
    private const val EXTRA_LARGE_LONG = 64

    fun of(
        widthDp: Float,
        heightDp: Float,
        cornerDp: Float,
        resources: Resources,
    ): Bundle {
        val (columns, rows) = spans(widthDp, heightDp)
        return Bundle().apply {
            putInt("semAppWidgetColumnSpan", columns)
            putInt("semAppWidgetRowSpan", rows)
            putInt("semWidgetSize", size(columns, rows))
            putInt("semWidgetStyle", STYLE_COLORFUL)
            putInt("semHostType", HOST_HOME)
            putFloat("semDisplayDensity", resources.displayMetrics.density)
            putFloat("semShapeRadius", cornerDp)
            putInt("darkModeStatus", resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        }
    }

    fun spans(
        widthDp: Float,
        heightDp: Float,
    ): Pair<Int, Int> =
        ((widthDp + COLUMN_GAP_DP) / COLUMN_DP).roundToInt().coerceAtLeast(1) to (heightDp / ROW_DP).roundToInt().coerceAtLeast(1)

    fun size(
        columns: Int,
        rows: Int,
    ): Int =
        when {
            columns <= 1 -> TINY
            rows <= 1 -> if (columns >= 4) WIDE_SMALL else SMALL
            columns <= 3 -> MEDIUM
            rows <= 3 -> LARGE
            rows <= 5 -> EXTRA_LARGE
            else -> EXTRA_LARGE_LONG
        }
}
