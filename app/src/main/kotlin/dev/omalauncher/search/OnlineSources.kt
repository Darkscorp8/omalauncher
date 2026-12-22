package dev.omalauncher.search

import android.content.Context
import androidx.core.text.util.LocalePreferences
import dev.omalauncher.R
import dev.omalauncher.net.httpText
import dev.omalauncher.system.copyText
import dev.omalauncher.system.openUrl
import dev.omalauncher.widgets.lang.matchScore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.net.URLEncoder
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

internal class CachedFetch(
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (String) -> String,
) {
    private class Kept(
        val body: String,
        val at: Long,
    )

    private val kept =
        object : LinkedHashMap<String, Kept>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, Kept>) = size > MAX_KEPT
        }

    suspend fun get(url: String): String {
        synchronized(kept) { kept[url]?.takeIf { now() - it.at < KEEP_MS } }?.let { return it.body }
        val body = fetch(url)
        synchronized(kept) { kept[url] = Kept(body, now()) }
        return body
    }

    private companion object {
        const val MAX_KEPT = 64
        const val KEEP_MS = 10 * 60_000L
    }
}

internal val onlineAnswers = CachedFetch { url -> httpText(url) }

private fun enc(text: String): String = URLEncoder.encode(text, Charsets.UTF_8.name())

internal fun Locale.siteLanguage(): String = toLanguageTag().substringBefore('-')

internal object OnlineQuery {
    private const val MIN_LETTERS = 2
    private const val MAX_LENGTH = 120

    fun allowed(text: String): Boolean {
        val q = text.trim()
        return q.length <= MAX_LENGTH && '\n' !in q && '@' !in q && q[0] !in "/~!" && q.count(Char::isLetter) >= MIN_LETTERS && SearchUrls.detectUrl(q) == null
    }
}

internal class SuggestSearchSource(
    private val language: () -> Locale,
    private val fetch: CachedFetch,
    private val onPick: (String) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_suggest
    override val deferred = true

    override suspend fun query(text: String): List<SearchHit> {
        if (!OnlineQuery.allowed(text)) return emptyList()
        val body = fetch.get("https://suggestqueries.google.com/complete/search?client=firefox&ie=utf-8&oe=utf-8&hl=${language().siteLanguage()}&q=${enc(text.trim())}")
        return parse(body, text.trim()).map { phrase ->
            SearchHit(id = "$ID:$phrase", sourceId = id, title = phrase, score = SCORE, onOpen = { onPick(phrase) })
        }
    }

    companion object {
        const val ID = "suggest"
        private const val SCORE = 50
        private const val MAX_HITS = 5

        fun parse(
            body: String,
            typed: String,
        ): List<String> {
            val phrases = JSONArray(body).getJSONArray(1)
            return (0 until phrases.length())
                .map { phrases.getString(it) }
                .filter { it.isNotBlank() && !it.equals(typed, ignoreCase = true) }
                .distinct()
                .take(MAX_HITS)
        }
    }
}

