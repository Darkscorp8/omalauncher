package dev.omalauncher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class QuantitiesTest {
    private val units = listOf("километр" to "km", "километра" to "km", "миля" to "mi", "мили" to "mi", "кг" to "kg", "фунт" to "lb", "минута" to "min")
    private val russian = LocalCalc(decimalComma = true, unitNames = units)
    private val english = LocalCalc(decimalComma = false, unitNames = emptyList())

    @Test fun readsNumbersTheWayTheLanguageWritesThem() {
        assertEquals(BigDecimal("1234.5"), Quantity.decimal("1 234,5", decimalComma = true))
        assertEquals(BigDecimal("1234.5"), Quantity.decimal("1,234.5", decimalComma = false))
        assertEquals(BigDecimal("1000"), Quantity.decimal("1,000", decimalComma = false))
        assertEquals(BigDecimal("1.000"), Quantity.decimal("1,000", decimalComma = true))
        assertEquals(BigDecimal("2.5"), Quantity.decimal("2.5", decimalComma = true))
    }

    @Test fun sumsTakeTheDecimalCommaAndATrailingEquals() {
        assertEquals("96", english.evaluate("12*8=")?.text)
        assertEquals("4", russian.evaluate("1,5+2,5")?.text)
        assertEquals("1001", english.evaluate("1,000+1")?.text)
    }

    @Test fun unitsConvertByTheirNamesInAnyCase() {
        val plain = english.evaluate("5 km to mi")?.text
        assertEquals(plain, russian.evaluate("5 км в мили".replace("км", "километров"))?.text)
        assertEquals(plain, russian.evaluate("5 километров в милях")?.text)
        assertEquals(plain, english.evaluate("5 km mi")?.text)
        assertNull(russian.evaluate("5 минут тишины"))
        assertNull(russian.evaluate("телеграм"))
    }

    private val money =
        CurrencyWords(
            CurrencyWords.SYMBOLS + CurrencyWords.COMMON.map { it to it } + listOf("доллар" to "USD", "евро" to "EUR", "рубль" to "RUB", "рублей" to "RUB"),
            home = "RUB",
            rateWords = setOf("rate", "курс"),
            decimalComma = true,
        )

    private fun ask(text: String) = money.parse(text)?.let { "${it.amount.toPlainString()} ${it.from} ${it.to}" }

    @Test fun currencyQuestionsNameTheMoneyAndDefaultToTheHomeOne() {
        assertEquals("100 USD EUR", ask("100 usd to eur"))
        assertEquals("100 USD RUB", ask("100 долларов в рублях"))
        assertEquals("100 USD RUB", ask("100$"))
        assertEquals("1 USD RUB", ask("курс доллара"))
        assertEquals("1 EUR USD", ask("евро в доллар"))
    }

    @Test fun ordinaryTextIsNotAboutMoney() {
        for (text in listOf("доллар", "100 рублей", "евроопт магазин", "купить доллар завтра утром дешево", "12*8", "телеграм")) assertNull(text, ask(text))
    }
}
