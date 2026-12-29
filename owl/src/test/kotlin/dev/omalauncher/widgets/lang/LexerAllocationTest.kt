package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LexerAllocationTest {
    @Test
    fun punctuationAndCommentBoundariesPreservePositions() {
        val src = "a/*x*/==b/*x\ny*/!=c<=d>=e&&f||g??h=>i{}()[],;:.?=<>+-*/%!"
        val tokens = Lexer(src).run()
        assertEquals(
            listOf("a", "==", "b", "!=", "c", "<=", "d", ">=", "e", "&&", "f", "||", "g", "??", "h", "=>", "i") +
                "{}()[],;:.?=<>+-*/%!".map { it.toString() } + "",
            tokens.map { it.text },
        )
        assertFalse(tokens[1].nl)
        assertTrue(tokens[3].nl)
        tokens.dropLast(1).forEach { assertEquals(it.text, src.substring(it.pos, it.pos + it.text.length)) }
    }

    @Test
    fun stringsPreserveRawSpellingAndInterpolationOffsets() {
        val src = "\"\" \"plain😀\" \"a\\n\${x+1}b\" \"a\\\"b\""
        val tokens = Lexer(src).run()
        assertEquals(listOf(StrPart.Lit("")), tokens[0].parts)
        assertEquals(listOf(StrPart.Lit("plain😀")), tokens[1].parts)
        val codeStart = src.indexOf("x+1")
        assertEquals(listOf(StrPart.Lit("a\n"), StrPart.Code(codeStart, codeStart + 3), StrPart.Lit("b")), tokens[2].parts)
        assertEquals(listOf(StrPart.Lit("a\"b")), tokens[3].parts)
        for (t in tokens.dropLast(1)) {
            assertEquals(t.text, src.substring(t.pos, t.pos + t.text.length))
            val bounded = Lexer(src, t.pos, t.pos + t.text.length).run().first()
            assertEquals(t.parts, bounded.parts)
            assertEquals(t.pos, bounded.pos)
        }
    }

    @Test
    fun boundedAndMalformedStringsKeepOriginalDiagnostics() {
        val samples = listOf("\"abc", "\"abc\n", "\"\${x", "\"abc\\")
        val messages = listOf("unterminated string", "unterminated string", "unterminated \${", "unterminated string")
        val positions = listOf(0, 0, 1, 4)
        for (n in samples.indices) {
            val error = runCatching { Lexer(samples[n]).run() }.exceptionOrNull() as CompileError
            assertEquals(messages[n], error.message)
            assertEquals(positions[n], error.pos)
        }
        val e = runCatching { Lexer("\"plain\"", 0, 5).run() }.exceptionOrNull() as CompileError
        assertEquals(0, e.pos)
        assertEquals("unterminated string", e.message)
    }
    @Test
    fun parserKeepsFunctionEndAfterStringLiteral() {
        val endings = listOf("\"plain😀\"", "\"a\\n\${x}b\"", "'single\\'quoted'", "\"\"\"\n  raw\n\"\"\"")
        for (ending in endings) {
            val src = "export fn text(x) = $ending\n"
            val fn = Parser.parseModule(src).body.decls.single() as Decl.Fn
            assertEquals(src.length - 1, fn.endPos)
            assertEquals(ending, src.substring(src.length - 1 - ending.length, fn.endPos))
        }
    }
}
