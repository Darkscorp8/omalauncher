package dev.omalauncher.widgets.lang

import org.junit.Assert.assertTrue
import org.junit.Test

class TranslitDispatchTest {
    @Test fun overlappingDigraphsKeepOriginalPriorityAndFallback() {
        val cases = linkedMapOf(
            "shchshch" to "щщ", "shchsh" to "щш", "shcha" to "ща", "shchc" to "щк",
            "youyuya" to "ююя", "yoyo" to "ёё", "ooeephthwhquck" to "уифтвквк",
            "zhkhchts" to "жхчц", "ch-sh?you7" to "ч-ш?ю7",
            "shchéя" to "щéя", "xqz" to "кскз", "cafe" to "кафе",
        )
        for ((input, expected) in cases) {
            assertTrue("$input -> ${LocaleSearchRules.translitVariants(input)}", expected in LocaleSearchRules.translitVariants(input))
        }
    }
}
