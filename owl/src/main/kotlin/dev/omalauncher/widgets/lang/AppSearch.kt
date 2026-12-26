package dev.omalauncher.widgets.lang

import java.text.Normalizer
import kotlin.math.abs

// Tiers are 100 apart so a usage boost (under 100) reorders within a tier, never across.

private const val EXACT = 600
private const val PREFIX = 500
private const val WORD_PREFIX = 400
private const val INITIALS = 300
private const val SUBSTRING = 200
private const val SUBSEQUENCE = 100

private enum class MatchKind(val rank: Int) {
    TYPO(0),
    TRANSLIT(1),
    LAYOUT(2),
    LITERAL(3),
}

/** Combining marks left behind by NFD, so "Café" and "cafe" compare equal. */
private val MARKS = Regex("\\p{M}+")
private const val SHORT_I_PLACEHOLDER = '\uFFFE'

/** Unicode: İ lowercases to i plus a combining dot, so lowercasing comes before stripping marks. */
fun foldAccents(s: String): String {
    if (s.all { it < '\u0080' }) return s.lowercase()
    val nfd = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace("\u0438\u0306", SHORT_I_PLACEHOLDER.toString())
    return MARKS.replace(nfd, "").replace(SHORT_I_PLACEHOLDER, 'й')
}

data class LayoutPair(
    val id: String,
    val forward: Map<Char, Char>,
    val reverse: Map<Char, Char>,
) {
    fun convert(text: String): String? {
        val lower = text.lowercase()
        var hasForward = false
        var hasReverse = false
        for (c in lower) {
            if (c in forward) hasForward = true
            if (c in reverse) hasReverse = true
        }
        if (!hasForward && !hasReverse) return null
        val map = if (hasForward && !hasReverse) forward else if (hasReverse && !hasForward) reverse else forward
        val out = StringBuilder(lower.length)
        var changed = false
        for (c in lower) {
            val mapped = map[c]
            if (mapped != null) {
                out.append(mapped)
                changed = true
            } else {
                out.append(c)
            }
        }
        return if (changed) out.toString() else null
    }
}

interface TranslitRule {
    val id: String

    fun variants(folded: String): List<String>
}

object LocaleSearchRules {
    private val layouts = ArrayList<LayoutPair>()
    private val translits = ArrayList<TranslitRule>()

    init {
        registerLayout(
            LayoutPair(
                "ru-qwerty",
                forward =
                    mapOf(
                        'й' to 'q', 'ц' to 'w', 'у' to 'e', 'к' to 'r', 'е' to 't', 'н' to 'y',
                        'г' to 'u', 'ш' to 'i', 'щ' to 'o', 'з' to 'p', 'х' to '[', 'ъ' to ']',
                        'ф' to 'a', 'ы' to 's', 'в' to 'd', 'а' to 'f', 'п' to 'g', 'р' to 'h',
                        'о' to 'j', 'л' to 'k', 'д' to 'l', 'ж' to ';', 'э' to '\'',
                        'я' to 'z', 'ч' to 'x', 'с' to 'c', 'м' to 'v', 'и' to 'b', 'т' to 'n',
                        'ь' to 'm', 'б' to ',', 'ю' to '.', 'ё' to '`',
                    ),
                reverse =
                    mapOf(
                        'q' to 'й', 'w' to 'ц', 'e' to 'у', 'r' to 'к', 't' to 'е', 'y' to 'н',
                        'u' to 'г', 'i' to 'ш', 'o' to 'щ', 'p' to 'з', '[' to 'х', ']' to 'ъ',
                        'a' to 'ф', 's' to 'ы', 'd' to 'в', 'f' to 'а', 'g' to 'п', 'h' to 'р',
                        'j' to 'о', 'k' to 'л', 'l' to 'д', ';' to 'ж', '\'' to 'э',
                        'z' to 'я', 'x' to 'ч', 'c' to 'с', 'v' to 'м', 'b' to 'и', 'n' to 'т',
                        'm' to 'ь', ',' to 'б', '.' to 'ю', '`' to 'ё',
                    ),
            ),
        )
        registerTranslit(RuEnTranslit)
    }

    fun registerLayout(pair: LayoutPair) {
        if (layouts.none { it.id == pair.id }) layouts += pair
    }

