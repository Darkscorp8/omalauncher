package dev.omalauncher.search

import dev.omalauncher.widgets.lang.PreparedMatchQuery

internal fun <T> rankedSearchRows(items: List<T>, tieBreak: Comparator<T>? = null, score: (T) -> Int): List<T> {
    val byScore = compareByDescending<Pair<T, Int>> { it.second }
    val order = if (tieBreak == null) byScore else byScore.thenComparator { a, b -> tieBreak.compare(a.first, b.first) }
    return items.mapNotNull { item ->
        val value = score(item)
        if (value > 0) item to value else null
    }.sortedWith(order).map { it.first }
}

internal data class IconSearchRows<T>(val rows: List<T>, val missingCount: Int)

internal fun <T> iconSearchRows(
    items: List<T>,
    query: String,
    filterMissing: Boolean,
    name: (T) -> String,
    sortLabel: (T) -> String,
    missing: (T) -> Boolean,
): IconSearchRows<T> {
    val matcher = query.takeIf { it.isNotEmpty() }?.let(::PreparedMatchQuery)
    var missingCount = 0
    val rows = items.mapNotNull { item ->
        val lacks = missing(item)
        if (lacks) missingCount++
        if (filterMissing && !lacks) return@mapNotNull null
        val score = matcher?.score(name(item)) ?: 0
        if (matcher != null && score <= 0) return@mapNotNull null
        IconSearchRow(item, lacks, score, sortLabel(item))
    }.sortedWith(compareByDescending<IconSearchRow<T>> { it.missing }.thenByDescending { it.score }.thenBy { it.label })
    return IconSearchRows(rows.map { it.item }, missingCount)
}

private data class IconSearchRow<T>(val item: T, val missing: Boolean, val score: Int, val label: String)

internal fun <T> packageSearchRows(
    items: List<T>,
    query: String,
    name: (T) -> String,
    description: (T) -> String,
    isAur: (T) -> Boolean,
    limit: Int,
): List<T> {
    val matcher = PreparedMatchQuery(query)
    return items.map { item ->
        val label = name(item)
        PackageSearchRow(item, matcher.score(label), matcher.score(description(item)), isAur(item), label)
    }.sortedWith(compareByDescending<PackageSearchRow<T>> { it.nameScore }.thenByDescending { it.descriptionScore }.thenBy { it.aur }.thenBy { it.name })
        .take(limit).map { it.item }
}

private data class PackageSearchRow<T>(val item: T, val nameScore: Int, val descriptionScore: Int, val aur: Boolean, val name: String)
