package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenAppsTest {
    @Test fun hidingAndShowingSavesOnlyRealChanges() {
        val saves = ArrayList<Set<String>>()
        val hidden = HiddenApps(setOf("a/.Main")) { saves += it }
        hidden.hide("a/.Main")
        hidden.show("b/.Main")
        assertEquals(emptyList<Set<String>>(), saves)
        hidden.hide("b/.Main@10")
        hidden.show("a/.Main")
        assertEquals(listOf(setOf("a/.Main", "b/.Main@10"), setOf("b/.Main@10")), saves)
    }
}
