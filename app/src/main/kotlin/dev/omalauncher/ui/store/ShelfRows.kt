package dev.omalauncher.ui.store

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import dev.omalauncher.search.rankedSearchRows
import dev.omalauncher.widgets.lang.PreparedMatchQuery
import dev.omalauncher.widgets.lang.PreparedMatchText
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import java.lang.ref.WeakReference

internal const val ALL = "all"
internal const val NEW = "new"
internal const val FULL_SCREEN = "full screen"
internal const val OTHER = "other"
internal const val INSTALLED = "installed"

internal class ShelfRows<T>(
    allRows: () -> List<T>,
    private val entry: (T) -> CatalogEntry,
    private val key: (T) -> String,
    private val primary: (T) -> Boolean,
    private val apps: Boolean,
    private val hasFaces: Boolean,
    installedVersion: (T) -> String?,
    private val query: () -> String,
    private val tab: () -> String,
) {
    val all by derivedStateOf { allRows() }

    private data class Status(val keys: Set<String>, val installed: Int, val updates: Int)
    private val status by derivedStateOf {
        val keys = HashSet<String>()
        var updates = 0
        val rows = all
        for (row in rows) {
            val version = installedVersion(row) ?: continue
            keys += key(row)
            val e = entry(row)
            if (e.supported && Catalog.compareVersions(e.version, version) > 0) updates++
        }
        Status(keys, rows.count { key(it) in keys }, updates)
    }

    val installedKeys get() = status.keys
    val updates get() = status.updates

    private data class Counts(val primary: Int, val secondary: Int, val new: Int, val categories: List<Pair<String, Int>>)
    private val counts by derivedStateOf {
        var mainCount = 0
        var sideCount = 0
        var newCount = 0
        var other = 0
        val categories = HashMap<String, Int>()
        for (row in all) {
            val e = entry(row)
            if (e.new) newCount++
            if (primary(row)) {
                mainCount++
                val category = e.category
                if (category == null) other++
                else if (category != OTHER) categories[category] = (categories[category] ?: 0) + 1
            } else sideCount++
        }
        val known = { c: String -> Catalog.CATEGORIES.indexOf(c).takeIf { it >= 0 } ?: Int.MAX_VALUE }
        val tabs = categories.entries.sortedWith(compareBy({ -it.value }, { known(it.key) }, { it.key })).map { it.key to it.value } +
            if (other > 0) listOf(OTHER to other) else emptyList()
        Counts(mainCount, sideCount, newCount, tabs)
    }

    val tabs by derivedStateOf {
        val c = counts
        val installed = status.installed
        buildList {
            add(ALL to if (apps) c.primary - installed else c.primary)
            add(NEW to c.new)
            if (hasFaces) add(FULL_SCREEN to c.secondary)
            addAll(c.categories)
            add(INSTALLED to installed)
        }
    }

    private val searchTerms = ShelfSearchTerms()

    val shown by derivedStateOf {
        val q = query().trim()
        val tab = tab()
        val installed = if (tab == INSTALLED) installedKeys else emptySet()
        val catalog = all
        val rows = catalog.filter { row ->
            val e = entry(row)
            when (tab) {
                ALL -> primary(row) || q.isNotEmpty()
                NEW -> e.new
                INSTALLED -> key(row) in installed
                FULL_SCREEN -> !primary(row)
                OTHER -> primary(row) && e.category == null
                else -> primary(row) && e.category == tab
            }
        }
        when {
            q.isNotEmpty() -> {
                val matcher = PreparedMatchQuery(q)
                searchTerms.useCatalog(catalog)
                rankedSearchRows(rows) { searchTerms.rank(matcher, entry(it)) }
            }
            tab == NEW -> rows.sortedByDescending { entry(it).added }
            else -> rows
        }
    }

    val first by derivedStateOf { shown.firstOrNull() }
    val featuring by derivedStateOf { apps && tab() == ALL && query().trim().isEmpty() }
    val featured by derivedStateOf {
        if (!featuring) emptyList()
        else {
            val installed = installedKeys
            all.asSequence().filter { entry(it).supported && key(it) !in installed }.take(FEATURED).toList()
        }
    }
    val displayed by derivedStateOf {
        if (!featuring) shown
        else {
            val installed = installedKeys
            val excluded = featured.toSet()
            shown.filter { key(it) !in installed && it !in excluded }
        }
    }
}

internal fun searchRank(query: PreparedMatchQuery, e: CatalogEntry): Int =
    rankFields(e) { query.score(it) }

private fun rankFields(e: CatalogEntry, score: (String) -> Int): Int =
    maxOf(score(e.name) * 2, score(e.category.orEmpty()), score(e.author), score(e.description))

internal class ShelfSearchTerms(
    private val maxEntries: Int = 4096,
    private val maxChars: Int = 256 * 1024,
    private val maxText: Int = 1024,
) {
    private val terms = HashMap<String, PreparedMatchText>()
    private var catalog = WeakReference<Any>(null)
    var retainedChars = 0
        private set
    val retainedEntries get() = terms.size

    init {
        require(maxEntries >= 0 && maxChars >= 0 && maxText >= 0)
    }

    @Synchronized
    fun useCatalog(identity: Any) {
        if (catalog.get() === identity) return
        catalog = WeakReference(identity)
        terms.clear()
        retainedChars = 0
    }

    @Synchronized
    fun rank(query: PreparedMatchQuery, e: CatalogEntry): Int =
        rankFields(e) { text ->
            val existing = terms[text]
            if (existing != null) query.score(existing)
            else if (terms.size >= maxEntries || maxChars == 0 || text.length > maxText || text.length > maxChars - retainedChars) query.score(text)
            else {
                val term = PreparedMatchText(text)
                terms[text] = term
                retainedChars += text.length
                query.score(term)
            }
        }
}

private const val FEATURED = 5
