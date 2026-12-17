package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Program
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

class TemporaryLeaseTest {
    private val timer = "widget \"timer\" {\n meta { owl: 32; mix: 1 }\n state taps = 0\n onTap: { taps = taps + 1 }\n Text { text: taps } }"

    private val eventDriven = "widget \"event\" {\n meta { owl: 32; mix: 1 }\n onTap: launcher(\"done\")\n Text { text: 1 } }"

    private fun withLeasedWidget(
        src: String,
        body: suspend (WidgetInstance, AtomicInteger, Program) -> Unit,
    ) = runBlocking {
        withTimeout(30_000) {
            val program = Compiler.compile(src)
            val done = AtomicInteger()
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val widget = WidgetInstance(program, NoServices(), { }, lease = "lease-token", onTemporaryDone = { done.incrementAndGet() })
            widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
            try {
                body(widget, done, program)
            } finally {
                widget.stop()
                scope.cancel()
            }
        }
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        withTimeout(5_000) {
            while (!condition()) delay(5)
        }
    }

    @Test
    fun aTimerTileRunsItsWidgetWithoutCallingDone() =
        withLeasedWidget(timer) { widget, done, program ->
            widget.tap()
            val taps = program.globals.indexOfFirst { it.name == "taps" }
            waitUntil { widget.read(taps) == Num(1.0) }
            assertEquals(0, done.get())
        }

    @Test
    fun anEventDrivenTileCallsDoneOnceItsWidgetAsksFor() =
        withLeasedWidget(eventDriven) { widget, done, _ ->
            widget.tap()
            waitUntil { done.get() > 0 }
            assertEquals(1, done.get())
        }
}
