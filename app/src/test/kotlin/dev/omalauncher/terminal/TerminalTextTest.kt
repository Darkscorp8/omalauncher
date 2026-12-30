package dev.omalauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

internal data class TestCell(val cp: Int = 0, val flags: Int = 0, val cluster: IntArray? = null)

internal fun textScreen(cols: Int, rows: Int, values: List<TestCell>): Cells {
    val cells = Cells()
    val extra = ArrayList<Int>()
    values.forEachIndexed { i, c ->
        c.cluster?.let {
            extra += i
            extra += it.size
            for (cp in it) extra += cp
        }
    }
    cells.ensure(cols, rows, extra.size)
    values.forEachIndexed { i, c ->
        cells.codepoints[i] = c.cp
        cells.flags[i] = c.flags or if (c.cluster != null) Cells.CLUSTER else 0
    }
    extra.toIntArray().copyInto(cells.more)
    val info = IntArray(Vt.INFO_COUNT)
    info[Vt.INFO_COLS] = cols
    info[Vt.INFO_ROWS] = rows
    info[Vt.INFO_ALL] = 1
    info[Vt.INFO_MORE] = extra.size
    cells.take(info)
    return cells
}

internal fun oldRowText(cells: Cells, row: Int): String =
    buildString {
        for (x in 0 until cells.cols) {
            val i = cells.index(x, row)
            if (cells.flags[i] and Cells.SPACER != 0) continue
            append(cells.text(i).ifEmpty { " " })
        }
    }.trimEnd()

internal fun oldScreenText(cells: Cells): String = (0 until cells.rows).joinToString("\n") { oldRowText(cells, it) }.trimEnd()

private val oldUrl = Regex("""(?:https?|file)://[^\s<>"'`]+""")

internal fun oldUrlAt(cells: Cells, col: Int, row: Int): String? {
    if (row >= cells.rows) return null
    val text = StringBuilder()
    val colOf = ArrayList<Int>()
    for (x in 0 until cells.cols) {
        val i = cells.index(x, row)
        if (cells.flags[i] and Cells.SPACER != 0) continue
        val t = cells.text(i).ifEmpty { " " }
        for (ch in t) {
            text.append(ch)
            colOf += x
        }
    }
    for (m in oldUrl.findAll(text)) {
        val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '\'', '"')
        val first = colOf[m.range.first]
        val last = colOf[m.range.first + url.length - 1]
        if (col in first..last) return url
    }
    return null
}

class TerminalTextTest {
    @Test
    fun accessibleTextAndUrlsRetainExactUtf16ColumnsAndWhitespace() {
        val rand = Random(0x54455854)
        val cps = intArrayOf(0, 32, 65, 90, 9, 10, 0x00a0, 0x2007, 0x2028, 0x3000, 0x4e2d, 0x1f638, 0xd800, 0xdc00, 0x10ffff)
        val clusters = listOf(intArrayOf(101, 0x301), intArrayOf(0x1f468, 0x200d, 0x1f469, 0x200d, 0x1f467), intArrayOf(97, 0xfe0f), intArrayOf(32, 0x3000), intArrayOf(0x1f680, 0x200d, 0x1f600))
        repeat(2200) {
            val cols = rand.nextInt(1, 100)
            val rows = rand.nextInt(1, 12)
            val values = List(cols * rows) {
                val cp = cps[rand.nextInt(cps.size)]
                when (rand.nextInt(10)) {
                    0 -> TestCell(cp, Cells.SPACER)
                    1 -> TestCell(cp, Cells.CLUSTER)
                    2 -> clusters[rand.nextInt(clusters.size)].let { TestCell(it[0], cluster = it) }
                    else -> TestCell(cp)
                }
            }
            val cells = textScreen(cols, rows, values)
            for (row in 0 until rows) assertEquals(oldRowText(cells, row), cells.row(row))
            assertEquals(oldScreenText(cells), cells.text())
            repeat(5) {
                val row = rand.nextInt(rows)
                val col = rand.nextInt(cols)
                assertEquals(oldUrlAt(cells, col, row), cells.urlAt(col, row))
            }
        }
        for ((cols, rows) in listOf(0 to 0, 0 to 3, 4 to 0)) {
            val cells = textScreen(cols, rows, emptyList())
            assertEquals(oldScreenText(cells), cells.text())
            assertEquals(oldUrlAt(cells, 0, rows), cells.urlAt(0, rows))
        }
    }

    @Test
    fun urlRangesWithSpacersClustersPunctuationAndSupplementaryCharacters() {
        val prefixes = listOf(emptyList(), listOf(TestCell(0x1f600), TestCell(0x1f600, Cells.SPACER), TestCell(101, cluster = intArrayOf(101, 0x301)), TestCell(32)))
        for (prefix in prefixes) {
            val values = prefix + "go https://example.test/a), then file:///tmp/猫. http://example.test/🚀!".codePoints().toArray().map { TestCell(it) } + List(8) { TestCell() }
            val cells = textScreen(values.size, 1, values)
            for (col in -1..values.size + 1) assertEquals(oldUrlAt(cells, col, 0), cells.urlAt(col, 0))
            assertEquals("https://example.test/a", cells.urlAt(prefix.size + 3, 0))
            assertTrue(cells.text().contains("file:///tmp/猫."))
        }
    }

    @Test
    fun malformedSingleCodepointRetainsOriginalFailure() {
        for (cp in listOf(-1, Int.MIN_VALUE, 0x110000, Int.MAX_VALUE)) {
            val cells = textScreen(1, 1, listOf(TestCell(cp)))
            val old = runCatching { oldRowText(cells, 0) }.exceptionOrNull()
            val actual = runCatching { cells.row(0) }.exceptionOrNull()
            assertEquals(old?.javaClass, actual?.javaClass)
            assertEquals(old?.message, actual?.message)
            assertTrue(actual is IllegalArgumentException)
        }
    }
}
