package dev.omalauncher.apps

import org.junit.Assert.*
import org.junit.Test

class IconWorkQueueTest {
    @Test
    fun demandOvertakesPrefetchAndUsesReservedCapacity() {
        val queue = IconWorkQueue<String>()
        repeat(8) { queue.offer("p$it", "p$it", false) }
        val p0 = queue.take()!!
        val p1 = queue.take()!!
        assertEquals("p0", p0.key)
        assertEquals("p1", p1.key)
        assertNull(queue.take())
        assertTrue(queue.promote("p7"))
        queue.offer("now", "now", true)
        assertEquals("now", queue.take()!!.key)
        assertEquals("p7", queue.take()!!.key)
        assertNull(queue.take())
        assertTrue(queue.rendered(p0))
        assertNull(queue.take())
    }

    @Test
    fun duplicateReadsShareWorkUntilBatchLands() {
        val queue = IconWorkQueue<String>()
        queue.offer("item", "original", false)
        queue.offer("item", "duplicate", true)
        val work = queue.take()!!
        assertTrue(work.demand)
        assertEquals("original", work.value)
        assertTrue(queue.rendered(work))
        assertTrue(queue.promote("item"))
        queue.offer("item", "third", true)
        assertNull(queue.take())
        assertTrue(queue.publish(work))
        queue.offer("item", "new", true)
        assertEquals("new", queue.take()!!.value)
    }

    @Test
    fun oldRunningAndLandedTicketsCannotPublishIntoNewListing() {
        val queue = IconWorkQueue<String>(slots = 1, prefetchSlots = 1)
        queue.offer("x", "old", true)
        val old = queue.take()!!
        assertEquals(setOf("x"), queue.invalidate())
        queue.offer("x", "new", true)
        assertNull(queue.take())
        assertFalse(queue.rendered(old))
        assertFalse(queue.publish(old))
        val fresh = queue.take()!!
        assertEquals("new", fresh.value)
        assertTrue(queue.rendered(fresh))
        assertEquals(setOf("x"), queue.invalidate(setOf("x")))
        queue.offer("x", "third", true)
        assertFalse(queue.publish(fresh))
        assertEquals("third", queue.take()!!.value)
    }

    @Test
    fun prefetchHasBoundAcrossSuccessiveListingsAndMemoryPressure() {
        val queue = IconWorkQueue<String>(maxPrefetch = 5)
        repeat(100) { queue.offer("p$it", "p$it", false) }
        queue.offer("wanted", "wanted", true)
        val wanted = queue.take()!!
        assertEquals("wanted", wanted.key)
        assertTrue(queue.promote("p4"))
        val promoted = queue.take()!!
        assertEquals("p4", promoted.key)
        queue.cancelPrefetch()
        assertTrue(queue.isCurrent(wanted))
        assertTrue(queue.isCurrent(promoted))
        assertNull(queue.take())
        assertTrue(queue.rendered(wanted))
        assertTrue(queue.publish(wanted))
        assertTrue(queue.rendered(promoted))
        assertTrue(queue.publish(promoted))
        assertTrue(queue.offer("later", "later", false))
    }

    @Test
    fun largeCatalogPrefetchNeverQueuesAllIcons() {
        val queue = IconWorkQueue<String>()
        val budget = IconBudget()
        val bytes = 156L * 156 * 5
        val cap = 24L * 1024 * 1024
        repeat(480) { queue.offer("app$it", "app$it", false) }
        var decoded = 0
        while (true) {
            val next = queue.take() ?: break
            assertTrue(queue.rendered(next))
            assertTrue(queue.publish(next))
            decoded++
            budget.touch(next.key, bytes)
        }
        assertEquals(48, decoded)
        assertTrue(budget.total < cap)
        assertTrue(budget.evictions(cap, emptySet()).isEmpty())
    }

    @Test
    fun scrollingPrioritizesRecentReadsWithoutStarvingOldest() {
        val queue = IconWorkQueue<String>()
        repeat(20) { queue.offer("d$it", "d$it", true) }
        assertTrue(queue.promote("d1"))
        repeat(7) { i ->
            val ticket = queue.take()!!
            if (i == 0) assertEquals("d1", ticket.key)
            assertTrue(queue.rendered(ticket))
            assertTrue(queue.publish(ticket))
        }
        assertEquals("d0", queue.take()!!.key)
    }

    @Test
    fun onlyTheAffectedProfileAndShortcutTicketIsInvalidated() {
        val queue = IconWorkQueue<String>()
        queue.offer("pkg/.Act", "personal", true)
        queue.offer("pkg/.Act@10", "work", true)
        queue.offer("pkg/#10#meeting", "shortcut", true)
        val taken = List(3) { queue.take()!! }.associateBy { it.value }
        val personal = taken.getValue("personal")
        val work = taken.getValue("work")
        val shortcut = taken.getValue("shortcut")
        assertEquals(setOf("pkg/.Act@10", "pkg/#10#meeting"), queue.invalidate(setOf(work.key, shortcut.key)))
        assertTrue(queue.rendered(personal))
        assertFalse(queue.rendered(work))
        assertFalse(queue.rendered(shortcut))
        assertTrue(queue.publish(personal))
    }
}
