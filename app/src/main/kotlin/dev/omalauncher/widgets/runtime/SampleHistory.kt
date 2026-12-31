package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Value

internal fun appendSampleHistory(items: List<Value>, value: Value, keep: Int): List<Value> {
    if (keep < 2 || items.size < keep || items.javaClass != ArrayList::class.java) return (items + value).takeLast(keep)
    val next = ArrayList<Value>(keep)
    for (i in items.size - keep + 1 until items.size) next.add(items[i])
    next.add(value)
    return next
}