internal class AnswersSearchSource(
    private val context: Context,
    private val fetch: CachedFetch,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_answers
    override val deferred = true

    private class Words(
        val locale: Locale,
        val currencies: CurrencyWords,
        val weather: WordIndex<Unit>,
    )

    @Volatile
    private var words: Words? = null

    private fun words(): Words {
        val locale = context.resources.configuration.locales[0]
        words?.takeIf { it.locale == locale }?.let { return it }
        return Words(
            locale,
            CurrencyWords(
                LocalNames.currencies(locale),
                LocalNames.homeCurrency(locale),
                setOf("rate", context.getString(R.string.search_word_rate).lowercase()),
                LocalNames.decimalComma(locale),
            ),
            WordIndex(listOf("weather" to Unit, context.getString(R.string.search_word_weather) to Unit)),
        ).also { words = it }
    }

    override suspend fun query(text: String): List<SearchHit> {
        val q = text.trim()
        val words = words()
        words.currencies.parse(q)?.let { return listOfNotNull(rate(it, words.locale)) }
        if (!OnlineQuery.allowed(q)) return emptyList()
        WeatherAnswer.placeOf(q) { words.weather.find(it) != null }?.let { place -> return listOfNotNull(weather(place, q, words.locale)) }
        return if (q.length < MIN_FACT) emptyList() else listOfNotNull(fact(q, words.locale))
    }

    private suspend fun rate(
        ask: CurrencyAsk,
        locale: Locale,
    ): SearchHit? {
        val rate = RateAnswer.rate(fetch.get("https://open.er-api.com/v6/latest/${ask.from}"), ask.to) ?: return null
        val title = RateAnswer.text(ask, rate, locale)
        return SearchHit("$ID:rate", id, title, RATES_CREDIT, SCORE, onOpen = { context.copyText("rate", title.substringAfter("= ")) })
    }

    private suspend fun weather(
        place: String,
        query: String,
        locale: Locale,
    ): SearchHit? {
        val asked = place.ifEmpty { ZoneId.systemDefault().id.substringAfterLast('/').replace('_', ' ') }
        val spots =
            coroutineScope {
                WeatherAnswer
                    .spellings(asked)
                    .map { name -> async { name to fetch.get("https://geocoding-api.open-meteo.com/v1/search?count=5&language=${locale.siteLanguage()}&name=${enc(name)}") } }
                    .map { it.await() }
            }
        val spot = WeatherAnswer.spot(spots) ?: return null
        val fahrenheit = LocalePreferences.getTemperatureUnit(locale) == LocalePreferences.TemperatureUnit.FAHRENHEIT
        val body =
            fetch.get(
                "https://api.open-meteo.com/v1/forecast?latitude=${spot.latitude}&longitude=${spot.longitude}&current=temperature_2m,weather_code" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min&forecast_days=3&timezone=auto" + if (fahrenheit) "&temperature_unit=fahrenheit" else "",
            )
        val (title, subtitle) = WeatherAnswer.text(body, spot.name, locale)
        return SearchHit("$ID:weather", id, title, "$subtitle · Open-Meteo", SCORE, onOpen = { context.openUrl(SearchUrls.buildWebSearchUrl(SearchUrls.GOOGLE, query) ?: return@SearchHit) })
    }

    private suspend fun fact(
        query: String,
        locale: Locale,
    ): SearchHit? =
        coroutineScope {
            val instant = async { answerOrNull { FactAnswer.instant(fetch.get("https://api.duckduckgo.com/?format=json&no_html=1&skip_disambig=1&q=${enc(query)}"), query) } }
            val article =
                withTimeoutOrNull(ARTICLE_MS) {
                    answerOrNull {
                        val site = "https://${locale.siteLanguage()}.wikipedia.org"
                        FactAnswer.article(
                            fetch.get(
                                "$site/w/api.php?action=query&format=json&formatversion=2&generator=prefixsearch&gpslimit=1&redirects=1" +
                                    "&prop=extracts%7Cdescription&exintro=1&explaintext=1&exsentences=2&gpssearch=${enc(query)}",
                            ),
                            site,
                        )
                    }
                }
            val fact = article?.also { instant.cancel() } ?: instant.await() ?: return@coroutineScope null
            SearchHit("$ID:fact", id, fact.title, "${fact.text} · ${fact.credit}", SCORE, onOpen = { context.openUrl(fact.url) })
        }

    private suspend fun <T> answerOrNull(ask: suspend () -> T?): T? =
        try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    companion object {
        const val ID = "answers"
        private const val SCORE = 60
        private const val MIN_FACT = 3
        private const val ARTICLE_MS = 2_500L

        private const val RATES_CREDIT = "Rates By Exchange Rate API"
    }
}

internal object RateAnswer {
    fun rate(
        body: String,
        to: String,
    ): BigDecimal? {
        val answer = JSONObject(body)
        if (answer.optString("result") != "success") return null
        val rate = answer.getJSONObject("rates").optDouble(to)
        return rate.takeIf { it.isFinite() && it > 0 }?.let(BigDecimal::valueOf)
    }

    fun text(
        ask: CurrencyAsk,
        rate: BigDecimal,
        locale: Locale,
    ): String {
        val numbers = NumberFormat.getNumberInstance(locale)
        val total = ask.amount * rate
        numbers.maximumFractionDigits = 2
        val shown = if (total < BigDecimal.ONE) total.round(MathContext(3)).also { numbers.maximumFractionDigits = it.scale().coerceIn(2, 8) } else total
        return "${NumberFormat.getNumberInstance(locale).format(ask.amount)} ${ask.from} = ${numbers.format(shown)} ${ask.to}"
    }
}

