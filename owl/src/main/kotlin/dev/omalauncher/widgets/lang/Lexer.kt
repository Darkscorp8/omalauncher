package dev.omalauncher.widgets.lang

class CompileError(
    message: String,
    val pos: Int,
    val file: String? = null,
    val sourceText: String? = null,
    val chain: List<String> = emptyList(),
) : RuntimeException(message)

class Source(
    val text: String,
) {
    fun lineCol(pos: Int): Pair<Int, Int> {
        val src = text
        var line = 1
        var col = 1
        for (i in 0 until pos.coerceAtMost(src.length)) {
            if (src[i] == '\n') {
                line++
                col = 1
            } else {
                col++
            }
        }
        return line to col
    }

    fun format(e: CompileError): String {
        val effective = e.sourceText ?: text
        val srcObj = if (effective === text) this else Source(effective)
        val (line, col) = srcObj.lineCol(e.pos)
        val from = e.pos.coerceIn(0, effective.length) - (col - 1)
        var to = effective.indexOf('\n', from).let { if (it < 0) effective.length else it }
        while (to > from && effective[to - 1].isWhitespace()) to--
        val length = to - from
        val caret = (col - 1).coerceIn(0, length)
        val (src, mark) =
            if (length <= MAX_LINE) {
                effective.substring(from, to) to caret
            } else {
                val start = (caret - MAX_LINE / 2).coerceIn(0, length - MAX_LINE)
                val end = (start + MAX_LINE).coerceAtMost(length)
                val head = if (start > 0) "…" else ""
                val tail = if (end < length) "…" else ""
                (head + effective.substring(from + start, from + end) + tail) to (caret - start + head.length)
            }
        val prefix = e.file?.let { "$it:" } ?: ""
        val via = if (e.chain.isNotEmpty()) "\n  imported from: ${e.chain.joinToString(" -> ")}" else ""
        return "$prefix$line:$col: ${e.message}\n  $src\n  ${" ".repeat(mark.coerceIn(0, src.length))}^$via"
    }

    companion object {
        const val MAX_LINE = 120
    }
}

enum class T { Ident, Num, Str, Punct, Eof }

sealed interface StrPart {
    data class Lit(
        val text: String,
    ) : StrPart

    data class Code(
        val start: Int,
        val end: Int,
    ) : StrPart
}

class Token(
    val type: T,
    val text: String,
    val pos: Int,
    val nl: Boolean,
    val num: Double = 0.0,
    val pair: Pair<Double, Double>? = null,
    val parts: List<StrPart> = emptyList(),
) {
    internal var sourceEnd: Int = pos + text.length

    fun isP(p: String) = type == T.Punct && text == p

    fun isId(w: String) = type == T.Ident && text == w

    override fun toString() =
        when (type) {
            T.Eof -> "end of file"
            T.Str -> "string"
            else -> "'$text'"
        }
}

