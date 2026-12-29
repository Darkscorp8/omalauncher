package dev.omalauncher.wayland

internal class DamageRegion {
    val rects = IntArray(CAPACITY * 4)
    var count = 0
        private set

    private var collapsed = false

    fun clear() {
        count = 0
        collapsed = false
    }

    fun reset(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        clear()
        add(left, top, right, bottom)
    }

    fun add(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        if (left >= right || top >= bottom) return
        var l = left
        var t = top
        var r = right
        var b = bottom
        var i = 0
        while (i < count) {
            val p = i * 4
            val overlaps = l < rects[p + 2] && t < rects[p + 3] && r > rects[p] && b > rects[p + 1]
            if (!collapsed && !overlaps) {
                i++
                continue
            }
            l = minOf(l, rects[p])
            t = minOf(t, rects[p + 1])
            r = maxOf(r, rects[p + 2])
            b = maxOf(b, rects[p + 3])
            count--
            rects.copyInto(rects, p, count * 4, count * 4 + 4)
            i = 0
        }
        if (count == CAPACITY) {
            collapsed = true
            for (j in 0 until count) {
                val p = j * 4
                l = minOf(l, rects[p])
                t = minOf(t, rects[p + 1])
                r = maxOf(r, rects[p + 2])
                b = maxOf(b, rects[p + 3])
            }
            count = 0
        }
        val p = count++ * 4
        rects[p] = l
        rects[p + 1] = t
        rects[p + 2] = r
        rects[p + 3] = b
    }

    fun add(other: DamageRegion) {
        for (i in 0 until other.count) {
            val p = i * 4
            add(other.rects[p], other.rects[p + 1], other.rects[p + 2], other.rects[p + 3])
        }
    }

    fun copyFrom(other: DamageRegion) {
        other.rects.copyInto(rects, endIndex = other.count * 4)
        count = other.count
        collapsed = other.collapsed
    }

    fun addScaled(
        source: DamageRegion,
        sourceWidth: Int,
        sourceHeight: Int,
        x: Int,
        y: Int,
        layerWidth: Int,
        layerHeight: Int,
        width: Int,
        height: Int,
    ) {
        if (layerWidth <= 0 || layerHeight <= 0 || sourceWidth <= 0 || sourceHeight <= 0) return
        val sx = (sourceWidth.toLong() shl 16) / layerWidth
        val sy = (sourceHeight.toLong() shl 16) / layerHeight
        fun mapped(
            edge: Int,
            step: Long,
            extent: Int,
            origin: Int,
            limit: Int,
        ): Int {
            val pixels =
                when {
                    edge <= 0 -> 0L
                    step == 0L -> extent.toLong()
                    else -> (((edge.toLong() shl 16) + step - 1) / step).coerceAtMost(extent.toLong())
                }
            return (origin.toLong() + pixels).coerceIn(0L, limit.toLong()).toInt()
        }
        for (i in 0 until source.count) {
            val p = i * 4
            add(
                mapped(source.rects[p], sx, layerWidth, x, width),
                mapped(source.rects[p + 1], sy, layerHeight, y, height),
                mapped(source.rects[p + 2], sx, layerWidth, x, width),
                mapped(source.rects[p + 3], sy, layerHeight, y, height),
            )
        }
    }

    companion object {
        const val CAPACITY = 8
    }
}
