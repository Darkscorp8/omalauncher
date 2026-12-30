package dev.omalauncher.ui.home

internal class CurlIndices(private val back: Boolean) {
    val triangles = ShortArray(MESH_COLUMNS * MESH_ROWS * 6)
    var count = 0
        private set
    private val foldColumns = IntArray(MESH_ROWS + 1)
    private var ready = false

    fun update(fold: IntArray): Boolean {
        if (ready && fold.contentEquals(foldColumns)) return false
        var at = 0
        for (row in 0 until MESH_ROWS) {
            val upper = fold[row]
            val lower = fold[row + 1]
            val from = if (back) maxOf(0, minOf(upper, lower) - 1) else 0
            val to = if (back) MESH_COLUMNS else maxOf(upper, lower)
            for (column in from until to) {
                val topLeft = row * (MESH_COLUMNS + 1) + column
                val bottomLeft = topLeft + MESH_COLUMNS + 1
                triangles[at++] = topLeft.toShort()
                triangles[at++] = bottomLeft.toShort()
                triangles[at++] = (topLeft + 1).toShort()
                triangles[at++] = (topLeft + 1).toShort()
                triangles[at++] = bottomLeft.toShort()
                triangles[at++] = (bottomLeft + 1).toShort()
            }
        }
        fold.copyInto(foldColumns)
        count = at
        ready = true
        return true
    }
}

internal class CurlMesh {
    val texture = FloatArray((MESH_COLUMNS + 1) * (MESH_ROWS + 1) * 2)
    val front = CurlIndices(back = false)
    val back by lazy { CurlIndices(back = true) }
    private var ready = false
    private var wideBits = 0
    private var highBits = 0

    fun updateTexture(wide: Float, high: Float): Boolean {
        if (ready && wide.toRawBits() == wideBits && high.toRawBits() == highBits) return false
        wideBits = wide.toRawBits()
        highBits = high.toRawBits()
        ready = true
        var k = 0
        for (row in 0..MESH_ROWS) for (column in 0..MESH_COLUMNS) {
            texture[k++] = column.toFloat() / MESH_COLUMNS * wide
            texture[k++] = row.toFloat() / MESH_ROWS * high
        }
        return true
    }
}
