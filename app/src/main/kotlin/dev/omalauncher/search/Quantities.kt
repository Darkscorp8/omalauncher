package dev.omalauncher.search

import dev.omalauncher.widgets.lang.Calc
import dev.omalauncher.widgets.lang.CalcResult
import java.math.BigDecimal

internal class Quantity(
    val amount: BigDecimal?,
    val words: List<String>,
) {
    companion object {
        private val NUMBER = Regex("\\d+(?:[ \\u00a0\\u202f]\\d{3})*(?:[.,]\\d+)*")
        private val BREAK = Regex("[\\s=→>]+|(?<=\\s)-+(?=[\\s>])")

        fun parse(
            text: String,
            decimalComma: Boolean,
        ): Quantity? {
            val numbers = NUMBER.findAll(text).toList()
            if (numbers.size > 1) return null
            val number = numbers.firstOrNull()?.value
            val rest = if (number == null) text else text.replaceFirst(number, " ")
            return Quantity(number?.let { decimal(it, decimalComma) }, rest.split(BREAK).filter { it.isNotEmpty() && it != "-" })
        }

        fun decimal(
            number: String,
            decimalComma: Boolean,
        ): BigDecimal? {
            val digits = number.filterNot { it.isWhitespace() || it == '\u00a0' || it == '\u202f' }
            val commas = digits.count { it == ',' }
            val dots = digits.count { it == '.' }
            val mark =
                when {
                    commas > 0 && dots > 0 -> if (digits.lastIndexOf(',') > digits.lastIndexOf('.')) ',' else '.'
                    commas == 1 -> ','.takeIf { decimalComma || digits.length - digits.indexOf(',') != 4 }
                    dots == 1 -> '.'
                    else -> null
                }
            return digits.filter { it.isDigit() || it == mark }.replace(',', '.').toBigDecimalOrNull()
        }
    }
}

internal class WordIndex<T>(
    names: List<Pair<String, T>>,
) {
    private val exact = HashMap<String, T>().apply { for ((name, value) in names) putIfAbsent(name.lowercase(), value) }
    private val long = names.map { (name, value) -> name.lowercase() to value }.filter { it.first.length >= MIN_STEM + 1 }

    fun find(word: String): T? {
        val typed = word.lowercase().trimEnd('.', ',', '?')
        exact[typed]?.let { return it }
        if (typed.length < MIN_STEM + 1) return null
        return long
            .map { (name, value) -> Triple(name.commonPrefixWith(typed).length, name, value) }
            .filter { (shared, name, _) -> shared >= MIN_STEM && shared >= typed.length - MAX_TYPED_ENDING && shared >= name.length - MAX_NAME_ENDING }
            .maxByOrNull { it.first }
            ?.third
    }

    private companion object {
        const val MIN_STEM = 3
        const val MAX_TYPED_ENDING = 3
        const val MAX_NAME_ENDING = 2
    }
}

internal class LocalCalc(
    private val decimalComma: Boolean,
    unitNames: List<Pair<String, String>>,
) {
    private val units = WordIndex(unitNames)

    fun evaluate(text: String): CalcResult? {
        val plain = text.trim().trimEnd('=').trim()
        return Calc.evaluate(marks(plain)) ?: convert(plain)
    }

    private fun marks(text: String): String = if (decimalComma) text.replace(DECIMAL_COMMA, ".") else text.replace(GROUP_COMMA, "")

    private fun convert(text: String): CalcResult? {
        val quantity = Quantity.parse(text, decimalComma) ?: return null
        val amount = quantity.amount ?: return null
        if (quantity.words.size !in 2..3) return null
        val from = unit(quantity.words.first()) ?: return null
        val to = unit(quantity.words.last()) ?: return null
        val sign = if (text.startsWith("-")) "-" else ""
        return Calc.evaluate("$sign${amount.toPlainString()} $from to $to")
    }

    private fun unit(word: String): String? = Calc.unitNamed(word) ?: units.find(word)

    private companion object {
        val DECIMAL_COMMA = Regex("(?<=\\d),(?=\\d)")
        val GROUP_COMMA = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
    }
}

internal class CurrencyAsk(
    val amount: BigDecimal,
    val from: String,
    val to: String,
)

internal class CurrencyWords(
    names: List<Pair<String, String>>,
    private val home: String?,
    private val rateWords: Set<String>,
    private val decimalComma: Boolean,
) {
    private val index = WordIndex(names)

    fun parse(text: String): CurrencyAsk? {
        val quantity = Quantity.parse(text, decimalComma) ?: return null
        if (quantity.words.isEmpty() || quantity.words.size > MAX_WORDS) return null
        val currencies = quantity.words.mapNotNull(index::find).distinct()
        val asksRate = quantity.words.any { it.lowercase() in rateWords }
        val from = currencies.firstOrNull() ?: return null
        if (index.find(quantity.words.first()) == null && !asksRate) return null
        val to =
            when {
                currencies.size == 2 -> currencies[1]
                currencies.size > 2 -> return null
                quantity.amount == null && !asksRate -> return null
                quantity.words.size > (if (asksRate) 2 else 1) -> return null
                from == home -> return null
                else -> home ?: return null
            }
        return CurrencyAsk(quantity.amount ?: BigDecimal.ONE, from, to)
    }

    companion object {
        private const val MAX_WORDS = 4

        val COMMON = listOf("USD", "EUR", "GBP", "RUB", "UAH", "CNY", "JPY", "INR", "TRY", "KRW", "PLN", "CZK", "HUF", "IDR", "THB", "VND", "IRR", "BRL", "MXN", "CHF", "CAD", "AUD", "KZT", "AED")

        val SYMBOLS = listOf("$" to "USD", "€" to "EUR", "£" to "GBP", "₽" to "RUB", "₴" to "UAH", "¥" to "JPY", "₹" to "INR", "₺" to "TRY", "₩" to "KRW", "₫" to "VND", "฿" to "THB", "₸" to "KZT")
    }
}
