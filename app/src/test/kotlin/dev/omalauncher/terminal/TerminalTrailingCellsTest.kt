package dev.omalauncher.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

private fun currentRow(cells: Cells, row: Int): String = buildString {
    for(x in 0 until cells.cols) {
        val i=cells.index(x,row)
        if(cells.flags[i] and Cells.SPACER == 0) cells.appendCellText(this,i)
    }
    while(isNotEmpty() && last().isWhitespace()) setLength(length-1)
}
internal fun currentScreen(cells:Cells):String = buildString {
    for(row in 0 until cells.rows) {
        if(row!=0) append('\n')
        append(currentRow(cells,row))
    }
    while(isNotEmpty() && last().isWhitespace()) setLength(length-1)
}
class TerminalTrailingCellsTest {
    private fun same(cells:Cells) {
        for (row in -1..cells.rows) {
            val a=runCatching { currentRow(cells,row) }
            val b=runCatching { cells.row(row) }
            assertEquals(a.getOrNull(),b.getOrNull())
            assertEquals(a.exceptionOrNull()?.javaClass,b.exceptionOrNull()?.javaClass)
            if (a.exceptionOrNull() is IllegalArgumentException) assertEquals(a.exceptionOrNull()?.message,b.exceptionOrNull()?.message)
        }
        val a=runCatching { currentScreen(cells) }
        val b=runCatching { cells.text() }
        assertEquals(a.getOrNull(),b.getOrNull())
        assertEquals(a.exceptionOrNull()?.javaClass,b.exceptionOrNull()?.javaClass)
        assertEquals(a.exceptionOrNull()?.message,b.exceptionOrNull()?.message)
    }
    @Test fun suffixAndMalformedOrder() {
        val tails=listOf(
            TestCell(),TestCell(32),TestCell(0,Cells.HAS_BG),TestCell(32,Cells.INVERSE),
            TestCell(123,Cells.SPACER),TestCell(-1,Cells.SPACER),
            TestCell(32,Cells.CLUSTER),TestCell(0,Cells.CLUSTER),
            TestCell(32,cluster=intArrayOf(32,0x3000)),TestCell(32,cluster=intArrayOf(32,65)),
            TestCell(0,cluster=intArrayOf()),TestCell(32,Cells.SPACER,cluster=intArrayOf(65,66)),
            TestCell(9),TestCell(0xa0),TestCell(0x3000),TestCell(0xd800),TestCell(0xdc00),
            TestCell(0x10ffff),TestCell(0x110000),TestCell(-1)
        )
        for(a in tails) for(b in tails) {
            same(textScreen(6,2,listOf(TestCell(65),a,b,TestCell(),TestCell(32),TestCell(66),a,b,TestCell(),TestCell(32),TestCell(),TestCell(0,Cells.SPACER))))
        }
    }

    @Test fun variedDensityAndMutableFrames() {
        val rng=Random(37705)
        val cp=intArrayOf(0,32,9,10,13,0xa0,0x3000,65,0x4e2d,0xd800,0xdc00,0x1f680)
        repeat(1600) { n ->
            val cols=rng.nextInt(1,161);val rows=rng.nextInt(1,16)
            val v=(0 until rows).flatMap {
                val fill=when(n%4){0->0;1->cols/8;2->cols;else->rng.nextInt(cols+1)}
                List(cols){i->
                    if(i>=fill) TestCell(if(rng.nextBoolean())0 else 32,if(rng.nextBoolean())0 else Cells.SPACER)
                    else TestCell(cp[rng.nextInt(cp.size)],if(rng.nextInt(6)==0)Cells.SPACER else 0)
                }
            }
            val cells=textScreen(cols,rows,v)
            same(cells)
            repeat(3) {
                val i=rng.nextInt(cols*rows)
                cells.codepoints[i]=cp[rng.nextInt(cp.size)]
                cells.flags[i]=0
                same(cells)
            }
        }
        same(textScreen(0,3,emptyList()))
        same(textScreen(0,0,emptyList()))
    }
}