    fun registerTranslit(rule: TranslitRule) {
        if (translits.none { it.id == rule.id }) translits += rule
    }

    fun layoutVariants(raw: String): List<String> = layouts.mapNotNull { it.convert(raw) }.distinct()

    fun translitVariants(folded: String): List<String> = translits.flatMap { it.variants(folded) }.distinct()
}

private object RuEnTranslit : TranslitRule {
    override val id = "ru-en"

    private val cyrToLatMap =
        mapOf(
            'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
            'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
            'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
            'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
            'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        )

    private val latDigraphs =
        listOf(
            "shch" to "щ",
            "you" to "ю",
            "zh" to "ж",
            "kh" to "х",
            "ch" to "ч",
            "sh" to "ш",
            "ts" to "ц",
            "yu" to "ю",
            "ya" to "я",
            "yo" to "ё",
            "oo" to "у",
            "ee" to "и",
            "ph" to "ф",
            "th" to "т",
            "wh" to "в",
            "qu" to "кв",
            "ck" to "к",
        )

    private val latSingle =
        mapOf(
            'a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф",
            'g' to "г", 'h' to "х", 'i' to "и", 'j' to "дж", 'k' to "к", 'l' to "л",
            'm' to "м", 'n' to "н", 'o' to "о", 'p' to "п", 'q' to "к", 'r' to "р",
            's' to "с", 't' to "т", 'u' to "у", 'v' to "в", 'w' to "в", 'x' to "кс",
            'y' to "й", 'z' to "з",
        )

    override fun variants(folded: String): List<String> {
        var hasCyr = false
        var hasLat = false
        for (c in folded) {
            if (c in '\u0400'..'\u04FF') hasCyr = true
            else if (c in 'a'..'z') hasLat = true
        }
        val out = ArrayList<String>(2)
        if (hasCyr) out += cyrToLat(folded)
        if (hasLat) out += latToCyr(folded)
        return out.filter { it.isNotEmpty() && it != folded }
    }

    private fun cyrToLat(s: String): String =
        buildString(s.length * 2) {
            for (c in s) append(cyrToLatMap[c] ?: c)
        }

    private fun latToCyr(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            var matched = false
            for ((digraph, cyr) in latDigraphs) {
                if (s.startsWith(digraph, i)) {
                    out.append(cyr)
                    i += digraph.length
                    matched = true
                    break
                }
            }
            if (!matched) {
                val c = s[i]
                out.append(latSingle[c] ?: c)
                i++
            }
        }
        return out.toString()
    }
}

private fun split(folded: String): List<String> {
    val words = ArrayList<String>(4)
    var start = -1
    var i = 0
    while (i < folded.length) {
        val c = folded.codePointAt(i)
        if (isWordChar(c)) {
            if (start < 0) start = i
        } else if (start >= 0) {
            words += folded.substring(start, i)
            start = -1
        }
        i += Character.charCount(c)
    }
    if (start >= 0) words += folded.substring(start)
    return words
}

private fun isWordChar(c: Int) =
    Character.isLetter(c) ||
        when (Character.getType(c).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }

private fun words(s: String) = split(foldAccents(s))

private class QueryForm(
    val text: String,
    val words: List<String>,
)

private class Query(
    raw: String,
) {
    val literal = foldAccents(raw.trim()).let { QueryForm(it, split(it)) }
    val layouts: List<QueryForm> =
        LocaleSearchRules.layoutVariants(raw.trim()).map { v ->
            val f = foldAccents(v)
            QueryForm(f, split(f))
        }
    val translits: List<QueryForm> =
        LocaleSearchRules.translitVariants(literal.text).map { v ->
            val f = foldAccents(v)
            QueryForm(f, split(f))
        }
}

