package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class ResourceLedgerTest {
    private var now = 0L
    private val ledger = ResourceLedger { now }

    private fun sec(n: Int) = n * 1_000_000_000L

    @Test fun countsReturnToBaselineAfterRelease() {
        val owner = ledger.owner("a")
        val leases = List(3) { ledger.open(ResourceKind.SOURCE, owner) }
        assertEquals(3, ledger.snapshot().open[ResourceKind.SOURCE])
        leases.forEach { it.close() }
        leases.first().close()
        val s = ledger.snapshot()
        assertEquals(0, s.open[ResourceKind.SOURCE])
        assertEquals(3L, s.acquired)
        assertEquals(3L, s.released)
        assertEquals(emptyMap<Owner, Int>(), s.owners)
    }

    @Test fun aLeaseThatThrowsStillReleases() {
        val owner = ledger.owner("a")
        val failed = runCatching { ledger.open(ResourceKind.TERMINAL, owner).use { error("boom") } }
        assertTrue(failed.isFailure)
        assertEquals(0, ledger.snapshot().open[ResourceKind.TERMINAL])
    }

    @Test fun aStaleReleaseCannotCloseAnotherGeneration() {
        val first = ledger.owner("widget")
        val second = ledger.owner("widget")
        val old = ledger.open(ResourceKind.SOURCE, first)
        val current = ledger.open(ResourceKind.SOURCE, second)
        ledger.retire(first)
        old.close()
        old.close()
        val s = ledger.snapshot()
        assertEquals(1, s.open[ResourceKind.SOURCE])
        assertEquals(mapOf(second to 1), s.owners)
        assertEquals(0, s.overdueCount)
        current.close()
        assertEquals(0, ledger.snapshot().open[ResourceKind.SOURCE])
    }

    @Test fun aRetiredResourceIsOverdueOnlyAfterItsGrace() {
        val owner = ledger.owner("clock")
        ledger.open(ResourceKind.SOURCE, owner)
        ledger.retire(owner)
        now += ResourceKind.SOURCE.grace.inWholeNanoseconds
        assertEquals(0, ledger.snapshot().overdueCount)
        now += 1
        val s = ledger.snapshot()
        assertEquals(1, s.overdueCount)
        assertEquals(Overdue(ResourceKind.SOURCE, owner, ResourceKind.SOURCE.grace.inWholeNanoseconds + 1), s.overdue.single())
    }

    @Test fun aDeliberatelyLeakedResourceNamesItsOwner() {
        val leaking = ledger.owner("leaking-widget")
        val clean = ledger.owner("clean-widget")
        ledger.open(ResourceKind.TERMINAL, leaking)
        ledger.open(ResourceKind.SOURCE, clean).also { it.close() }
        ledger.retire(leaking)
        ledger.retire(clean)
        now += sec(60)
        val s = ledger.snapshot()
        assertEquals(1, s.overdueCount)
        assertEquals(leaking, s.overdue.single().owner)
        assertEquals(ResourceKind.TERMINAL, s.overdue.single().kind)
    }

    @Test fun anOwnerThatIsStillRunningIsNotOverdue() {
        val owner = ledger.owner("live")
        ledger.open(ResourceKind.SOURCE, owner)
        now += sec(600)
        assertEquals(0, ledger.snapshot().overdueCount)
    }

    @Test fun aReplacedOwnerLeavesOnlyItsOwnRecordsBehind() {
        val old = ledger.owner("w")
        val oldSource = ledger.open(ResourceKind.SOURCE, old)
        ledger.retire(old)
        val new = ledger.owner("w")
        ledger.open(ResourceKind.SOURCE, new)
        now += sec(60)
        val s = ledger.snapshot()
        assertEquals(listOf(old), s.overdue.map { it.owner })
        oldSource.close()
        assertEquals(0, ledger.snapshot().overdueCount)
    }

    @Test fun transferMovesTheAttributionToTheNewOwner() {
        val from = ledger.owner("from")
        val to = ledger.owner("to")
        val lease = ledger.open(ResourceKind.TERMINAL, from)
        lease.transfer(to)
        ledger.retire(from)
        now += sec(60)
        assertEquals(0, ledger.snapshot().overdueCount)
        ledger.retire(to)
        now += sec(60)
        assertEquals(listOf(to), ledger.snapshot().overdue.map { it.owner })
        lease.close()
        assertEquals(0, ledger.snapshot().open[ResourceKind.TERMINAL])
    }

    @Test fun aSharedProducerStaysOpenWhileAnyBorrowerClaimsIt() {
        val producer = ledger.open(ResourceKind.STREAM_PROCESS, Owner.SHARED)
        producer.claimants(2)
        producer.claimants(1)
        now += sec(60)
        assertEquals(0, ledger.snapshot().overdueCount)
        assertEquals(listOf(Producer(ResourceKind.STREAM_PROCESS, Owner.SHARED, 1)), ledger.snapshot().shared)
        producer.claimants(0)
        now += ResourceKind.STREAM_PROCESS.grace.inWholeNanoseconds + 1
        assertEquals(1, ledger.snapshot().overdueCount)
        producer.claimants(1)
        assertEquals(0, ledger.snapshot().overdueCount)
        producer.close()
        assertEquals(0, ledger.snapshot().open[ResourceKind.STREAM_PROCESS])
    }

    @Test fun aRetiredOwnerOpensNoLease() {
        val owner = ledger.owner("stopped")
        ledger.retire(owner)
        assertThrows(RetiredOwnerException::class.java) { ledger.open(ResourceKind.SOURCE, owner) }
        val s = ledger.snapshot()
        assertEquals(0, s.open[ResourceKind.SOURCE])
        assertEquals(0L, s.acquired)
        assertEquals(0, s.overdueCount)
    }

    @Test fun anOldGenerationOpensNothingAndItsReplacementStillOpens() {
        val old = ledger.owner("w")
        val replacement = ledger.owner("w")
        ledger.retire(old)
        assertThrows(RetiredOwnerException::class.java) { ledger.open(ResourceKind.SOURCE, old) }
        val current = ledger.open(ResourceKind.SOURCE, replacement)
        assertEquals(mapOf(replacement to 1), ledger.snapshot().owners)
        assertEquals(1L, ledger.snapshot().acquired)
        current.close()
    }

    @Test fun retiringAReplacementRefusesTheOlderGenerationToo() {
        val old = ledger.owner("w")
        val replacement = ledger.owner("w")
        ledger.retire(replacement)
        ledger.retire(old)
        assertThrows(RetiredOwnerException::class.java) { ledger.open(ResourceKind.SOURCE, old) }
        assertThrows(RetiredOwnerException::class.java) { ledger.open(ResourceKind.SOURCE, replacement) }
        assertEquals(0L, ledger.snapshot().acquired)
    }

    @Test fun aRetiredOwnerLeavesAnotherSessionAndTheSharedProducerOpen() {
        val shared = ledger.open(ResourceKind.STREAM_PROCESS, Owner.SHARED)
        shared.claimants(2)
        val stopped = ledger.owner("widget")
        val widgetSource = ledger.open(ResourceKind.SOURCE, stopped)
        val session = ledger.owner("terminal-session")
        val terminal = ledger.open(ResourceKind.TERMINAL, session)
        ledger.retire(stopped)
        now += sec(60)
        val s = ledger.snapshot()
        assertEquals(listOf(Producer(ResourceKind.STREAM_PROCESS, Owner.SHARED, 2)), s.shared)
        assertEquals(mapOf(session to 1), s.owners - Owner.SHARED - stopped)
        assertEquals(listOf(stopped), s.overdue.map { it.owner })
        val another = ledger.open(ResourceKind.TERMINAL, session)
        another.close()
        terminal.close()
        widgetSource.close()
        shared.close()
        assertEquals(0, ledger.snapshot().open.values.sum())
    }

    @Test fun overdueExamplesAreBounded() {
        val owners = List(ResourceLedger.MAX_EXAMPLES + 5) { ledger.owner("w$it") }
        owners.forEach { ledger.open(ResourceKind.SOURCE, it) }
        owners.forEach { ledger.retire(it) }
        now += sec(60)
        val s = ledger.snapshot()
        assertEquals(ResourceLedger.MAX_EXAMPLES + 5, s.overdueCount)
        assertEquals(ResourceLedger.MAX_EXAMPLES, s.overdue.size)
    }
}
