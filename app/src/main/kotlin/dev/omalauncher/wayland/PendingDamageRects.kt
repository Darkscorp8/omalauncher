package dev.omalauncher.wayland

internal class DamageUploadRects(
    val flat: IntArray,
    val count: Int,
) {
    companion object {
        val EMPTY = DamageUploadRects(IntArray(0), 0)

        fun full(width: Int, height: Int) = DamageUploadRects(intArrayOf(0, 0, width, height), 1)
    }
}

internal class PendingDamageRects {
    private var rects = EMPTY
    private var used = 0

    fun add(x: Int, y: Int, width: Int, height: Int) {
        val end = Math.addExact(used, 4)
        if (end > rects.size) rects = rects.copyOf(maxOf(end, rects.size * 2))
        rects[used] = x
        rects[used + 1] = y
        rects[used + 2] = width
        rects[used + 3] = height
        used = end
    }

    fun clear() {
        used = 0
        if (rects.size > MAX_RETAINED_INTS) rects = EMPTY
    }

    fun uploadRects(
        scaled: PendingDamageRects,
        width: Int,
        height: Int,
        scale: Int,
    ): DamageUploadRects {
        val total = Math.addExact(used, scaled.used)
        if (total == 0) return DamageUploadRects.EMPTY
        val flat = IntArray(total)
        val end = scaled.clippedInto(flat, clippedInto(flat, 0, width, height, 1), width, height, scale)
        if (end == 0) return DamageUploadRects.EMPTY
        val owned = if (total > MAX_RETAINED_INTS && end <= total / 2) flat.copyOf(end) else flat
        return DamageUploadRects(owned, end / 4)
    }

    private fun clippedInto(
        flat: IntArray,
        start: Int,
        width: Int,
        height: Int,
        scale: Int,
    ): Int {
        var end = start
        var i = 0
        while (i < used) {
            val rx = rects[i].toLong() * scale
            val ry = rects[i + 1].toLong() * scale
            val x = rx.coerceIn(0, width.toLong())
            val y = ry.coerceIn(0, height.toLong())
            val right = (rx + rects[i + 2].toLong() * scale).coerceIn(x, width.toLong())
            val bottom = (ry + rects[i + 3].toLong() * scale).coerceIn(y, height.toLong())
            if (right > x && bottom > y) {
                flat[end] = x.toInt()
                flat[end + 1] = y.toInt()
                flat[end + 2] = (right - x).toInt()
                flat[end + 3] = (bottom - y).toInt()
                end += 4
            }
            i += 4
        }
        return end
    }

    private companion object {
        val EMPTY = IntArray(0)
        const val MAX_RETAINED_INTS = 4 * 64
    }
}
