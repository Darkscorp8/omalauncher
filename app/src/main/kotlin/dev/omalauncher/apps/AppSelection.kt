package dev.omalauncher.apps

internal fun <T, K> familiarSelection(
    recent: Iterable<T>,
    catalog: () -> Sequence<T>,
    limit: Int,
    key: (T) -> K,
): List<T> = sequence { yieldAll(recent); yieldAll(catalog()) }.distinctBy(key).take(limit).toList()

internal class RecentSnapshotLookup<T>(private val key: (T) -> String) {
    private var previous: List<T>? = null
    private var index: Map<String, T>? = null
    private var lookedUp = 0

    fun last(rows: List<T>, id: String): T? {
        if (rows !== previous) {
            previous = rows
            index = null
            lookedUp = 0
        }
        index?.let { return it[id] }
        if (++lookedUp >= 16 && rows.size >= 8) {
            val built = rows.associateBy(key)
            index = built
            return built[id]
        }
        return rows.lastOrNull { key(it) == id }
    }
}
