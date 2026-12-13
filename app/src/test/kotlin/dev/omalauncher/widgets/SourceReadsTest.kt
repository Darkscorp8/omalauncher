package dev.omalauncher.widgets

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceReadsTest {
    private val file = File("widget.owl")

    @Test fun oneReadServesTheClassificationAndTheCompile() {
        var reads = 0
        val sources = SourceReads(length = { 10 }, stamp = { 5 }, bytes = { reads++; "app".toByteArray() })
        assertEquals("app", String(sources.source(file).bytes))
        assertEquals("app", String(sources.source(file).bytes))
        assertEquals(1, reads)
    }

    @Test fun theStampIsTakenBeforeTheRead() {
        var content = "old"
        val stamps = ArrayDeque(listOf(10L, 20L))
        val sources = SourceReads(length = { 3 }, stamp = { stamps.removeFirst() }, bytes = { content.toByteArray().also { content = "new" } })
        val source = sources.source(file)
        assertEquals(10L, source.stamp)
        assertArrayEquals("old".toByteArray(), source.bytes)
    }

    @Test fun aFileLargerThanTheShareLimitIsReadEachTime() {
        var reads = 0
        val sources = SourceReads(length = { 2048 }, stamp = { 1 }, bytes = { reads++; ByteArray(2048) }, shareUpTo = 1024)
        sources.source(file)
        sources.source(file)
        assertEquals(2, reads)
    }

    @Test fun aFailedReadIsNotKeptSoTheNextUseTriesAgain() {
        var reads = 0
        val sources = SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; if (reads == 1) throw IOException("busy"); "ok".toByteArray() })
        runCatching { sources.source(file) }
        assertEquals("ok", String(sources.source(file).bytes))
        assertEquals(2, reads)
    }

    @Test fun anewPassReadsAgain() {
        var reads = 0
        val first = SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; "a".toByteArray() })
        first.source(file)
        SourceReads(length = { 3 }, stamp = { 1 }, bytes = { reads++; "a".toByteArray() }).source(file)
        assertEquals(2, reads)
    }
}
