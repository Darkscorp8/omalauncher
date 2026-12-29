package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ArchiveEligibilityTest {
    private fun subject(
        name: String,
        personal: Boolean = true,
        system: Boolean = false,
        archived: Boolean = false,
    ) = ArchiveSubject(name, personal, system, archived)

    private data class Row(val activity: String, val subject: ArchiveSubject, val archivable: Boolean = false)

    private fun ArchiveEligibility.update(
        rows: MutableList<Row>,
        supported: Boolean = true,
        packageName: String? = null,
    ) = updateRows(rows, supported, packageName, Row::subject, Row::archivable) { row, allowed -> row.copy(archivable = allowed) }

    @Test
    fun publishesBaseRowsBeforeAnyArchiveReadAndDeduplicatesActivities() {
        val state = ArchiveEligibility()
        val rows = mutableListOf(Row("first", subject("app")), Row("second", subject("app")), Row("system", subject("other", system = true)))
        val base = rows.toList()
        val plan = state.plan(rows.map(Row::subject), true)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = mutableListOf<String>()
        val query = FutureTask {
            plan.read { name ->
                calls += name
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                true
            }
        }
        val worker = thread(isDaemon = true) { query.run() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("first", "second", "system"), rows.map(Row::activity))
            assertEquals(base, rows)
            assertEquals(listOf("app"), calls)
            release.countDown()
            assertTrue(state.complete(plan, query.get(5, TimeUnit.SECONDS)))
            state.update(rows)
            assertEquals(listOf(true, true, false), rows.map(Row::archivable))
            assertSame(base[2], rows[2])
            assertTrue(state.plan(rows.map(Row::subject), true).packages.isEmpty())
        } finally {
            release.countDown()
            worker.join(5000)
        }
    }

    @Test
    fun noArchiveQueriesOrActionsOnOlderApiOrNonPersonalSystemArchivedRows() {
        val state = ArchiveEligibility()
        val own = subject("own")
        val away = subject("own", personal = false)
        val sys = subject("own", system = true)
        val already = subject("own", archived = true)
        val rows = listOf(own, away, sys, already)
        assertTrue(state.plan(rows, false).packages.isEmpty())
        assertFalse(state.allowed(own, false))
        val plan = state.plan(rows, true)
        assertEquals(setOf("own"), plan.packages)
        assertTrue(state.complete(plan, mapOf("own" to true)))
        assertTrue(state.allowed(own, true))
        assertFalse(state.allowed(away, true))
        assertFalse(state.allowed(sys, true))
        assertFalse(state.allowed(already, true))
        assertFalse(state.allowed(own, false))
    }

    @Test
    fun packageCallbackWithdrawsOldActionBeforeFreshMetadataAndRejectsInFlightResults() {
        val state = ArchiveEligibility()
        val app = subject("app")
        val old = state.plan(listOf(app), true)
        assertTrue(state.complete(old, mapOf("app" to true)))
        val rows = mutableListOf(Row("activity", app, archivable = true))
        val inFlight = state.plan(listOf(app), true)
        state.packageChanged("app")
        state.update(rows, packageName = "app")
        assertFalse(rows.single().archivable)
        assertFalse(state.complete(inFlight, emptyMap()))
        assertTrue(state.plan(listOf(app), true).packages.isEmpty())
        state.listedPartial(setOf("app"), pending = setOf("app"))
        assertTrue(state.plan(listOf(app), true).packages.isEmpty())
        state.listedPartial(setOf("app"), pending = emptySet())
        val fresh = state.plan(listOf(app), true)
        assertEquals(setOf("app"), fresh.packages)
        assertTrue(state.complete(fresh, mapOf("app" to true)))
        state.update(rows)
        assertTrue(rows.single().archivable)
    }

    @Test
    fun packageReadFailureKeepsItBlockedAndLeavesOtherEligibilityKnown() {
        val state = ArchiveEligibility()
        val one = subject("one")
        val two = subject("two")
        val initial = state.plan(listOf(one, two), true)
        assertTrue(state.complete(initial, mapOf("one" to true, "two" to true)))
        state.packageChanged("one")
        state.listing(full = false)
        state.listedPartial(setOf("two"), pending = emptySet())
        assertFalse(state.allowed(one, true))
        assertTrue(state.allowed(two, true))
        assertTrue(state.plan(listOf(one, two), true).packages.isEmpty())
        state.listedPartial(setOf("one"), emptySet())
        assertEquals(setOf("one"), state.plan(listOf(one, two), true).packages)
    }

    @Test
    fun fullRefreshPreservesPendingBlockAndRechecksOtherPackages() {
        val state = ArchiveEligibility()
        val one = subject("one")
        val two = subject("two")
        val initial = state.plan(listOf(one, two), true)
        assertTrue(state.complete(initial, mapOf("one" to true, "two" to true)))
        state.packageChanged("one")
        state.listing(full = true)
        state.listedFull(pending = setOf("one"))
        assertFalse(state.allowed(one, true))
        assertFalse(state.allowed(two, true))
        assertEquals(setOf("two"), state.plan(listOf(one, two), true).packages)
        state.listing(full = true)
        state.listedFull(pending = emptySet())
        assertEquals(setOf("one", "two"), state.plan(listOf(one, two), true).packages)
    }

    @Test
    fun olderGenerationCannotResurrectAfterRapidRefreshOrProfileTransition() {
        val state = ArchiveEligibility()
        val old = state.plan(listOf(subject("same")), true)
        state.listing(full = true)
        val fresh = state.plan(listOf(subject("same", personal = false)), true)
        assertFalse(state.complete(old, mapOf("same" to true)))
        assertTrue(state.complete(fresh, emptyMap()))
        assertFalse(state.complete(fresh, emptyMap()))
        assertFalse(state.allowed(subject("same"), true))
        assertFalse(state.allowed(subject("same", personal = false), true))
    }

    @Test
    fun installationArchiveSystemAndRemovalTransitionsCannotReuseOldPositive() {
        val state = ArchiveEligibility()
        val app = subject("app")
        val initial = state.plan(listOf(app), true)
        assertTrue(state.complete(initial, mapOf("app" to true)))
        for (changed in listOf(subject("app", archived = true), subject("app", system = true))) {
            state.packageChanged("app")
            state.listing(full = false)
            state.listedPartial(setOf("app"), emptySet())
            assertTrue(state.plan(listOf(changed), true).packages.isEmpty())
            assertFalse(state.allowed(changed, true))
        }
        state.packageChanged("app")
        state.listedPartial(setOf("app"), emptySet())
        assertTrue(state.plan(emptyList(), true).packages.isEmpty())
        assertFalse(state.allowed(app, true))
        state.packageChanged("app")
        state.listedPartial(setOf("app"), emptySet())
        val installed = state.plan(listOf(app), true)
        assertEquals(setOf("app"), installed.packages)
        assertTrue(state.complete(installed, mapOf("app" to true)))
        assertTrue(state.allowed(app, true))
    }

    @Test
    fun failedBinderReadIsFalseAndCancellationIsNotAResult() {
        val state = ArchiveEligibility()
        val app = subject("app")
        val plan = state.plan(listOf(app), true)
        assertThrows(CancellationException::class.java) { plan.read { throw CancellationException() } }
        assertThrows(CancellationException::class.java) { plan.read({ throw CancellationException() }) { true } }
        assertFalse(state.complete(plan, emptyMap()))
        assertTrue(state.complete(plan, plan.read { error("binder failed") }))
        assertFalse(state.allowed(app, true))
        state.listing(full = true)
        assertEquals(setOf("app"), state.plan(listOf(app), true).packages)
    }
    @Test
    fun interactivePermitSurvivesUnrelatedEnrichmentButNotPackageOrFullRefresh() {
        val state = ArchiveEligibility()
        val app = subject("app")
        val other = subject("other")
        val initial = state.plan(listOf(app), true)
        assertTrue(state.complete(initial, mapOf("app" to true)))
        val permit = requireNotNull(state.permit(app, true))
        state.listing(full = false)
        val plan = state.plan(listOf(app, other), true)
        assertTrue(state.complete(plan, mapOf("other" to true)))
        assertTrue(state.current(permit, app, true))
        assertFalse(state.current(permit, other, true))
        state.packageChanged("app")
        state.listedPartial(setOf("app"), emptySet())
        val refreshed = state.plan(listOf(app, other), true)
        assertTrue(state.complete(refreshed, mapOf("app" to true)))
        assertFalse(state.current(permit, app, true))
        assertFalse(state.withdraw(permit))
        val fresh = requireNotNull(state.permit(app, true))
        state.listing(full = true)
        assertFalse(state.current(fresh, app, true))
    }

    @Test
    fun freshInteractiveRefusalWithdrawsOnlyExactPackageAnswer() {
        val state = ArchiveEligibility()
        val app = subject("app")
        val other = subject("other")
        val initial = state.plan(listOf(app, other), true)
        assertTrue(state.complete(initial, mapOf("app" to true, "other" to true)))
        val permit = requireNotNull(state.permit(app, true))
        assertTrue(state.withdraw(permit))
        assertFalse(state.current(permit, app, true))
        assertFalse(state.allowed(app, true))
        assertTrue(state.allowed(other, true))
    }
}
