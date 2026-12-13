package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

class DueTimerTest {
    private lateinit var scope: CoroutineScope

    @Before fun open() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After fun close() {
        scope.cancel()
    }

    private fun ms(n: Long) = n * 1_000_000L

    @Test fun releasesAWaitOnlyOnceItsDeadlineHasPassed() =
        runBlocking {
            val timer = DueTimer(scope)
            val due = System.nanoTime() + ms(150)
            timer.until(due)
            assertTrue(System.nanoTime() >= due)
        }

    @Test fun waitsDueWithinTheSlackOfTheEarliestShareOneWakeUp() =
        runBlocking {
            val timer = DueTimer(scope, slackNanos = ms(100))
            val start = System.nanoTime()
            val released = Collections.synchronizedList(ArrayList<Int>())
            listOf(200L to 1, 250L to 2, 500L to 3).forEach { (at, id) ->
                scope.launch {
                    timer.until(start + ms(at))
                    released += id
                }
            }
            withTimeout(3000) { while (released.size < 3) delay(5) }
            assertEquals(listOf(1, 2, 3), released.sorted())
            assertEquals(2L, timer.wakeups)
        }

    @Test fun earlierDeadlinesAreReleasedFirst() =
        runBlocking {
            val timer = DueTimer(scope, slackNanos = 0)
            val start = System.nanoTime()
            val released = Collections.synchronizedList(ArrayList<Int>())
            scope.launch {
                timer.until(start + ms(300))
                released += 2
            }
            scope.launch {
                timer.until(start + ms(100))
                released += 1
            }
            withTimeout(3000) { while (released.size < 2) delay(5) }
            assertEquals(listOf(1, 2), released.toList())
        }

    @Test fun nothingIsArmedWhileNothingWaits() =
        runBlocking {
            val timer = DueTimer(scope)
            val before = timer.wakeups
            delay(300)
            assertEquals(0, timer.waiting)
            assertEquals(before, timer.wakeups)
        }

    @Test fun aCancelledWaitIsWithdrawnAndNeverReleased() =
        runBlocking {
            val timer = DueTimer(scope)
            val job = scope.launch { timer.until(System.nanoTime() + ms(100)) }
            delay(20)
            assertEquals(1, timer.waiting)
            job.cancel()
            job.join()
            assertEquals(0, timer.waiting)
            val before = timer.wakeups
            delay(250)
            assertEquals(before, timer.wakeups)
        }
}
