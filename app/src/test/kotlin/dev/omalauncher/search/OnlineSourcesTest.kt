package dev.omalauncher.search

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Locale

class OnlineSourcesTest {
    @Test fun repliesAreKeptForAWhileAndFailuresAreNot() = runTest {
        var time = 0L
        var calls = 0
        val fetch = CachedFetch(now = { time }) { if (it == "bad") error("offline") else "$it${++calls}" }
        assertEquals("a1", fetch.get("a"))
        assertEquals("a1", fetch.get("a"))
        time = 11 * 60_000L
        assertEquals("a2", fetch.get("a"))
        repeat(2) { assertTrue(runCatching { fetch.get("bad") }.isFailure) }
        repeat(70) { fetch.get("u$it") }
        assertEquals("a73", fetch.get("a"))
    }

    @Test fun textThatLooksPrivateIsNotSent() {
        for (text in listOf("me@example.com", "/etc/hosts", "~/notes", "example.com/x", "12*8", "a", "!yt cats", "two\nlines", "x".repeat(200))) assertFalse(text, OnlineQuery.allowed(text))
        for (text in listOf("cats", "погода москва", "ты")) assertTrue(text, OnlineQuery.allowed(text))
    }

    @Test fun suggestionsLeaveOutWhatIsTyped() {
        assertEquals(listOf("cats", "cat food"), SuggestSearchSource.parse("""["cat",["Cat","cats","cats","cat food"]]""", "cat"))
        assertEquals(emptyList<String>(), SuggestSearchSource.parse("""["zzz",[]]""", "zzz"))
    }

    @Test fun ratesMultiplyAndKeepSmallAmountsReadable() {
        val rate = RateAnswer.rate("""{"result":"success","rates":{"EUR":0.5,"BTC":0}}""", "EUR")
        assertEquals("100 USD = 50 EUR", RateAnswer.text(CurrencyAsk(BigDecimal(100), "USD", "EUR"), rate!!, Locale.US))
        assertEquals("1 VND = 0.0000381 USD", RateAnswer.text(CurrencyAsk(BigDecimal.ONE, "VND", "USD"), BigDecimal("0.0000381"), Locale.US))
        assertNull(RateAnswer.rate("""{"result":"success","rates":{"EUR":0.5}}""", "XXX"))
        assertNull(RateAnswer.rate("""{"result":"error"}""", "EUR"))
    }

    private fun place(text: String) = WeatherAnswer.placeOf(text) { it == "погода" || it == "weather" }

    @Test fun weatherTakesThePlaceFromEitherSide() {
        assertEquals("москве", place("погода в москве"))
        assertEquals("New York", place("New York weather"))
        assertEquals("", place("погода"))
        assertNull(place("погодите"))
    }

    @Test fun theBiggestPlaceWinsUnlessOneIsSpelledExactly() {
        fun reply(vararg spots: Pair<String, Int>) =
            spots.joinToString(",", """{"results":[""", "]}") { (name, people) -> """{"name":"$name","latitude":1,"longitude":2,"population":$people}""" }
        assertEquals("Москва", WeatherAnswer.spot(listOf("москве" to reply("Москверо" to 93), "москв" to reply("Москва" to 10_000_000)))?.name)
        assertEquals("Paris", WeatherAnswer.spot(listOf("paris" to reply("Paris" to 5, "Parisville" to 9)))?.name)
        assertNull(WeatherAnswer.spot(listOf("x" to "{}")))
        assertEquals(listOf("москве", "москв", "моск"), WeatherAnswer.spellings("москве"))
        assertEquals(listOf("рим"), WeatherAnswer.spellings("рим"))
    }

    @Test fun weatherReadsAsOneLineAndAForecast() {
        val body = """{"current":{"temperature_2m":-3.6,"weather_code":71},"daily":{"time":["2026-12-21","2026-12-22"],"weather_code":[0,95],"temperature_2m_min":[-8,-5],"temperature_2m_max":[-2,1]}}"""
        val (now, forecast) = WeatherAnswer.text(body, "Oslo", Locale.US)
        assertEquals("🌨 -4° · Oslo", now)
        assertEquals("Mon ☀ -8°…-2° · Tue ⛈ -5°…1°", forecast)
    }

    @Test fun factsNeedATitleThatFitsTheQuery() {
        val page = """{"query":{"pages":[{"pageid":7,"title":"Cat","extract":"A cat  is\nan animal."}]}}"""
        val fact = FactAnswer.article(page, "https://en.wikipedia.org")!!
        assertEquals("A cat is an animal.", fact.text)
        assertEquals("https://en.wikipedia.org/?curid=7", fact.url)
        assertNull(FactAnswer.article("{}", "https://en.wikipedia.org"))
        val instant = """{"Heading":"Kotlin","AbstractText":"A language.","AbstractURL":"https://x.org","Answer":{}}"""
        assertEquals("A language.", FactAnswer.instant(instant, "kotlin")?.text)
        assertNull(FactAnswer.instant(instant, "пельмени"))
        assertNull(FactAnswer.instant("""{"Heading":"","AbstractText":""}""", "cat"))
    }
}