class Lexer(
    private val src: String,
    private var i: Int = 0,
    private val end: Int = src.length,
) {
    private val out = ArrayList<Token>()
    private var nl = false
    private var keepStringSpelling = true

    internal fun runForParser(): List<Token> {
        keepStringSpelling = false
        return run()
    }

    private fun stringToken(start: Int, parts: List<StrPart>) {
        val spelling = if (keepStringSpelling) src.substring(start, i) else ""
        add(Token(T.Str, spelling, start, nl, parts = parts).also { it.sourceEnd = i })
    }

    fun run(): List<Token> {
        while (true) {
            skipSpace()
            if (i >= end) {
                out += Token(T.Eof, "", end, true)
                return out
            }
            val start = i
            val c = src[i]
            when {
                c.isLetter() || c == '_' -> {
                    while (i < end && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                    add(Token(T.Ident, src.substring(start, i), start, nl))
                }
                c in '0'..'9' -> number()
                c == '#' -> {
                    i++
                    while (i < end && src[i].isLetterOrDigit()) i++
                    val text = src.substring(start, i)
                    if (parseHex(text) == null) throw CompileError("bad color '$text'", start)
                    add(Token(T.Num, text, start, nl))
                }
                c == '"' && src.startsWith("\"\"\"", i) -> rawString()
                c == '"' -> string()
                c == '\'' -> singleQuoted()
                else -> {
                    val next = if (i + 1 < end) src[i + 1] else '\u0000'
                    val p = when {
                        c == '=' && next == '=' -> "=="
                        c == '!' && next == '=' -> "!="
                        c == '<' && next == '=' -> "<="
                        c == '>' && next == '=' -> ">="
                        c == '&' && next == '&' -> "&&"
                        c == '|' && next == '|' -> "||"
                        c == '?' && next == '?' -> "??"
                        c == '=' && next == '>' -> "=>"
                        else -> ONE_TEXT.getOrNull(c.code) ?: throw CompileError("unexpected character '$c'", i)
                    }
                    i += p.length
                    add(Token(T.Punct, p, start, nl))
                }
            }
        }
    }

    private fun add(t: Token) {
        out += t
        nl = false
    }

    private fun skipSpace() {
        while (i < end) {
            val c = src[i]
            when {
                c == '\n' -> {
                    nl = true
                    i++
                }
                c.isWhitespace() -> i++
                src.startsWith("//", i) -> while (i < end && src[i] != '\n') i++
                src.startsWith("/*", i) -> {
                    val close = src.indexOf("*/", i + 2)
                    if (close < 0 || close >= end) throw CompileError("unterminated comment", i)
                    if (!nl) {
                        var j = i
                        while (j < close && src[j] != '\n') j++
                        if (j < close) nl = true
                    }
                    i = close + 2
                }
                else -> return
            }
        }
    }

    private fun digits(): Double {
        val start = i
        // Kotlin's isDigit() takes other scripts' digits too, which toDouble() can't read.
        while (i < end && (src[i] in '0'..'9' || src[i] == '_')) i++
        if (i < end && src[i] == '.' && src.getOrNull(i + 1)?.let { it in '0'..'9' } == true) {
            i++
            while (i < end && src[i] in '0'..'9') i++
        }
        return src.substring(start, i).replace("_", "").toDouble()
    }

    private fun number() {
        val start = i
        if (src.startsWith("0x", i)) {
            i += 2
            val s = i
            while (i < end && src[i].isLetterOrDigit()) i++
            val v = src.substring(s, i).toLongOrNull(16) ?: throw CompileError("bad hex number", start)
            add(Token(T.Num, src.substring(start, i), start, nl, v.toDouble()))
            return
        }
        var v = digits()
        if (i + 1 < end && src[i] == 'x' && src[i + 1] in '0'..'9') {
            i++
            val h = digits()
            add(Token(T.Num, src.substring(start, i), start, nl, v, pair = v to h))
            return
        }
        val unitStart = i
        while (i < end && src[i].isLetter()) i++
        when (val unit = src.substring(unitStart, i)) {
            "" -> {}
            "ms" -> v /= 1000
            "s", "deg", "dp", "px" -> {}
            "m", "min" -> v *= 60
            "h" -> v *= 3600
            else -> {
                val m = Regex("""[eE]([+-]?\d+)""").matchAt(src, unitStart)
                val exp = m?.groupValues?.get(1)?.toIntOrNull()
                if (exp != null && exp in -12..15) {
                    val spelled = java.math.BigDecimal(src.substring(start, unitStart)).scaleByPowerOfTen(exp).stripTrailingZeros().toPlainString()
                    throw CompileError("unknown unit '$unit': numbers have no exponents, so write ${src.substring(start, m.range.last + 1)} as $spelled", unitStart)
                }
                throw CompileError("unknown unit '$unit'", unitStart)
            }
        }
        add(Token(T.Num, src.substring(start, i), start, nl, v))
    }

    private fun escape(out: StringBuilder) {
        val e = src.getOrNull(i + 1) ?: throw CompileError("unterminated string", i)
        out.append(
            when (e) {
                'n' -> '\n'
                't' -> '\t'
                'r' -> '\r'
                '0' -> '\u0000'
                'e' -> '\u001b'
                else -> e
            },
        )
        i += 2
    }

    private fun string() {
        val start = i
        i++
        val contentStart = i
        while (i < end) {
            val c = src[i]
            if (c == '"') {
                val literal = src.substring(contentStart, i)
                i++
                stringToken(start, listOf(StrPart.Lit(literal)))
                return
            }
            if (c == '\n') throw CompileError("unterminated string", start)
            if (c == '\\' || (c == '$' && src.getOrNull(i + 1) == '{')) break
            i++
        }
        val parts = ArrayList<StrPart>()
        val buf = StringBuilder().append(src, contentStart, i)
        while (true) {
            if (i >= end || src[i] == '\n') throw CompileError("unterminated string", start)
            val c = src[i]
            when {
                c == '"' -> {
                    i++
                    break
                }
                c == '\\' -> escape(buf)
                c == '$' && src.getOrNull(i + 1) == '{' -> {
                    if (buf.isNotEmpty()) parts += StrPart.Lit(buf.toString()).also { buf.clear() }
                    val codeStart = i + 2
                    i = matchBrace(codeStart)
                    parts += StrPart.Code(codeStart, i)
                    i++
                }
                else -> {
                    buf.append(c)
                    i++
                }
            }
        }
        if (buf.isNotEmpty() || parts.isEmpty()) parts += StrPart.Lit(buf.toString())
        stringToken(start, parts)
    }

    private fun matchBrace(from: Int): Int {
        var depth = 0
        var j = from
        while (j < end) {
            when (src[j]) {
                '{' -> depth++
                '}' -> if (depth == 0) return j else depth--
                '"', '\'' -> {
                    val q = src[j]
                    j++
                    while (j < end && src[j] != q) {
                        if (src[j] == '\\') j++
                        j++
                    }
                }
                '\n' -> throw CompileError("unterminated \${", from - 2)
            }
            j++
        }
        throw CompileError("unterminated \${", from - 2)
    }

    private fun singleQuoted() {
        val start = i
        i++
        val buf = StringBuilder()
        while (true) {
            if (i >= end) throw CompileError("unterminated string", start)
            val c = src[i]
            when {
                c == '\'' -> {
                    i++
                    break
                }
                c == '\\' && src.getOrNull(i + 1).let { it == '\'' || it == '\\' } -> {
                    buf.append(src[i + 1])
                    i += 2
                }
                else -> {
                    buf.append(c)
                    i++
                }
            }
        }
        stringToken(start, listOf(StrPart.Lit(buf.toString())))
    }

    private fun rawString() {
        val start = i
        val close = src.indexOf("\"\"\"", i + 3)
        if (close < 0 || close >= end) throw CompileError("unterminated \"\"\" string", start)
        val body = src.substring(i + 3, close).trimIndent().removePrefix("\n")
        i = close + 3
        stringToken(start, listOf(StrPart.Lit(body)))
    }

    companion object {
        val TWO = setOf("==", "!=", "<=", ">=", "&&", "||", "??", "=>")
        private const val ONE = "{}()[],;:.?=<>+-*/%!"
        private val ONE_TEXT = arrayOfNulls<String>(128).apply {
            for (c in ONE) this[c.code] = c.toString()
        }
    }
}
