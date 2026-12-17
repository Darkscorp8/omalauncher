package dev.omalauncher.widgets.lang

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTerminalTest {
    private fun widget(body: String) = Compiler.compile("widget {\nmeta { owl: 32; mix: 1 }\nstate on = true\nText { text: \"root\" }\n$body\n}")

    @Test fun aTerminalDirectlyInTheScreenIsFlagged() {
        assertTrue(widget("screen {\nTerminal { }\n}").screenTerminal)
    }

    @Test fun aTerminalInsideAConditionOrALoopInTheScreenIsFlagged() {
        assertTrue(widget("screen {\nif on { Terminal { } } else { Text { text: \"b\" } }\n}").screenTerminal)
        assertTrue(widget("screen {\nfor i in [1, 2] key i { Terminal { } }\n}").screenTerminal)
    }

    @Test fun aTerminalInsideAComponentUsedInTheScreenIsFlagged() {
        val program = widget("component Shell(l) { Terminal { } }\nscreen {\nShell { l: \"x\" }\n}")
        assertTrue(program.screenTerminal)
    }

    @Test fun aTerminalOnTheTileOnlyIsNotFlagged() {
        val program = widget("Terminal { }\nscreen {\nText { text: \"c\" }\n}")
        assertTrue(program.terminal)
        assertFalse(program.screenTerminal)
    }

    @Test fun aWidgetWithoutAScreenIsNotFlagged() {
        assertFalse(widget("Text { text: \"d\" }").screenTerminal)
    }
}
