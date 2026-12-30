package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserPrecedenceTest {
    private val ops = listOf(
        "??" to 0,
        "||" to 1,
        "&&" to 2,
        "==" to 3,
        "!=" to 3,
        "<" to 4,
        "<=" to 4,
        ">" to 4,
        ">=" to 4,
        "+" to 5,
        "-" to 5,
        "*" to 6,
        "/" to 6,
        "%" to 6,
    )

    private val prefix = "fn f() = "

    private fun parseExpr(text: String): Decl.Fn = Parser.parseModule(prefix + text).body.decls.single() as Decl.Fn

    @Test
    fun everyPairPreservesPrecedenceAssociativityAndSourcePositions() {
        for ((first, firstPrecedence) in ops) {
            for ((second, secondPrecedence) in ops) {
                val text = "a $first b $second c"
                val posA = prefix.length
                val posFirst = posA + 2
                val posB = posFirst + first.length + 1
                val posSecond = posB + 2
                val posC = posSecond + second.length + 1
                val a = Expr.Name("a", posA)
                val b = Expr.Name("b", posB)
                val c = Expr.Name("c", posC)
                val expected =
                    if (firstPrecedence < secondPrecedence) {
                        Expr.Binary(first, a, Expr.Binary(second, b, c, posSecond), posFirst)
                    } else {
                        Expr.Binary(second, Expr.Binary(first, a, b, posFirst), c, posSecond)
                    }
                val fn = parseExpr(text)
                assertEquals(text, expected, fn.body)
                assertEquals(text, prefix.length + text.length, fn.endPos)
            }
        }
    }

    @Test
    fun conditionalAndLambdaBodiesKeepTheirExistingAssociativity() {
        val fn = parseExpr("a ?? b ? c ? d : e : f ? g : h")
        val condition = fn.body as Expr.Cond
        assertEquals("??", (condition.c as Expr.Binary).op)
        assertTrue(condition.a is Expr.Cond)
        assertTrue(condition.b is Expr.Cond)

        val lambda = parseExpr("x => x + y * z").body as Expr.Lambda
        assertEquals(listOf("x"), lambda.params)
        val body = lambda.body as Expr.Binary
        assertEquals("+", body.op)
        assertEquals("*", (body.b as Expr.Binary).op)
    }

    @Test
    fun parenthesesUnaryPostfixAndNewlineRemainIndependentOfBinaryOperators() {
        val fn = parseExpr("-(a + b).name[0] *\n !c")
        val product = fn.body as Expr.Binary
        assertEquals("*", product.op)
        val minus = product.a as Expr.Unary
        assertEquals("-", minus.op)
        val index = minus.e as Expr.Index
        val member = index.e as Expr.Member
        assertEquals("name", member.name)
        assertEquals("+", (member.e as Expr.Binary).op)
        assertEquals("!", (product.b as Expr.Unary).op)
        assertEquals((prefix + "-(a + b).name[0] *\n !c").length, fn.endPos)
    }

    @Test
    fun syntaxFailurePositionAndEagerLexicalFailureArePreserved() {
        val invalid = prefix + "a + )"
        val syntax = runCatching { Parser.parseModule(invalid) }.exceptionOrNull() as CompileError
        assertEquals(invalid.indexOf(')', prefix.length), syntax.pos)
        assertEquals("expected a value, found ')'", syntax.message)
        val malformed = invalid + " @"
        val lexical = runCatching { Parser.parseModule(malformed) }.exceptionOrNull() as CompileError
        assertEquals(malformed.indexOf('@'), lexical.pos)
        assertEquals("unexpected character '@'", lexical.message)
    }

    @Test
    fun longSamePrecedenceChainKeepsLeftGroupingWithoutGrowingParserRecursion() {
        val count = 5000
        val text = "a" + " + b".repeat(count)
        val fn = parseExpr(text)
        var node = fn.body
        for (i in count - 1 downTo 0) {
            val binary = node as Expr.Binary
            assertEquals("+", binary.op)
            assertEquals(prefix.length + 2 + 4 * i, binary.pos)
            assertEquals(Expr.Name("b", prefix.length + 4 + 4 * i), binary.b)
            node = binary.a
        }
        assertEquals(Expr.Name("a", prefix.length), node)
        assertEquals(prefix.length + text.length, fn.endPos)
    }
}
