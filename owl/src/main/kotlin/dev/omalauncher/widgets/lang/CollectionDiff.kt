package dev.omalauncher.widgets.lang

enum class DiffKind {
    INITIAL,
    UNCHANGED,
    INCREMENTAL,
    REPLACE,
}

class KeyedListSnapshot(
    val items: List<Value>,
    val rawKeys: List<String>,
    val resolvedKeys: List<String>,
    internal val itemToRawKey: Map<Value, String>?,
)

class DiffResult(
    val kind: DiffKind,
    val snapshot: KeyedListSnapshot,
    val removedKeys: Set<String>,
)

object KeyedListDiffer {
    const val DEFAULT_MAX_INDEX_ENTRIES = 2048

    fun disambiguate(
        prefix: String,
        bases: List<String>,
    ): List<String> {
        val seen = HashSet<String>(bases.size * 2)
        return bases.map { b ->
            val base = "$prefix$b"
            var k = base
            var n = 0
            while (!seen.add(k)) k = base + "#" + ++n
            k
        }
    }

    fun update(
        prev: KeyedListSnapshot?,
        newItems: List<Value>,
        purity: WNode.KeyPurity,
        prefix: String,
        maxIndexEntries: Int = DEFAULT_MAX_INDEX_ENTRIES,
        evalKey: (index: Int, item: Value) -> String,
    ): DiffResult {
        if (prev == null) {
            val raw = List(newItems.size) { i -> evalKey(i, newItems[i]) }
            val resolved = disambiguate(prefix, raw)
            return DiffResult(
                DiffKind.INITIAL,
                snapshotOf(newItems, raw, resolved, purity, maxIndexEntries),
                emptySet(),
            )
        }
        if (newItems.isEmpty()) {
            if (prev.items.isEmpty()) return DiffResult(DiffKind.UNCHANGED, prev, emptySet())
            return DiffResult(
                DiffKind.REPLACE,
                KeyedListSnapshot(emptyList(), emptyList(), emptyList(), null),
                prev.resolvedKeys.toSet(),
            )
        }
        if (prev.items.isEmpty()) {
            val raw = List(newItems.size) { i -> evalKey(i, newItems[i]) }
            val resolved = disambiguate(prefix, raw)
            return DiffResult(
                DiffKind.REPLACE,
                snapshotOf(newItems, raw, resolved, purity, maxIndexEntries),
                emptySet(),
            )
        }
        if (purity != WNode.KeyPurity.GENERAL && prev.items == newItems) {
            return DiffResult(DiffKind.UNCHANGED, prev, emptySet())
        }
        if (prev.items.size > maxIndexEntries || newItems.size > maxIndexEntries) {
            return fullReplace(prev, newItems, purity, prefix, evalKey, maxIndexEntries)
        }

        val itemIndex = prev.itemToRawKey
        val newRaw =
            List(newItems.size) { i ->
                val item = newItems[i]
                when {
                    purity != WNode.KeyPurity.GENERAL && i < prev.items.size && prev.items[i] == item -> prev.rawKeys[i]
                    purity == WNode.KeyPurity.ITEM_ONLY && itemIndex != null -> itemIndex[item] ?: evalKey(i, item)
                    else -> evalKey(i, item)
                }
            }

        val prevByRaw = HashMap<String, MutableList<Int>>(prev.rawKeys.size * 2)
        for (j in prev.rawKeys.indices) {
            prevByRaw.getOrPut(prev.rawKeys[j]) { ArrayList(1) }.add(j)
        }

        val matchedPrev = IntArray(newItems.size) { -1 }
        var matchedCount = 0
        for (i in newItems.indices) {
            val candidates = prevByRaw[newRaw[i]] ?: continue
            if (candidates.isEmpty()) continue
            val item = newItems[i]
            var pick = -1
            if (candidates.size > 1) {
                for (c in candidates.indices) {
                    if (prev.items[candidates[c]] == item) {
                        pick = c
                        break
                    }
                }
            }
            val chosenIdx = if (pick >= 0) candidates.removeAt(pick) else candidates.removeAt(0)
            matchedPrev[i] = chosenIdx
            matchedCount++
        }

        val total = maxOf(prev.items.size, newItems.size)
        if (matchedCount * 2 < total) {
            val resolved = disambiguate(prefix, newRaw)
            val removed = removedSet(prev.resolvedKeys, resolved)
            return DiffResult(
                DiffKind.REPLACE,
                snapshotOf(newItems, newRaw, resolved, purity, maxIndexEntries),
                removed,
            )
        }

        val resolved = arrayOfNulls<String>(newItems.size)
        val seen = HashSet<String>(newItems.size * 2)
        for (i in newItems.indices) {
            val pIdx = matchedPrev[i]
            if (pIdx >= 0) {
                val prevKey = prev.resolvedKeys[pIdx]
                if (seen.add(prevKey)) {
                    resolved[i] = prevKey
                }
            }
        }
        for (i in newItems.indices) {
            if (resolved[i] != null) continue
            val base = "$prefix${newRaw[i]}"
            var k = base
            var n = 0
            while (!seen.add(k)) k = base + "#" + ++n
            resolved[i] = k
        }
        val resolvedList = resolved.map { it!! }
        val removed = removedSet(prev.resolvedKeys, resolvedList)
        return DiffResult(
            DiffKind.INCREMENTAL,
            snapshotOf(newItems, newRaw, resolvedList, purity, maxIndexEntries),
            removed,
        )
    }

    private fun fullReplace(
        prev: KeyedListSnapshot,
        newItems: List<Value>,
        purity: WNode.KeyPurity,
        prefix: String,
        evalKey: (index: Int, item: Value) -> String,
        maxIndexEntries: Int,
    ): DiffResult {
        val raw = List(newItems.size) { i -> evalKey(i, newItems[i]) }
        val resolved = disambiguate(prefix, raw)
        val removed = removedSet(prev.resolvedKeys, resolved)
        return DiffResult(
            DiffKind.REPLACE,
            snapshotOf(newItems, raw, resolved, purity, maxIndexEntries),
            removed,
        )
    }

    private fun removedSet(
        prevKeys: List<String>,
        newKeys: List<String>,
    ): Set<String> {
        if (prevKeys.isEmpty()) return emptySet()
        val kept = newKeys.toHashSet()
        val removed = HashSet<String>()
        for (k in prevKeys) if (k !in kept) removed += k
        return removed
    }

    private fun snapshotOf(
        items: List<Value>,
        rawKeys: List<String>,
        resolvedKeys: List<String>,
        purity: WNode.KeyPurity,
        maxIndexEntries: Int,
    ): KeyedListSnapshot {
        val itemMap =
            if (purity == WNode.KeyPurity.ITEM_ONLY && items.size <= maxIndexEntries) {
                HashMap<Value, String>(items.size * 2).apply {
                    for (i in items.indices) putIfAbsent(items[i], rawKeys[i])
                }
            } else {
                null
            }
        return KeyedListSnapshot(items, rawKeys, resolvedKeys, itemMap)
    }
}
