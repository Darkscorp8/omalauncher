package dev.omalauncher.widgets.lang

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class CalcResult(
    val value: Double,
    val text: String,
    val unit: String? = null,
)

object Calc {
    private const val MAX_INPUT = 200
    private const val MAX_DEPTH = 32

    private enum class Category { LENGTH, MASS, TEMP, TIME, DATA, SPEED, VOLUME, AREA }

    private data class UnitDef(
        val category: Category,
        val canonical: String,
        val factor: Double,
        val offset: Double = 0.0,
    )

    private val UNITS = buildMap {
        fun add(category: Category, canonical: String, factor: Double, offset: Double, vararg aliases: String) {
            val def = UnitDef(category, canonical, factor, offset)
            put(canonical.lowercase(), def)
            for (a in aliases) put(a.lowercase(), def)
        }
        add(Category.LENGTH, "mm", 0.001, 0.0, "millimeter", "millimeters", "millimetre", "millimetres")
        add(Category.LENGTH, "cm", 0.01, 0.0, "centimeter", "centimeters", "centimetre", "centimetres")
        add(Category.LENGTH, "m", 1.0, 0.0, "meter", "meters", "metre", "metres")
        add(Category.LENGTH, "km", 1000.0, 0.0, "kilometer", "kilometers", "kilometre", "kilometres")
        add(Category.LENGTH, "in", 0.0254, 0.0, "inch", "inches")
        add(Category.LENGTH, "ft", 0.3048, 0.0, "foot", "feet")
        add(Category.LENGTH, "yd", 0.9144, 0.0, "yard", "yards")
        add(Category.LENGTH, "mi", 1609.344, 0.0, "mile", "miles")

        add(Category.MASS, "mg", 1e-6, 0.0, "milligram", "milligrams")
        add(Category.MASS, "g", 0.001, 0.0, "gram", "grams")
        add(Category.MASS, "kg", 1.0, 0.0, "kilogram", "kilograms")
        add(Category.MASS, "t", 1000.0, 0.0, "tonne", "tonnes")
        add(Category.MASS, "oz", 0.028349523125, 0.0, "ounce", "ounces")
        add(Category.MASS, "lb", 0.45359237, 0.0, "lbs", "pound", "pounds")

        add(Category.TEMP, "°C", 1.0, 0.0, "c", "celsius", "degc")
        add(Category.TEMP, "°F", 5.0 / 9.0, -32.0, "f", "fahrenheit", "degf")
        add(Category.TEMP, "K", 1.0, -273.15, "kelvin")

        add(Category.TIME, "ms", 0.001, 0.0, "millisecond", "milliseconds")
        add(Category.TIME, "s", 1.0, 0.0, "sec", "secs", "second", "seconds")
        add(Category.TIME, "min", 60.0, 0.0, "mins", "minute", "minutes")
        add(Category.TIME, "h", 3600.0, 0.0, "hr", "hrs", "hour", "hours")
        add(Category.TIME, "d", 86400.0, 0.0, "day", "days")
        add(Category.TIME, "wk", 604800.0, 0.0, "week", "weeks")

        add(Category.DATA, "bit", 0.125, 0.0, "bits")
        add(Category.DATA, "B", 1.0, 0.0, "b", "byte", "bytes")
        add(Category.DATA, "KB", 1000.0, 0.0)
        add(Category.DATA, "MB", 1e6, 0.0)
        add(Category.DATA, "GB", 1e9, 0.0)
        add(Category.DATA, "TB", 1e12, 0.0)
        add(Category.DATA, "KiB", 1024.0, 0.0)
        add(Category.DATA, "MiB", 1048576.0, 0.0)
        add(Category.DATA, "GiB", 1073741824.0, 0.0)
        add(Category.DATA, "TiB", 1099511627776.0, 0.0)

        add(Category.SPEED, "m/s", 1.0, 0.0, "mps")
        add(Category.SPEED, "km/h", 1.0 / 3.6, 0.0, "kmh", "kph")
        add(Category.SPEED, "mph", 0.44704, 0.0)
        add(Category.SPEED, "kn", 0.5144444444444445, 0.0, "knot", "knots")

        add(Category.VOLUME, "ml", 0.001, 0.0, "milliliter", "milliliters", "millilitre", "millilitres")
        add(Category.VOLUME, "L", 1.0, 0.0, "l", "liter", "liters", "litre", "litres")
        add(Category.VOLUME, "floz", 0.0295735295625, 0.0)
        add(Category.VOLUME, "cup", 0.2365882365, 0.0, "cups")
        add(Category.VOLUME, "pt", 0.473176473, 0.0, "pint", "pints")
        add(Category.VOLUME, "qt", 0.946352946, 0.0, "quart", "quarts")
        add(Category.VOLUME, "gal", 3.785411784, 0.0, "gallon", "gallons")

        add(Category.AREA, "mm2", 1e-6, 0.0, "sqmm")
        add(Category.AREA, "cm2", 1e-4, 0.0, "sqcm")
        add(Category.AREA, "m2", 1.0, 0.0, "sqm")
        add(Category.AREA, "km2", 1e6, 0.0, "sqkm")
        add(Category.AREA, "ha", 1e4, 0.0, "hectare", "hectares")
        add(Category.AREA, "acre", 4046.8564224, 0.0, "acres")
        add(Category.AREA, "ft2", 0.09290304, 0.0, "sqft")
        add(Category.AREA, "mi2", 2589988.110336, 0.0, "sqmi")
    }

