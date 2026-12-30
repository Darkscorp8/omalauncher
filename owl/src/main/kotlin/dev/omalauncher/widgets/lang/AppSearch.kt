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
    @Volatile internal var revision = 0L
        private set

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
        if (layouts.none { it.id == pair.id }) {
            layouts += pair
            revision++
        }
    }

    fun registerTranslit(rule: TranslitRule) {
        if (translits.none { it.id == rule.id }) {
            translits += rule
            revision++
        }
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

    private val latDigraphsByInitial = Array(26) { i -> latDigraphs.filter { it.first[0] == 'a' + i }.toTypedArray() }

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
            val c = s[i]
            val possible = if (c in 'a'..'z') latDigraphsByInitial[c - 'a'] else null
            if (possible != null) for ((digraph, cyr) in possible) {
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

private fun charBits(text: String): Long {
    var bits = 0L
    for (c in text) bits = bits or (1L shl ((c.code xor (c.code ushr 6)) and 63))
    return bits
}

private class QueryForm(
    val text: String,
    val words: List<String>,
    indexed: Boolean,
) {
    val rawBits = if (indexed) charBits(text) else 0L
    val requiredBits = if (!indexed || words.isEmpty() || words.singleOrNull() == text) rawBits else words.fold(0L) { bits, word -> bits or charBits(word) }
}

private class Query(
    raw: String,
    indexed: Boolean = false,
) {
    val literal = foldAccents(raw.trim()).let { QueryForm(it, split(it), indexed) }
    val layouts: List<QueryForm> =
        LocaleSearchRules.layoutVariants(raw.trim()).map { v ->
            val f = foldAccents(v)
            QueryForm(f, split(f), indexed)
        }
    val translits: List<QueryForm> =
        LocaleSearchRules.translitVariants(literal.text).map { v ->
            val f = foldAccents(v)
            QueryForm(f, split(f), indexed)
        }
}

class SearchCatalog<T> private constructor(
    private val rulesRevision: Long,
    internal val entries: List<Entry<T>>,
) {
    constructor(
        items: List<T>,
        name: (T) -> String,
        aliases: (T) -> List<String> = { emptyList() },
    ) : this(LocaleSearchRules.revision, prepare(items, name, aliases, reusable = false))

    internal data class Terms(val name: String, val aliases: List<String>)

    internal class Entry<T>(
        val item: T,
        val rawLength: Int,
        val terms: Terms?,
        val foldedName: String,
        val nameWords: List<String>,
        val foldedAliases: List<String>,
        val aliasWords: List<List<String>>,
        val translits: List<Pair<String, List<String>>>,
        val baseBits: Long,
        val translitBits: Long,
    ) {
        fun withItem(newItem: T): Entry<T> =
            if (item === newItem) this else Entry(newItem, rawLength, terms, foldedName, nameWords, foldedAliases, aliasWords, translits, baseBits, translitBits)
    }

    val hasCurrentRules get() = rulesRevision == LocaleSearchRules.revision

    fun refresh(
        items: List<T>,
        name: (T) -> String,
        aliases: (T) -> List<String>,
    ): SearchCatalog<T> {
        val revision = LocaleSearchRules.revision
        val comparableSize = entries.size.toLong() <= items.size.toLong() * 2 && items.size.toLong() <= entries.size.toLong() * 2
        val previous = if (rulesRevision == revision && comparableSize) {
            buildMap<Any, Entry<T>>(entries.size) {
                for (entry in this@SearchCatalog.entries) entry.terms?.let { put(if (it.aliases.isEmpty()) it.name else it, entry) }
            }
        } else emptyMap()
        return SearchCatalog(revision, prepare(items, name, aliases, reusable = true, previous = previous))
    }

    fun bestMatches(
        query: String,
        limit: Int,
        tieBreak: Comparator<T>? = null,
        include: (T) -> Boolean = { true },
    ): List<Pair<T, Int>> {
        require(limit >= 0)
        if (limit == 0 || entries.isEmpty()) return emptyList()
        val q = Query(query, indexed = true)
        if (q.literal.text.isEmpty()) return emptyList()
        val hits = ArrayList<Pair<T, Int>>(minOf(limit, entries.size))
        for (e in entries) {
            if (!include(e.item)) continue
            val score = evaluate(e.foldedName, e.nameWords, e.foldedAliases, e.aliasWords, e.translits, q, baseBits = e.baseBits, translitBits = e.translitBits).score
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

    companion object {
        fun <T> reusable(
            items: List<T>,
            name: (T) -> String,
            aliases: (T) -> List<String>,
        ): SearchCatalog<T> = SearchCatalog(LocaleSearchRules.revision, prepare(items, name, aliases, reusable = true))

        private fun <T> prepare(
            items: List<T>,
            name: (T) -> String,
            aliases: (T) -> List<String>,
            reusable: Boolean,
            previous: Map<Any, Entry<T>> = emptyMap(),
        ): List<Entry<T>> = items.map { item ->
            val rawName = name(item)
            val rawAliases = aliases(item)
            val old = if (previous.isEmpty()) null else previous[if (rawAliases.isEmpty()) rawName else Terms(rawName, rawAliases)]
            old?.withItem(item) ?: prepareEntry(item, rawName, rawAliases, reusable)
        }

        private fun <T> prepareEntry(item: T, rawName: String, rawAliases: List<String>, reusable: Boolean): Entry<T> {
            val fn = foldAccents(rawName)
            val fa = rawAliases.map { foldAccents(it) }.filter { it.isNotEmpty() }
            val tr = (listOf(fn) + fa)
                .flatMap { LocaleSearchRules.translitVariants(it) }
                .distinct()
                .map { it to split(it) }
            return Entry(
                item = item,
                rawLength = rawName.length,
                terms = if (reusable) Terms(rawName, rawAliases.toList()) else null,
                foldedName = fn,
                nameWords = split(fn),
                foldedAliases = fa,
                aliasWords = fa.map(::split),
                translits = tr,
                baseBits = fa.fold(charBits(fn)) { bits, alias -> bits or charBits(alias) },
                translitBits = tr.fold(0L) { bits, (text, _) -> bits or charBits(text) },
            )
        }
    }
}

fun matchScore(
    name: String,
    query: String,
    aliases: List<String> = emptyList(),
): Int {
    return scorePrepared(name, Query(query), aliases)
}

class PreparedMatchQuery(query: String) {
    private val prepared = Query(query)

    fun score(name: String, aliases: List<String> = emptyList()): Int = scorePrepared(name, prepared, aliases)

    fun score(text: PreparedMatchText): Int =
        if (prepared.literal.text.isEmpty()) 0 else evaluate(text.folded, text.words, emptyList(), emptyList(), null, prepared, text).score
}

class PreparedMatchText(text: String) {
    internal val folded = foldAccents(text)
    internal val words = split(folded)
    private val revision = LocaleSearchRules.revision
    private val prepared by lazy { LocaleSearchRules.translitVariants(folded).map { it to split(it) } }
    internal fun translits() = if (revision == LocaleSearchRules.revision) prepared else null
}

private fun scorePrepared(name: String, q: Query, aliases: List<String>): Int {
    if (q.literal.text.isEmpty()) return 0
    val fn = foldAccents(name)
    val nw = split(fn)
    val fa = aliases.map { foldAccents(it) }.filter { it.isNotEmpty() }
    val aw = fa.map(::split)
    return evaluate(fn, nw, fa, aw, null, q).score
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
    nameTranslits: List<Pair<String, List<String>>>?,
    query: Query,
    preparedText: PreparedMatchText? = null,
    baseBits: Long = -1L,
    translitBits: Long = -1L,
): EvalResult {
    if ((baseBits and query.literal.requiredBits) == query.literal.requiredBits) {
        var lit = scoreForm(foldedName, nameWords, query.literal)
        for (i in foldedAliases.indices) {
            val s = scoreForm(foldedAliases[i], aliasWords[i], query.literal)
            if (s > lit) lit = s
        }
        if (lit > 0) return EvalResult(lit, MatchKind.LITERAL)
    }

    var layoutBest = 0
    for (lf in query.layouts) {
        if ((baseBits and lf.requiredBits) != lf.requiredBits) continue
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
        if ((baseBits and tf.requiredBits) != tf.requiredBits) continue
        var s = scoreForm(foldedName, nameWords, tf)
        for (i in foldedAliases.indices) {
            val sa = scoreForm(foldedAliases[i], aliasWords[i], tf)
            if (sa > s) s = sa
        }
        if (s > translitBest) translitBest = s
    }
    if ((translitBits and query.literal.requiredBits) == query.literal.requiredBits) {
        val translits = nameTranslits ?: preparedText?.translits() ?: (listOf(foldedName) + foldedAliases)
            .flatMap { LocaleSearchRules.translitVariants(it) }.distinct().map { it to split(it) }
        for ((tn, tw) in translits) {
            val s = scoreForm(tn, tw, query.literal)
            if (s > translitBest) translitBest = s
        }
    }
    if (translitBest > 0) return EvalResult(translitBest.coerceAtMost(WORD_PREFIX), MatchKind.TRANSLIT)

    if (query.literal.words.size == 1 && query.literal.text.length >= 4) {
        val qWord = query.literal.text
        val maxDist = typoDistance(qWord)
        if (java.lang.Long.bitCount(query.literal.rawBits and baseBits.inv()) <= maxDist &&
            (matchesTypo(qWord, foldedName, nameWords) || foldedAliases.indices.any { i -> matchesTypo(qWord, foldedAliases[i], aliasWords[i]) })
        ) {
            return EvalResult(SUBSEQUENCE, MatchKind.TYPO)
        }
    }
    return EvalResult.NONE
}

private fun typoDistance(q: String) = if (q.length >= 7) 2 else 1

private fun matchesTypo(
    q: String,
    target: String,
    targetWords: List<String>,
): Boolean {
    val maxDist = typoDistance(q)
    if (withinEditDistance(q, target, maxDist)) return true
    for (w in targetWords) {
        if (w != target && w.length >= 3 && withinEditDistance(q, w, maxDist)) return true
    }
    return false
}

internal fun withinEditDistance(a: String, b: String, maxDist: Int): Boolean {
    require(maxDist in 0..2)
    return withinEditDistance(a, b, 0, 0, maxDist)
}

private fun withinEditDistance(a: String, b: String, startA: Int, startB: Int, remaining: Int): Boolean {
    if (abs((a.length - startA) - (b.length - startB)) > remaining) return false
    var i = startA
    var j = startB
    while (i < a.length && j < b.length && a[i] == b[j]) {
        i++
        j++
    }
    if (i == a.length || j == b.length) return a.length - i + b.length - j <= remaining
    if (remaining == 0) return false
    return withinEditDistance(a, b, i + 1, j + 1, remaining - 1) ||
        withinEditDistance(a, b, i + 1, j, remaining - 1) ||
        withinEditDistance(a, b, i, j + 1, remaining - 1)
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
): List<Pair<T, Int>> = rankProjected(catalog, query, boost) { it.item to it.score }

internal fun <T> rankItems(
    catalog: SearchCatalog<T>,
    query: String,
    boost: (T) -> Int,
): List<T> = rankProjected(catalog, query, boost) { it.item }

private inline fun <T, R> rankProjected(
    catalog: SearchCatalog<T>,
    query: String,
    boost: (T) -> Int,
    project: (Ranked<T>) -> R,
): List<R> {
    val q = Query(query, indexed = true)
    if (q.literal.text.isEmpty()) return emptyList()
    val hits = ArrayList<Ranked<T>>()
    for (entry in catalog.entries) {
        val res = evaluate(entry.foldedName, entry.nameWords, entry.foldedAliases, entry.aliasWords, entry.translits, q, baseBits = entry.baseBits, translitBits = entry.translitBits)
        if (res.score > 0) {
            hits += Ranked(entry.item, res.score, res.score + boost(entry.item).coerceIn(0, 99), res.kind.rank, entry.rawLength, entry.foldedName)
        }
    }
    hits.sortWith(rankedOrder())
    return hits.map(project)
}

fun <T> firstRankedMatch(
    catalog: SearchCatalog<T>,
    query: String,
    boost: (T) -> Int = { 0 },
): Pair<T, Int>? {
    val q = Query(query, indexed = true)
    if (q.literal.text.isEmpty()) return null
    var best: Ranked<T>? = null
    val comparator = rankedOrder<T>()
    for (entry in catalog.entries) {
        val res = evaluate(entry.foldedName, entry.nameWords, entry.foldedAliases, entry.aliasWords, entry.translits, q, baseBits = entry.baseBits, translitBits = entry.translitBits)
        if (res.score <= 0) continue
        val candidate = Ranked(entry.item, res.score, res.score + boost(entry.item).coerceIn(0, 99), res.kind.rank, entry.rawLength, entry.foldedName)
        if (best == null || comparator.compare(candidate, best) < 0) best = candidate
    }
    return best?.let { it.item to it.score }
}

private fun <T> rankedOrder(): Comparator<Ranked<T>> = Comparator { a, b ->
    val byOrder = b.order.compareTo(a.order)
    if (byOrder != 0) byOrder else {
        val byKind = b.kindRank.compareTo(a.kindRank)
        if (byKind != 0) byKind else {
            val byLength = a.length.compareTo(b.length)
            if (byLength != 0) byLength else a.folded.compareTo(b.folded)
        }
    }
}

private class Ranked<T>(
    val item: T,
    val score: Int,
    val order: Int,
    val kindRank: Int,
    val length: Int,
    val folded: String,
)
