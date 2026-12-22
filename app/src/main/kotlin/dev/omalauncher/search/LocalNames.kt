package dev.omalauncher.search

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import java.text.DecimalFormatSymbols
import java.util.Currency
import java.util.Locale

internal object LocalNames {
    private val UNITS =
        listOf(
            "mm" to MeasureUnit.MILLIMETER,
            "cm" to MeasureUnit.CENTIMETER,
            "m" to MeasureUnit.METER,
            "km" to MeasureUnit.KILOMETER,
            "in" to MeasureUnit.INCH,
            "ft" to MeasureUnit.FOOT,
            "yd" to MeasureUnit.YARD,
            "mi" to MeasureUnit.MILE,
            "mg" to MeasureUnit.MILLIGRAM,
            "g" to MeasureUnit.GRAM,
            "kg" to MeasureUnit.KILOGRAM,
            "t" to MeasureUnit.METRIC_TON,
            "oz" to MeasureUnit.OUNCE,
            "lb" to MeasureUnit.POUND,
            "s" to MeasureUnit.SECOND,
            "min" to MeasureUnit.MINUTE,
            "h" to MeasureUnit.HOUR,
            "d" to MeasureUnit.DAY,
            "wk" to MeasureUnit.WEEK,
            "km/h" to MeasureUnit.KILOMETER_PER_HOUR,
            "m/s" to MeasureUnit.METER_PER_SECOND,
            "ml" to MeasureUnit.MILLILITER,
            "l" to MeasureUnit.LITER,
            "ha" to MeasureUnit.HECTARE,
            "acre" to MeasureUnit.ACRE,
            "gal" to MeasureUnit.GALLON,
        )

    private val COUNTS = listOf(1.0, 2.0, 5.0, 1.5)
    private val WIDTHS = listOf(MeasureFormat.FormatWidth.WIDE, MeasureFormat.FormatWidth.SHORT, MeasureFormat.FormatWidth.NARROW)

    fun decimalComma(locale: Locale): Boolean = DecimalFormatSymbols.getInstance(locale).decimalSeparator == ','

    fun units(locale: Locale): List<Pair<String, String>> =
        WIDTHS.flatMap { width ->
            val format = MeasureFormat.getInstance(locale, width)
            UNITS.flatMap { (symbol, unit) ->
                COUNTS
                    .map { format.format(Measure(it, unit)).filterNot { c -> c.isDigit() || c == '.' || c == ',' }.trim() }
                    .filter { name -> name.isNotEmpty() && name.none(Char::isWhitespace) }
                    .distinct()
                    .map { it to symbol }
            }
        }

    fun currencies(locale: Locale): List<Pair<String, String>> {
        val codes = Currency.getAvailableCurrencies().map { it.currencyCode }.sorted()
        val ordered = CurrencyWords.COMMON + (codes - CurrencyWords.COMMON.toSet())
        return CurrencyWords.SYMBOLS +
            ordered.map { it to it } +
            CurrencyWords.COMMON.flatMap { code ->
                listOf(locale, Locale.ENGLISH).flatMap { language ->
                    Currency
                        .getInstance(code)
                        .getDisplayName(language)
                        .split(' ')
                        .filter { it.length > 2 }
                        .map { it to code }
                }
            }
    }

    fun homeCurrency(locale: Locale): String? = runCatching { Currency.getInstance(locale)?.currencyCode }.getOrNull()
}
