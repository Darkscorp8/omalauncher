package dev.omalauncher.jobs

enum class LineEditKind {
    SAME,
    ADDED,
    REMOVED,
}

data class LineEdit(
    val kind: LineEditKind,
    val text: String,
)

object LineDiff {
    const val MAX_COUNT_EDITS = 2000
    const val MAX_SHOWN_EDITS = 500

    fun counts(
        old: List<String>,
        new: List<String>,
    ): Pair<Int, Int>? {
        val distance = shortestEdit(old, new, MAX_COUNT_EDITS, trace = null) ?: return null
        return (new.size - old.size + distance) / 2 to (old.size - new.size + distance) / 2
    }

    fun script(
        old: List<String>,
        new: List<String>,
        maxEdits: Int = MAX_SHOWN_EDITS,
    ): List<LineEdit>? {
        val trace = ArrayList<IntArray>()
        shortestEdit(old, new, maxEdits, trace) ?: return null
        return backtrack(old, new, trace, searchBound(old.size, new.size, maxEdits))
    }

    private fun searchBound(
        n: Int,
        m: Int,
        limit: Int,
    ): Int = minOf(n + m, limit)

    private fun shortestEdit(
        a: List<String>,
        b: List<String>,
        limit: Int,
        trace: MutableList<IntArray>?,
    ): Int? {
        val n = a.size
        val m = b.size
        val bound = searchBound(n, m, limit)
        val offset = bound + 1
        val v = IntArray(2 * bound + 3)
        for (d in 0..bound) {
            trace?.add(v.copyOf())
            for (k in -d..d step 2) {
                var x =
                    if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) {
                        v[offset + k + 1]
                    } else {
                        v[offset + k - 1] + 1
                    }
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) {
                    x++
                    y++
                }
                v[offset + k] = x
                if (x >= n && y >= m) return d
            }
        }
        return null
    }

    private fun backtrack(
        a: List<String>,
        b: List<String>,
        trace: List<IntArray>,
        bound: Int,
    ): List<LineEdit> {
        val offset = bound + 1
        val edits = ArrayList<LineEdit>()
        var x = a.size
        var y = b.size
        for (d in trace.indices.reversed()) {
            val v = trace[d]
            val k = x - y
            val prevK = if (k == -d || (k != d && v[offset + k - 1] < v[offset + k + 1])) k + 1 else k - 1
            val prevX = v[offset + prevK]
            val prevY = prevX - prevK
            while (x > prevX && y > prevY) {
                x--
                y--
                edits += LineEdit(LineEditKind.SAME, a[x])
            }
            if (d > 0) {
                if (x == prevX) {
                    edits += LineEdit(LineEditKind.ADDED, b[prevY])
                } else {
                    edits += LineEdit(LineEditKind.REMOVED, a[prevX])
                }
                x = prevX
                y = prevY
            }
        }
        return edits.asReversed()
    }
}
