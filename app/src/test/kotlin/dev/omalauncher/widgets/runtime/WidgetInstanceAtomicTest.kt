package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.coroutines.coroutineContext

class WidgetInstanceAtomicTest {
    @get:Rule val dir = TemporaryFolder()

    private fun widget(
        tap: String,
        extra: String = "",
        persist: Boolean = false,
    ) = "widget \"atomic\" {\n meta { owl: 32; mix: 1 }\n state a = 0${if (persist) " persist" else ""}\n state b = 0${if (persist) " persist" else ""}\n" +
        " state bad = \"x\"\n let twice = a * 2\n state fires = 0\n state seenB = -1\n state mismatch = 0\n state readBack = -1\n" +
        " state derivedBack = -1\n state bSeen = -1\n state changes = 0\n state log = \"\"\n" +
        " on a { seenB = b; fires = fires + 1 }\n when a != b { mismatch = mismatch + 1 }\n on b { bSeen = a; changes = changes + 1 }\n" +
        " $extra\n onTap: { $tap }\n Text { text: a } }"

    private class Run(
        val widget: WidgetInstance,
        val program: Program,
    ) {
        fun v(name: String) = widget.read(program.globals.indexOfFirst { it.name == name })
    }

    private suspend fun settle() {
        Snapshot.sendApplyNotifications()
        delay(20)
    }

    private fun <T> withWidget(
        src: String,
        errors: MutableList<String>,
        file: File? = null,
        body: suspend Run.() -> T,
    ): T =
        runBlocking {
            withTimeout(30_000) {
                val program = Compiler.compile(src)
                val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
                val widget = WidgetInstance(program, NoServices(), { errors += it }, file, null)
                widget.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
                try {
                    settle()
                    Run(widget, program).body()
                } finally {
                    widget.stop()
                    scope.cancel()
                }
            }
        }

    private fun Run.tap() = widget.tap()

    @Test fun nestedBlocksAreSampledOnceAgainstTheCommit() {
        val errors = ArrayList<String>()
        withWidget(widget("atomic { a = 1; atomic { b = 1 }; a = 2; b = 2 }"), errors) {
            assertEquals(Num(0.0), v("fires"))
            tap()
            assertEquals(Num(2.0), v("a"))
            assertEquals(Num(0.0), v("fires"))
            settle()
            settle()
            assertEquals(Num(1.0), v("fires"))
            assertEquals(Num(2.0), v("seenB"))
            assertEquals(Num(0.0), v("mismatch"))
            assertEquals(Num(1.0), v("changes"))
            assertEquals(Num(2.0), v("bSeen"))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun anUnchangedFinalValueFiresNothing() {
        val errors = ArrayList<String>()
        withWidget(widget("atomic { a = 5; a = 0 }"), errors) {
            tap()
            settle()
            settle()
            assertEquals(Num(0.0), v("a"))
            assertEquals(Num(0.0), v("fires"))
            assertEquals(Num(0.0), v("mismatch"))
            assertEquals(Num(0.0), v("changes"))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun readsInsideTheBlockSeeItsOwnWritesIncludingLets() {
        val errors = ArrayList<String>()
        withWidget(widget("atomic { a = 2; readBack = a; derivedBack = twice }"), errors) {
            tap()
            assertEquals(Num(2.0), v("readBack"))
            assertEquals(Num(4.0), v("derivedBack"))
            assertEquals(Num(2.0), v("a"))
            settle()
            settle()
            assertEquals(Num(1.0), v("fires"))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun aFailedBlockIsNeverSeenByObservers() {
        val errors = ArrayList<String>()
        withWidget(widget("atomic { a = 3; readBack = a; derivedBack = fmtNum(a, bad); b = 3 }"), errors) {
            tap()
            settle()
            settle()
            assertEquals(Num(0.0), v("a"))
            assertEquals(Num(0.0), v("b"))
            assertEquals(Num(-1.0), v("readBack"))
            assertEquals(Num(0.0), v("fires"))
            assertEquals(Num(0.0), v("mismatch"))
        }
        assertEquals(1, errors.size)
        assertTrue(errors.toString(), errors[0].contains("fmtNum takes a number of digits"))
    }

    @Test fun anOrdinaryHandlerStillKeepsItsPartialWrites() {
        val errors = ArrayList<String>()
        withWidget(widget("a = 3; derivedBack = fmtNum(a, bad); b = 3"), errors) {
            tap()
            settle()
            settle()
            assertEquals(Num(3.0), v("a"))
            assertEquals(Num(0.0), v("b"))
            assertEquals(Num(1.0), v("mismatch"))
        }
        assertEquals(1, errors.size)
    }

    @Test fun aBudgetOverrunDiscardsTheBlock() {
        val errors = ArrayList<String>()
        val heavy = (1..250).joinToString("; ") { "x$it = len(map(range(0, big), v => v))" }
        val state = (1..250).joinToString("\n") { "state x$it = 0" } + "\n state big = 1000\n"
        val src = widget("atomic { a = 2; $heavy }", extra = state)
        withWidget(src, errors) {
            tap()
            settle()
            assertEquals(Num(0.0), v("a"))
            assertEquals(Num(0.0), v("x1"))
        }
        assertTrue(errors.toString(), errors.any { it.contains("too much work") })
    }

    @Test fun aTriggerThatWritesInABlockRunsAfterItsCommitAndLaterTriggersSeeIt() {
        val errors = ArrayList<String>()
        withWidget(widget("a = 1", extra = "on a { atomic { b = a + 10 } }"), errors) {
            tap()
            repeat(3) { settle() }
            assertEquals(Num(1.0), v("fires"))
            assertEquals(Num(11.0), v("b"))
            assertEquals(Num(1.0), v("changes"))
            assertEquals(Num(1.0), v("bSeen"))
            assertEquals(Num(1.0), v("mismatch"))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun aCascadeThroughBlocksIsHeldByTheTriggerLimit() {
        val errors = ArrayList<String>()
        withWidget(widget("a = 1", extra = "on a { atomic { a = a + 1 } }"), errors) {
            tap()
            repeat(30) {
                settle()
                delay(5)
            }
            assertTrue(v("a").toString(), (v("a") as Num).v <= 21.0)
        }
        assertTrue(errors.toString(), errors.any { it.contains("ran over") })
    }

    @Test fun triggersOnOneCommitRunInDeclaredOrder() {
        val errors = ArrayList<String>()
        val src =
            "widget \"atomic\" {\n meta { owl: 32; mix: 1 }\n state a = 0\n state log = \"\"\n on a { log = log + \"1\" }\n on a { log = log + \"2\" }\n" +
                " onTap: { atomic { a = 1; a = 2 } }\n Text { text: a } }"
        withWidget(src, errors) {
            tap()
            settle()
            settle()
            assertEquals(Str("12"), v("log"))
        }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun savedValuesAreWrittenOnlyForCommittedBlocks() {
        val errors = ArrayList<String>()
        val file = File(dir.root, "atomic.owl.json")
        val src = widget("atomic { a = 1; b = 1 }", persist = true)
        withWidget(src, errors, file) {
            tap()
            settle()
            delay(5500)
            assertTrue(file.readText(), file.readText().contains("\"a\":1,\"b\":1"))
        }
        val failing = widget("atomic { a = 3; derivedBack = fmtNum(a, bad); b = 3 }", persist = true)
        withWidget(failing, errors, file) {
            tap()
            settle()
            delay(5500)
            assertFalse(file.readText(), file.readText().contains("\"a\":3"))
        }
        assertEquals(1, errors.size)
    }
}
