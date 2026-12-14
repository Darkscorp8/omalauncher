package dev.omalauncher.ui.store

import dev.omalauncher.widgets.lang.matchScore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreSearchTest {
    @Test fun spaceFindsHyphenatedName() = assertTrue(searchMatches("now playing", "now-playing"))

    @Test fun hyphenFindsSpacedText() = assertTrue(searchMatches("now-playing", "What's now playing"))

    @Test fun underscoreReadsAsSpace() = assertTrue(searchMatches("sky forge", "sky_forge"))

    @Test fun ignoresCase() = assertTrue(searchMatches("now playing", "Now-Playing"))

    @Test fun unrelatedQueryDoesNotMatch() = assertFalse(searchMatches("calendar", "now-playing"))

    @Test fun exactOutranksPrefixAndSubstring() {
        val exact = matchScore("clock", "clock")
        val prefix = matchScore("clock-widget", "clock")
        val sub = matchScore("world-clock", "clock")
        assertTrue(exact > prefix && prefix > sub)
    }
}