internal object WeatherAnswer {
    class Spot(
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val population: Int,
    )

    fun placeOf(
        text: String,
        isWeather: (String) -> Boolean,
    ): String? {
        val words = text.trim().trimEnd('?').split(Regex("\\s+"))
        val rest =
            when {
                isWeather(words.first()) -> words.drop(1)
                isWeather(words.last()) -> words.dropLast(1)
                else -> return null
            }
        val named = if (rest.size > 1 && rest.first().length <= 2 && rest.first().first().isLowerCase()) rest.drop(1) else rest
        return named.joinToString(" ")
    }

    fun spellings(place: String): List<String> = listOf(place) + (1..2).filter { place.length - it >= 4 }.map { place.dropLast(it) }

    fun spot(answers: List<Pair<String, String>>): Spot? {
        val found =
            answers.flatMap { (spelling, body) ->
                val results = JSONObject(body).optJSONArray("results") ?: JSONArray()
                (0 until results.length()).map { results.getJSONObject(it) }.map { spelling to Spot(it.getString("name"), it.getDouble("latitude"), it.getDouble("longitude"), it.optInt("population")) }
            }
        val asked = answers.firstOrNull()?.first ?: return null
        val exact = found.filter { it.second.name.equals(asked, ignoreCase = true) }
        return exact.ifEmpty { found }.maxByOrNull { it.second.population }?.second
    }

    fun text(
        body: String,
        place: String,
        locale: Locale,
    ): Pair<String, String> {
        val answer = JSONObject(body)
        val current = answer.getJSONObject("current")
        val daily = answer.getJSONObject("daily")
        val days = daily.getJSONArray("time")
        val low = daily.getJSONArray("temperature_2m_min")
        val high = daily.getJSONArray("temperature_2m_max")
        val codes = daily.getJSONArray("weather_code")
        val forecast =
            (0 until days.length()).joinToString(" · ") { i ->
                val day = LocalDate.parse(days.getString(i)).dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                "$day ${sky(codes.getInt(i))} ${degrees(low.getDouble(i))}…${degrees(high.getDouble(i))}"
            }
        return "${sky(current.getInt("weather_code"))} ${degrees(current.getDouble("temperature_2m"))} · $place" to forecast
    }

    private fun degrees(value: Double): String = "${value.roundToInt()}°"

    fun sky(code: Int): String =
        when (code) {
            0 -> "☀"
            1, 2 -> "⛅"
            3 -> "☁"
            45, 48 -> "🌫"
            in 71..77, 85, 86 -> "🌨"
            in 95..99 -> "⛈"
            else -> "🌧"
        }
}

internal class Fact(
    val title: String,
    val text: String,
    val url: String,
    val credit: String,
)

internal object FactAnswer {
    fun article(
        body: String,
        site: String,
    ): Fact? {
        val page = JSONObject(body).optJSONObject("query")?.optJSONArray("pages")?.optJSONObject(0) ?: return null
        val title = page.optString("title")
        val text = page.optString("extract").ifBlank { page.optString("description") }.oneLine()
        if (title.isBlank() || text.isBlank()) return null
        return Fact(title, text, "$site/?curid=${page.getLong("pageid")}", "Wikipedia")
    }

    fun instant(
        body: String,
        query: String,
    ): Fact? {
        val answer = JSONObject(body)
        val said = answer.opt("Answer") as? String
        val url = answer.optString("AbstractURL").ifBlank { "https://duckduckgo.com/?q=${enc(query)}" }
        if (!said.isNullOrBlank()) return Fact(said.oneLine(), query, url, "DuckDuckGo")
        val title = answer.optString("Heading")
        val text = answer.optString("AbstractText").oneLine()
        if (title.isBlank() || text.isBlank() || matchScore(title, query) <= 0) return null
        return Fact(title, text, url, "DuckDuckGo")
    }

    private fun String.oneLine(): String = trim().replace(Regex("\\s+"), " ")
}
