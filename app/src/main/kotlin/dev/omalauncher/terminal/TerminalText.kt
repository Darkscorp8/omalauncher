package dev.omalauncher.terminal

private val terminalUrl = Regex("""(?:https?|file)://[^\s<>"'`]+""")

internal fun Cells.urlAt(col: Int, row: Int): String? {
    if (row >= rows) return null
    val text = StringBuilder()
    val ends = IntArray(cols)
    for (x in 0 until cols) {
        val i = index(x, row)
        if (flags[i] and Cells.SPACER == 0) appendCellText(text, i)
        ends[x] = text.length
    }
    for (m in terminalUrl.findAll(text)) {
        val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '\'', '"')
        val first = columnOf(ends, m.range.first)
        val last = columnOf(ends, m.range.first + url.length - 1)
        if (col in first..last) return url
    }
    return null
}

private fun columnOf(ends: IntArray, at: Int): Int {
    var low = 0
    var high = ends.size
    while (low < high) {
        val mid = low + (high - low) / 2
        if (ends[mid] <= at) low = mid + 1 else high = mid
    }
    return low
}
