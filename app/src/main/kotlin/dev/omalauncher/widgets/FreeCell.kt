package dev.omalauncher.widgets

internal fun findFreeCell(
    w: Int,
    h: Int,
    others: List<Cell>,
    cols: Int,
    rows: Int,
): Cell? {
    val lastX = cols - w
    val lastY = rows - h
    if (others.isEmpty()) return if (lastX >= 0 && lastY >= 0) Cell(0, 0, w, h) else null
    if (others.size >= 16 && lastX in 3..63 && lastY >= 3) {
        val valid = -1L ushr (63 - lastX)
        for (y in 0..lastY) {
            var blocked = 0L
            val bottom = y + h
            for (o in others) {
                if (y >= o.bottom || o.y >= bottom) continue
                val start = maxOf(0L, o.x.toLong() - w + 1)
                val end = minOf(lastX.toLong(), o.right.toLong() - 1)
                if (start > end) continue
                blocked = blocked or ((-1L shl start.toInt()) and (-1L ushr (63 - end.toInt())))
                if (blocked == valid) break
            }
            val available = valid and blocked.inv()
            if (available != 0L) return Cell(java.lang.Long.numberOfTrailingZeros(available), y, w, h)
        }
        return null
    }
    for (y in 0..lastY) {
        var x = 0
        val bottom = y + h
        while (x <= lastX) {
            val right = x + w
            var next = x
            for (o in others) {
                if (x < o.right && o.x < right && y < o.bottom && o.y < bottom) {
                    next = o.right
                    break
                }
            }
            if (next == x) return Cell(x, y, w, h)
            x = next
        }
    }
    return null
}