class SearchCatalog<T>(
    items: List<T>,
    name: (T) -> String,
    aliases: (T) -> List<String> = { emptyList() },
) {
    internal class Entry<T>(
        val item: T,
        val rawLength: Int,
        val foldedName: String,
        val nameWords: List<String>,
        val foldedAliases: List<String>,
        val aliasWords: List<List<String>>,
        val translits: List<Pair<String, List<String>>>,
    )

    fun bestMatches(
        query: String,
        limit: Int,
        tieBreak: Comparator<T>? = null,
        include: (T) -> Boolean = { true },
    ): List<Pair<T, Int>> {
        require(limit >= 0)
        if (limit == 0 || entries.isEmpty()) return emptyList()
        val q = Query(query)
        if (q.literal.text.isEmpty()) return emptyList()
        val hits = ArrayList<Pair<T, Int>>(minOf(limit, entries.size))
        for (e in entries) {
            if (!include(e.item)) continue
            val score = evaluate(e.foldedName, e.nameWords, e.foldedAliases, e.aliasWords, e.translits, q).score
            if (score <= 0) continue
            var low = 0
            var high = hits.size
            while (low < high) {
                val mid = (low + high) ushr 1
                val other = hits[mid]
                if (score > other.second || (score == other.second && tieBreak != null && tieBreak.compare(e.item, other.first) < 0)) {
                    high = mid
                } else {
                    low = mid + 1
                }
            }
            if (low >= limit) continue
            if (hits.size == limit) hits.removeAt(limit - 1)
            hits.add(low, e.item to score)
        }
        return hits
    }

    internal val entries: List<Entry<T>> =
        items.map { item ->
            val rawName = name(item)
            val fn = foldAccents(rawName)
            val fa = aliases(item).map { foldAccents(it) }.filter { it.isNotEmpty() }
            val tr =
                (listOf(fn) + fa)
                    .flatMap { LocaleSearchRules.translitVariants(it) }
                    .distinct()
                    .map { it to split(it) }
            Entry(
                item = item,
                rawLength = rawName.length,
                foldedName = fn,
                nameWords = split(fn),
                foldedAliases = fa,
                aliasWords = fa.map(::split),
                translits = tr,
            )
        }
}

fun matchScore(
    name: String,
    query: String,
    aliases: List<String> = emptyList(),
): Int {
    val q = Query(query)
    if (q.literal.text.isEmpty()) return 0
    val fn = foldAccents(name)
    val nw = split(fn)
    val fa = aliases.map { foldAccents(it) }.filter { it.isNotEmpty() }
    val aw = fa.map(::split)
    val tr = (listOf(fn) + fa).flatMap { LocaleSearchRules.translitVariants(it) }.distinct().map { it to split(it) }
    return evaluate(fn, nw, fa, aw, tr, q).score
}

private data class EvalResult(
    val score: Int,
    val kind: MatchKind,
) {
    companion object {
        val NONE = EvalResult(0, MatchKind.TYPO)
    }
}

private fun evaluate(
    foldedName: String,
    nameWords: List<String>,
    foldedAliases: List<String>,
    aliasWords: List<List<String>>,
    nameTranslits: List<Pair<String, List<String>>>,
    query: Query,
): EvalResult {
    var lit = scoreForm(foldedName, nameWords, query.literal)
    for (i in foldedAliases.indices) {
        val s = scoreForm(foldedAliases[i], aliasWords[i], query.literal)
        if (s > lit) lit = s
    }
    if (lit > 0) return EvalResult(lit, MatchKind.LITERAL)

    var layoutBest = 0
    for (lf in query.layouts) {
        var s = scoreForm(foldedName, nameWords, lf)
        for (i in foldedAliases.indices) {
            val sa = scoreForm(foldedAliases[i], aliasWords[i], lf)
            if (sa > s) s = sa
        }
        if (s > layoutBest) layoutBest = s
    }
    if (layoutBest > 0) return EvalResult(layoutBest.coerceAtMost(PREFIX), MatchKind.LAYOUT)

    var translitBest = 0
    for (tf in query.translits) {
        var s = scoreForm(foldedName, nameWords, tf)
        for (i in foldedAliases.indices) {
            val sa = scoreForm(foldedAliases[i], aliasWords[i], tf)
            if (sa > s) s = sa
        }
        if (s > translitBest) translitBest = s
    }
    for ((tn, tw) in nameTranslits) {
        val s = scoreForm(tn, tw, query.literal)
        if (s > translitBest) translitBest = s
    }
    if (translitBest > 0) return EvalResult(translitBest.coerceAtMost(WORD_PREFIX), MatchKind.TRANSLIT)

    if (query.literal.words.size == 1 && query.literal.text.length >= 4) {
        val qWord = query.literal.text
        if (matchesTypo(qWord, foldedName, nameWords) || foldedAliases.indices.any { i -> matchesTypo(qWord, foldedAliases[i], aliasWords[i]) }) {
            return EvalResult(SUBSEQUENCE, MatchKind.TYPO)
        }
    }
    return EvalResult.NONE
}

