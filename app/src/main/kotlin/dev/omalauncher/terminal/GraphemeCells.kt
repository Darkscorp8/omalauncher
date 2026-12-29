package dev.omalauncher.terminal

internal class GraphemeCells {
    private val kept = HashMap<Int, String>()
    private var capacity = 0
    private var origin = 0

    fun get(cell: Int): String? = if (kept.isEmpty()) null else kept[physical(cell)]

    private fun physical(cell: Int): Int = if (cell >= capacity - origin) cell - (capacity - origin) else cell + origin

    private fun logical(key: Int): Int = if (key >= origin) key - origin else key + (capacity - origin)

    fun take(
        cols: Int,
        rows: Int,
        all: Boolean,
        scrolled: Int,
        more: IntArray,
        used: Int,
        flags: IntArray,
        changes: BooleanArray,
    ) {
        val size = cols * rows
        if (all || size != capacity) {
            kept.clear()
            capacity = size
            origin = 0
        }
        if (scrolled != 0 && kept.isNotEmpty()) {
            val delta = scrolled * cols
            val oldStart = maxOf(0, delta)
            val oldEnd = if (delta < 0) size + delta else size
            if (size - (oldEnd - oldStart) < kept.size) {
                for (cell in 0 until oldStart) kept.remove(physical(cell))
                for (cell in oldEnd until size) kept.remove(physical(cell))
            } else {
                val it = kept.keys.iterator()
                while (it.hasNext()) {
                    val cell = logical(it.next())
                    if (cell < oldStart || cell >= oldEnd) it.remove()
                }
            }
            origin = if (kept.isEmpty()) 0 else if (delta >= 0) physical(delta) else physical(size + delta)
        }
        var i = 0
        while (i + 1 < used) {
            val cell = more[i]
            val count = more[i + 1]
            val key = physical(cell)
            val old = kept[key]
            if (old == null || !old.matchesCodepoints(more, i + 2, count)) {
                kept[key] = String(more, i + 2, count)
                changes[cell / cols] = true
            }
            i += 2 + count
        }
        if (kept.isNotEmpty()) {
            val it = kept.keys.iterator()
            while (it.hasNext()) if (flags[logical(it.next())] and Cells.CLUSTER == 0) it.remove()
        }
        if (kept.isEmpty()) origin = 0
    }

    private fun String.matchesCodepoints(codepoints: IntArray, start: Int, count: Int): Boolean {
        var at = 0
        for (i in start until start + count) {
            val cp = codepoints[i]
            if (cp in 0..0xffff) {
                if (at >= length || this[at++] != cp.toChar()) return false
            } else if (cp in 0x10000..0x10ffff) {
                if (at + 1 >= length || this[at] != Character.highSurrogate(cp) || this[at + 1] != Character.lowSurrogate(cp)) return false
                at += 2
            } else {
                return false
            }
        }
        return at == length
    }
}
