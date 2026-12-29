package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RuntimeReportsTest {
    @Test
    fun changingMessagesCannotGrowPastPublishedLimitOrRepeatRedactionUnnecessarily() {
        val reports = RuntimeReports()
        val emitted = mutableListOf<String>()
        var redactions = 0
        repeat(100_000) { n ->
            reports.report({ redactions++; "redacted:$n" }, emitted::add)
        }
        assertEquals(49, reports.active)
        assertEquals(49, emitted.size)
        assertEquals(49, redactions)
        assertEquals((0 until 49).map { "redacted:$it" }, emitted)
    }

    @Test
    fun retractionOnlyAppliesToActuallyPublishedErrorsAndAllowsNewReports() {
        val reports = RuntimeReports(2)
        val events = mutableListOf<String>()
        reports.report({ "a" }) { events += "+$it" }
        reports.report({ "a" }) { events += "+$it" }
        reports.report({ "b" }) { events += "+$it" }
        reports.report({ "overflow" }) { events += "+$it" }
        reports.retract({ "overflow" }) { events += "-$it" }
        reports.retract({ "a" }) { events += "-$it" }
        reports.report({ "overflow" }) { events += "+$it" }
        reports.retract({ "a" }) { events += "-$it" }
        assertEquals(listOf("+a", "+b", "-a", "+overflow"), events)
        assertEquals(2, reports.active)
    }

    @Test
    fun concurrentProducersUseOneBoundAndDoNotPublishDuplicates() {
        val reports = RuntimeReports(49)
        val emissions = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        try {
            val work = List(8) {
                pool.submit {
                    repeat(5000) { n -> reports.report({ "redacted:$n" }) { emissions.incrementAndGet() } }
                }
            }
            work.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(49, emissions.get())
            assertEquals(49, reports.active)
        } finally {
            pool.shutdownNow()
        }
        val events = mutableListOf<String>()
        repeat(49) { n -> reports.retract({ "redacted:$n" }, events::add) }
        assertEquals(49, events.size)
        assertEquals(0, reports.active)
    }

    @Test
    fun onlyRedactedValueIsRemembered() {
        val reports = RuntimeReports()
        val output = mutableListOf<String>()
        reports.report({ "secret=•••" }, output::add)
        reports.report({ "secret=•••" }, output::add)
        reports.retract({ "secret=•••" }) { output += "cleared:$it" }
        assertEquals(listOf("secret=•••", "cleared:secret=•••"), output)
        assertTrue(reports.active == 0)
    }
}