private fun matchesTypo(
    q: String,
    target: String,
    targetWords: List<String>,
): Boolean {
    val maxDist = if (q.length >= 7) 2 else 1
    if (boundedEditDistance(q, target, maxDist) <= maxDist) return true
    for (w in targetWords) {
        if (w.length >= 3 && boundedEditDistance(q, w, maxDist) <= maxDist) return true
    }
    return false
}

private fun boundedEditDistance(
    a: String,
    b: String,
    maxDist: Int,
): Int {
    if (abs(a.length - b.length) > maxDist) return maxDist + 1
    var prev = IntArray(b.length + 1) { it }
    var curr = IntArray(b.length + 1)
    for (i in 1..a.length) {
        curr[0] = i
        var rowMin = curr[0]
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            if (curr[j] < rowMin) rowMin = curr[j]
        }
        if (rowMin > maxDist) return maxDist + 1
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[b.length]
}

private fun scoreForm(
    n: String,
    nameWords: List<String>,
    query: QueryForm,
): Int {
    val q = query.text
    if (q.isEmpty()) return 0
    if (n == q) return EXACT
    if (n.startsWith(q)) return PREFIX
    val queryWords = query.words
    return when {
        queryWords.isNotEmpty() && queryWords.all { w -> nameWords.any { it.startsWith(w) } } -> WORD_PREFIX
        queryWords.size == 1 && q.length >= 2 && nameWords.size > 1 && initialsStart(nameWords, q) -> INITIALS
        q in n -> SUBSTRING
        queryWords.size == 1 && isSubsequence(q, n) -> SUBSEQUENCE
        else -> 0
    }
}

private fun initialsStart(
    nameWords: List<String>,
    q: String,
): Boolean {
    if (q.length > nameWords.size) return false
    for (i in q.indices) if (nameWords[i][0] != q[i]) return false
    return true
}

private fun isSubsequence(
    needle: String,
    hay: String,
): Boolean {
    var i = 0
    for (c in hay) if (i < needle.length && c == needle[i]) i++
    return i == needle.length
}

fun isStrongMatch(
    score: Int,
    query: String,
) = score >= INITIALS && '\n' !in query && words(query).size <= 2

fun isExactMatch(score: Int): Boolean = score >= EXACT

fun nonAppTakesEnter(
    topAppScore: Int,
    query: String,
    hitExact: Boolean,
): Boolean = !isStrongMatch(topAppScore, query) && hitExact

fun <T> rankMatches(
    items: List<T>,
    query: String,
    name: (T) -> String,
    boost: (T) -> Int = { 0 },
    alias: (T) -> String? = { null },
): List<Pair<T, Int>> = rankMatches(SearchCatalog(items, name) { listOfNotNull(alias(it)) }, query, boost)

fun <T> rankMatches(
    catalog: SearchCatalog<T>,
    query: String,
    boost: (T) -> Int = { 0 },
): List<Pair<T, Int>> {
    val q = Query(query)
    if (q.literal.text.isEmpty()) return emptyList()
    val hits = ArrayList<Ranked<T>>()
    for (entry in catalog.entries) {
        val res = evaluate(entry.foldedName, entry.nameWords, entry.foldedAliases, entry.aliasWords, entry.translits, q)
        if (res.score > 0) {
            hits += Ranked(entry.item, res.score, res.score + boost(entry.item).coerceIn(0, 99), res.kind.rank, entry.rawLength, entry.foldedName)
        }
    }
    hits.sortWith(compareByDescending<Ranked<T>> { it.order }.thenByDescending { it.kindRank }.thenBy { it.length }.thenBy { it.folded })
    return hits.map { it.item to it.score }
}

private class Ranked<T>(
    val item: T,
    val score: Int,
    val order: Int,
    val kindRank: Int,
    val length: Int,
    val folded: String,
)