    private val CONVERSION = Regex("^(.+?)\\s*([a-zA-Z°/][a-zA-Z0-9°/]*)\\s+(?:to|in|->)\\s+([a-zA-Z°/][a-zA-Z0-9°/]*)$", RegexOption.IGNORE_CASE)
    private val PERCENT_OF = Regex("^(.+?)%\\s+of\\s+(.+)$", RegexOption.IGNORE_CASE)

    fun unitNamed(word: String): String? = UNITS[word.lowercase()]?.canonical

    fun evaluate(input: String): CalcResult? {
        val raw = input.trim().let { if (it.startsWith("=")) it.drop(1).trim() else it }
        if (raw.isEmpty() || raw.length > MAX_INPUT) return null

        CONVERSION.matchEntire(raw)?.let { m ->
            val from = UNITS[m.groupValues[2].lowercase()]
            val to = UNITS[m.groupValues[3].lowercase()]
            if (from != null && to != null && from.category == to.category) {
                val src = parseExpr(m.groupValues[1], requireOp = false) ?: return null
                val base = (src + from.offset) * from.factor
                val converted = base / to.factor - to.offset
                if (!converted.isFinite()) return null
                return CalcResult(converted, "${formatNumber(converted)} ${to.canonical}", to.canonical)
            }
        }

        PERCENT_OF.matchEntire(raw)?.let { m ->
            val pct = parseExpr(m.groupValues[1], requireOp = false) ?: return null
            val base = parseExpr(m.groupValues[2], requireOp = false) ?: return null
            val res = (pct * 0.01) * base
            if (!res.isFinite()) return null
            return CalcResult(res, formatNumber(res))
        }

        val value = parseExpr(raw, requireOp = true) ?: return null
        if (!value.isFinite()) return null
        return CalcResult(value, formatNumber(value))
    }

    private fun parseExpr(
        text: String,
        requireOp: Boolean,
    ): Double? {
        val parser = Parser(text)
        val value = parser.parse() ?: return null
        if (requireOp && !parser.hasOp) return null
        return value
    }

    private fun formatNumber(v: Double): String {
        val clean = if (abs(v) < 1e-12) 0.0 else v
        val rounded = round(clean)
        if (abs(clean - rounded) < 1e-9 && abs(clean) < 1e15) {
            return rounded.toLong().toString()
        }
        val formatted = String.format(Locale.US, "%.6f", clean)
        return if ('.' in formatted) formatted.trimEnd('0').trimEnd('.') else formatted
    }

