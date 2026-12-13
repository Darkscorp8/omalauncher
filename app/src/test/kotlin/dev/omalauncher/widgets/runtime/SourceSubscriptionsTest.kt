package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.system.ResourceLedger
import dev.omalauncher.widgets.lang.Compiler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceSubscriptionsTest {
    private val program =
        Compiler.compile(
            "widget \"t\" {\n meta { owl: 30 }\n source now = clock every 0.1s\n source later = clock every 0.2s\n Text { text: \"x\" } }",
        )

    @Test fun stoppingAnInstanceReleasesEverySubscriptionAndRestartingItRestartsThem() =
        within {
            val ledger = ResourceLedger()
            val subscriptions = { ledger.snapshot().open.getValue(ResourceKind.SOURCE) }
            repeat(3) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val pump = scope.launch { while (isActive) { Snapshot.sendApplyNotifications(); delay(5) } }
                val widget = WidgetInstance(program, NoServices(), { }, resources = ledger, owner = ledger.owner("clock"))
                widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
                eventually { subscriptions() == 2 }
                widget.stop()
                eventually { subscriptions() == 0 }
                pump.cancel()
                scope.cancel()
            }
            val s = ledger.snapshot()
            assertEquals(6L, s.acquired)
            assertEquals(6L, s.released)
            assertEquals(0, s.overdueCount)
        }

    @Test fun aStoppedInstanceOpensNoSubscriptionWhenItsSourcesStartAgain() =
        within {
            val ledger = ResourceLedger()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val pump = scope.launch { while (isActive) { Snapshot.sendApplyNotifications(); delay(5) } }
            val widget = WidgetInstance(program, NoServices(), { }, resources = ledger, owner = ledger.owner("clock"))
            try {
                widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
                eventually { ledger.snapshot().open.getValue(ResourceKind.SOURCE) == 2 }
                widget.stop()
                eventually { ledger.snapshot().open.getValue(ResourceKind.SOURCE) == 0 }
                val acquired = ledger.snapshot().acquired
                widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
                delay(200)
                val s = ledger.snapshot()
                assertEquals(acquired, s.acquired)
                assertEquals(0, s.open.getValue(ResourceKind.SOURCE))
                assertEquals(0, s.overdueCount)
            } finally {
                pump.cancel()
                scope.cancel()
            }
        }

    private val TEST_MS = 20_000L

    private suspend fun eventually(check: () -> Boolean) =
        withTimeout(5_000) {
            while (!check()) delay(10)
        }

    private fun within(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(TEST_MS) { block() } }
}
