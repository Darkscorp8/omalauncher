package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Collections

class WidgetScheduleTest {
    private val shown = mutableStateOf(true)
    private val paused = mutableStateOf(false)
    private val nearby = mutableStateOf(false)
    private val commands = Collections.synchronizedList(ArrayList<String>())

    private val base =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private val services =
        object : Services by base {
            override suspend fun cmd(
                command: String,
                timeoutSeconds: Int,
            ): ShellResult {
                commands += command
                return ShellResult("ok", "", 0)
            }
        }

    private fun run(
        src: String,
        body: suspend (WidgetInstance, DueTimer, (String) -> Int) -> Unit,
    ) = runBlocking {
        val program = Compiler.compile("widget \"t\" {\n meta { owl: 30 }\n$src\n Text { text: \"x\" } }")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val widget = WidgetInstance(program, services, { }, preloadOnly = { nearby.value })
        val timer = DueTimer(scope)
        val slot = { name: String -> program.globals.indexOfFirst { it.name == name } }
        scope.launch {
            while (isActive) {
                Snapshot.sendApplyNotifications()
                delay(5)
            }
        }
        widget.start(scope, timer, active = { shown.value }, refreshing = { shown.value && !paused.value })
        try {
            body(widget, timer, slot)
        } finally {
            widget.stop()
            scope.cancel()
        }
    }

    @Test fun neighbourPreloadsCommandsOnceAndResumesWhenShown() {
        nearby.value = true
        run(" source s = cmd(\"date\") every 1s\n") { _, timer, _ ->
            withTimeout(3000) { while (commands.isEmpty()) delay(10) }
            delay(1200)
            assertEquals(1, commands.size)
            assertEquals(0, timer.waiting)
            nearby.value = false
            withTimeout(3000) { while (commands.size < 2) delay(10) }
            assertEquals(2, commands.size)
        }
    }

    @Test fun aClockRefreshesWhileItIsShown() =
        run(" source now = clock every 0.1s\n") { w, _, _ ->
            delay(500)
            assertTrue(w.usage.refreshes >= 3)
        }

    @Test fun aWidgetOutOfViewStopsRefreshingAndWakesNothing() =
        run(" source now = clock every 0.1s\n") { w, timer, _ ->
            delay(200)
            shown.value = false
            delay(150)
            val refreshed = w.usage.refreshes
            val wakeups = timer.wakeups
            delay(400)
            assertEquals(refreshed, w.usage.refreshes)
            assertEquals(0, timer.waiting)
            assertEquals(wakeups, timer.wakeups)
            shown.value = true
        }

    @Test fun aClockRefreshesOnceOnReturnWithoutACatchUp() =
        run(" source now = clock every 0.1s\n") { w, _, _ ->
            delay(200)
            shown.value = false
            delay(400)
            val away = w.usage.refreshes
            shown.value = true
            delay(120)
            val back = w.usage.refreshes
            assertTrue("refreshed on return: $away -> $back", back > away)
            delay(300)
            assertTrue("no burst after return: $back -> ${w.usage.refreshes}", w.usage.refreshes - back <= 4)
        }

    @Test fun aCommandRefreshesOnceOnReturnAndKeepsItsCadence() =
        run(" source s = cmd(\"date\") every 1s\n") { w, _, _ ->
            withTimeout(3000) { while (commands.size < 2) delay(10) }
            shown.value = false
            delay(2500)
            assertEquals(2, commands.size)
            shown.value = true
            delay(200)
            assertEquals(3, commands.size)
            delay(600)
            assertEquals(3, commands.size)
            assertEquals(commands.size.toLong(), w.usage.guestRuns)
            assertEquals(commands.size.toLong(), w.usage.refreshes)
        }

    @Test fun aPausedWidgetRefreshesOnlyOnceItIsResumed() {
        paused.value = true
        run(" source s = cmd(\"date\") every 1s\n") { _, timer, _ ->
            delay(1300)
            assertEquals(0, commands.size)
            assertEquals(0, timer.waiting)
            paused.value = false
            withTimeout(1000) { while (commands.isEmpty()) delay(10) }
            assertEquals(1, commands.size)
        }
    }

    @Test fun anEveryTriggerParksOutOfViewAndDoesNotCatchUp() =
        run(" state n = 0\n every 1s { n = n + 1 }\n") { w, _, slot ->
            val n = { (w.read(slot("n")) as Num).v }
            delay(200)
            shown.value = false
            delay(2500)
            assertEquals(0.0, n(), 0.0)
            shown.value = true
            delay(300)
            assertEquals(0.0, n(), 0.0)
            withTimeout(3000) { while (n() < 1) delay(10) }
            delay(300)
            assertEquals(1.0, n(), 0.0)
        }

    @Test fun aStoppedWidgetRefreshesNoMore() =
        run(" source s = cmd(\"date\") every 1s\n") { w, timer, _ ->
            withTimeout(3000) { while (commands.isEmpty()) delay(10) }
            w.stop()
            val stopped = commands.size
            delay(1500)
            assertEquals(stopped, commands.size)
            assertEquals(0, timer.waiting)
        }
}
