package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReasoningTest {
    @Test
    fun showsTheLastSentenceOnceItEnds() {
        val r = Reasoning(everyMs = 0)
        assertNull(r.append("Looking at the hugging", 0))
        assertEquals("Looking at the hugging face list.", r.append(" face list.", 1))
        assertEquals("Now narrowing by language.", r.append(" Now narrowing by language.", 2))
    }

    @Test
    fun publishesAtMostOncePerInterval() {
        val r = Reasoning(everyMs = 1_000)
        assertEquals("One.", r.append("One.", 5_000))
        assertNull(r.append(" Two.", 5_500))
        assertEquals("Three.", r.append(" Three.", 6_000))
    }

    @Test
    fun longSentencesKeepTheirEnd() {
        val r = Reasoning(everyMs = 0, shownChars = 10)
        assertEquals("…123456789.", r.append("a".repeat(30) + "0123456789.", 0))
    }

    @Test
    fun takeReturnsEverythingAndStartsOver() {
        val r = Reasoning(everyMs = 0)
        r.append("First thought.\nSecond thought.", 0)
        assertEquals("First thought.\nSecond thought.", r.take())
        assertNull(r.take())
        assertNull(r.latest())
    }
}
