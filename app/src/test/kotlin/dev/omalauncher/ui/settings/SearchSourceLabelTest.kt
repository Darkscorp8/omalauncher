package dev.omalauncher.ui.settings

import dev.omalauncher.theme.Style
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchSourceLabelTest {
    @Test
    fun everySearchSourceHasItsOwnChipLabel() {
        val options = Style.SEARCH_SOURCES.options
        val labels = options.map(::searchSourceLabel)
        assertEquals(
            "each search source option needs its own branch in searchSourceLabel (StyleScreen.kt), not a shared fallback: $options",
            options.size,
            labels.toSet().size,
        )
    }
}
