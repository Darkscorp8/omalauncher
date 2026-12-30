package dev.omalauncher.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class RunRootDetailsTest {
    @Test fun rootLoadsDetailsAndSubagentDoesNotInvokeTheReader() {
        var reads = 0
        var data = listOf("prompt", "instructions", "log", "diff")
        fun load(): List<String> {
            reads++
            return data
        }
        assertEquals(data, rootRunDetails(null, { emptyList() }, ::load))
        repeat(100) {
            data = listOf("prompt $it", "instructions $it", "log $it", "diff $it")
            assertEquals(emptyList<String>(), rootRunDetails("child", { emptyList() }, ::load))
            assertEquals(emptyList<String>(), rootRunDetails("grandchild", { emptyList() }, ::load))
        }
        assertEquals(1, reads)
        assertEquals(data, rootRunDetails(null, { emptyList() }, ::load))
        assertEquals(2, reads)
    }
}
