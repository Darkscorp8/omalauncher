package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class IconBudgetTest {
    @Test
    fun readsRefreshRecencyAndReplacementsOnlyCountTheNewSize() {
        val budget = IconBudget()
        budget.touch("a", 20)
        budget.touch("b", 30)
        budget.accessed("a")
        budget.accessed("missing")
        assertEquals(listOf("b"), budget.evictions(25, emptySet()))
        budget.touch("b", 10)
        budget.remove("missing")
        assertEquals(30L, budget.total)
        budget.clear()
        assertEquals(0L, budget.total)
    }

    @Test
    fun evictsTheOldestUnkeptIconsUntilTheTotalFits() {
        val budget = IconBudget()
        budget.touch("a", 40)
        budget.touch("b", 40)
        budget.touch("c", 40)
        assertEquals(listOf("a"), budget.evictions(limit = 100, keep = emptySet()))
        assertEquals(listOf("a", "b"), budget.evictions(limit = 40, keep = emptySet()))
    }

    @Test
    fun keptIconsStayEvenOverTheLimit() {
        val budget = IconBudget()
        budget.touch("pinned", 90)
        budget.touch("old", 90)
        budget.touch("new", 90)
        assertEquals(listOf("old", "new"), budget.evictions(limit = 100, keep = setOf("pinned")))
        assertEquals(emptyList<String>(), budget.evictions(limit = 1000, keep = emptySet()))
    }

    @Test
    fun aReloadedIconIsNewestAndCountsOnce() {
        val budget = IconBudget()
        budget.touch("a", 50)
        budget.touch("b", 50)
        budget.touch("a", 50)
        assertEquals(100, budget.total)
        assertEquals(listOf("b"), budget.evictions(limit = 50, keep = emptySet()))
    }

    @Test
    fun removedIconsNoLongerCount() {
        val budget = IconBudget()
        budget.touch("a", 70)
        budget.touch("b", 70)
        budget.remove("a")
        assertEquals(70, budget.total)
        assertEquals(emptyList<String>(), budget.evictions(limit = 70, keep = emptySet()))
    }
}
