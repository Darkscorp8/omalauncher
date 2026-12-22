package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveTextTest {
    private val terminal = StringBuilder()
    private var backspaces = 0
    private val live =
        LiveText(
            backspace = {
                backspaces++
                terminal.setLength(terminal.offsetByCodePoints(terminal.length, -1))
            },
            type = { terminal.append(it) },
        )

    @Test
    fun lettersReachTheTerminalAsTheyAreTyped() {
        for (word in listOf("п", "пр", "при")) {
            live.show(word)
            assertEquals(word, terminal.toString())
        }
        assertEquals(0, backspaces)
    }

    @Test
    fun aPickedSuggestionReplacesTheStartedWord() {
        live.show("teh")
        live.show("the ")
        live.settle()
        assertEquals("the ", terminal.toString())
        assertEquals(2, backspaces)
        live.show("next")
        assertEquals("the next", terminal.toString())
    }

    @Test
    fun aSuggestionThatContinuesTheWordOnlyAddsItsRest() {
        live.show("пого")
        live.show("погода")
        assertEquals("погода", terminal.toString())
        assertEquals(0, backspaces)
    }

    @Test
    fun erasingTheWordErasesItInTheTerminal() {
        live.show("ls")
        live.show("l")
        live.show("")
        assertEquals("", terminal.toString())
    }

    @Test
    fun aCharacterOfTwoUnitsIsErasedOnce() {
        live.show("a😀")
        live.show("a😁")
        assertEquals("a😁", terminal.toString())
        assertEquals(1, backspaces)
    }
}
