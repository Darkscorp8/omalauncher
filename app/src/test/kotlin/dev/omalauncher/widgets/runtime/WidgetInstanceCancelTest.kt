package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class WidgetInstanceCancelTest {
    private val started = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()
    private val returned = CompletableDeferred<Unit>()

    private val base =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private val services =
        object : Services by base {
            override suspend fun cmd(
                command: String,
                timeoutSeconds: Int,
            ): ShellResult {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                returned.complete(Unit)
                return ShellResult("late", "", 0)
            }
        }

    @Test fun aCommandThatAnswersAfterTheWidgetStoppedWritesNothing() =
        runBlocking {
            val program = Compiler.compile("widget \"t\" {\n meta { owl: 30 }\n source s = cmd(\"slow\") every 30m\n Text { text: \"x\" } }")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val widget = WidgetInstance(program, services, { })
            val slot = program.globals.indexOfFirst { it.name == "s" }
            widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
            try {
                withTimeout(TEST_MS) {
                    started.await()
                    widget.stop()
                    release.complete(Unit)
                    returned.await()
                    delay(AFTER_RETURN_MS)
                    assertEquals(Null, widget.read(slot))
                }
            } finally {
                scope.cancel()
            }
        }

    private companion object {
        const val TEST_MS = 10_000L
        const val AFTER_RETURN_MS = 200L
    }
}
