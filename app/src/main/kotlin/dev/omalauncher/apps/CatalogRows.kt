package dev.omalauncher.apps

internal class ReplacedCatalogRows<T>(
    val rows: List<T>,
    val removed: List<T>,
)

internal fun <T, K> replaceCatalogRows(
    current: List<T>,
    replacing: Set<K>,
    incoming: List<T>,
    key: (T) -> K,
    order: Comparator<T>,
): ReplacedCatalogRows<T> {
    val retained = ArrayList<T>(current.size)
    val removed = ArrayList<T>()
    for (row in current) {
        if (key(row) in replacing) removed += row else retained += row
    }
    for (i in 1 until retained.size) {
        if (order.compare(retained[i - 1], retained[i]) > 0) {
            return ReplacedCatalogRows((retained + incoming).sortedWith(order), removed)
        }
    }
    if (incoming.isEmpty()) return ReplacedCatalogRows(retained, removed)
    val sorted = incoming.sortedWith(order)
    val rows = ArrayList<T>(retained.size + sorted.size)
    var left = 0
    var right = 0
    while (left < retained.size && right < sorted.size) {
        if (order.compare(retained[left], sorted[right]) <= 0) {
            rows += retained[left++]
        } else {
            rows += sorted[right++]
        }
    }
    while (left < retained.size) rows += retained[left++]
    while (right < sorted.size) rows += sorted[right++]
    return ReplacedCatalogRows(rows, removed)
}