    private class Parser(
        private val s: String,
    ) {
        private var pos = 0
        private var depth = 0
        var hasOp = false

        fun parse(): Double? {
            val v = expr() ?: return null
            skipSpace()
            return if (pos == s.length) v else null
        }

        private fun skipSpace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun expr(): Double? {
            var left = term() ?: return null
            while (true) {
                skipSpace()
                if (pos >= s.length) break
                val op = s[pos]
                if (op != '+' && op != '-') break
                pos++
                hasOp = true
                val right = term() ?: return null
                left = if (op == '+') left + right else left - right
            }
            return left
        }

        private fun term(): Double? {
            var left = power() ?: return null
            while (true) {
                skipSpace()
                if (pos >= s.length) break
                val op = s[pos]
                when (op) {
                    '*', '×' -> {
                        if (op == '*' && pos + 1 < s.length && s[pos + 1] == '*') break
                        pos++
                        hasOp = true
                        val right = power() ?: return null
                        left *= right
                    }
                    '/', '÷' -> {
                        pos++
                        hasOp = true
                        val right = power() ?: return null
                        if (right == 0.0) return null
                        left /= right
                    }
                    '%' -> {
                        pos++
                        hasOp = true
                        val next = peekNextNonSpace()
                        if (next != null && (next.isDigit() || next == '(' || next == '.' || next.isLetter())) {
                            val right = power() ?: return null
                            if (right == 0.0) return null
                            left %= right
                        } else {
                            left *= 0.01
                        }
                    }
                    else -> break
                }
            }
            return left
        }

        private fun peekNextNonSpace(): Char? {
            var i = pos
            while (i < s.length && s[i].isWhitespace()) i++
            return if (i < s.length) s[i] else null
        }

        private fun power(): Double? {
            val base = unary() ?: return null
            skipSpace()
            if (pos < s.length && (s[pos] == '^' || (s[pos] == '*' && pos + 1 < s.length && s[pos + 1] == '*'))) {
                pos += if (s[pos] == '^') 1 else 2
                hasOp = true
                val exp = power() ?: return null
                return base.pow(exp)
            }
            return base
        }

        private fun unary(): Double? {
            skipSpace()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '+' -> {
                    pos++
                    hasOp = true
                    unary()
                }
                '-' -> {
                    pos++
                    hasOp = true
                    unary()?.let { -it }
                }
                else -> primary()
            }
        }

        private fun primary(): Double? {
            skipSpace()
            if (pos >= s.length) return null
            if (s[pos] == '(') {
                if (++depth > MAX_DEPTH) return null
                pos++
                val v = expr() ?: return null
                skipSpace()
                if (pos >= s.length || s[pos] != ')') return null
                pos++
                depth--
                return v
            }
            if (s[pos] == 'π') {
                pos++
                hasOp = true
                return PI
            }
            if (s[pos].isDigit() || s[pos] == '.') {
                return number()
            }
            if (s[pos].isLetter()) {
                val start = pos
                while (pos < s.length && (s[pos].isLetterOrDigit())) pos++
                val ident = s.substring(start, pos).lowercase()
                skipSpace()
                if (pos < s.length && s[pos] == '(') {
                    if (++depth > MAX_DEPTH) return null
                    pos++
                    val arg = expr() ?: return null
                    skipSpace()
                    if (pos >= s.length || s[pos] != ')') return null
                    pos++
                    depth--
                    hasOp = true
                    return applyFn(ident, arg)
                }
                return when (ident) {
                    "pi" -> {
                        hasOp = true
                        PI
                    }
                    "e" -> {
                        hasOp = true
                        kotlin.math.E
                    }
                    "tau" -> {
                        hasOp = true
                        2.0 * PI
                    }
                    else -> null
                }
            }
            return null
        }

        private fun number(): Double? {
            val start = pos
            var seenDot = false
            while (pos < s.length) {
                val c = s[pos]
                when {
                    c.isDigit() || c == '_' -> pos++
                    c == '.' && !seenDot -> {
                        seenDot = true
                        pos++
                    }
                    else -> break
                }
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                val expStart = pos
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                val digitsStart = pos
                while (pos < s.length && s[pos].isDigit()) pos++
                if (pos == digitsStart) pos = expStart
            }
            val raw = s.substring(start, pos).replace("_", "")
            return raw.toDoubleOrNull()
        }

        private fun applyFn(
            name: String,
            x: Double,
        ): Double? =
            when (name) {
                "sqrt" -> if (x >= 0) sqrt(x) else null
                "abs" -> abs(x)
                "sin" -> sin(x)
                "cos" -> cos(x)
                "tan" -> tan(x)
                "asin" -> if (x in -1.0..1.0) asin(x) else null
                "acos" -> if (x in -1.0..1.0) acos(x) else null
                "atan" -> atan(x)
                "ln" -> if (x > 0) ln(x) else null
                "log" -> if (x > 0) log10(x) else null
                "log2" -> if (x > 0) log2(x) else null
                "exp" -> exp(x)
                "floor" -> floor(x)
                "ceil" -> ceil(x)
                "round" -> round(x)
                else -> null
            }
    }
}
