package dev.omalauncher.jobs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RunTimeoutTest {
    private var nowMs = 0L
    private val timers = Executors.newSingleThreadScheduledExecutor()

    @After
    fun tearDown() {
        timers.shutdownNow()
    }

    private fun newTimeout(
        totalMs: Long,
        onExpired: () -> Unit = {},
    ) = RunTimeout(timers = timers, totalMs = totalMs, onExpired = onExpired, clockMs = { nowMs })

    @Test
    fun waitingForTheUserDoesNotSpendTheBudget() {
        val timeout = newTimeout(totalMs = 1_000L)
        timeout.start()
        nowMs = 300L
        timeout.waitForUser("req-1")
        nowMs += 10 * 60 * 1000L
        timeout.userAnswered("req-1")

        assertEquals(700L, timeout.remainingMs())
        timeout.cancel()
    }

    @Test
    fun budgetIsSpentOnlyWhileNoRequestIsWaiting() {
        val timeout = newTimeout(totalMs = 1_000L)
        timeout.start()
        nowMs = 100L
        timeout.waitForUser("req-a")
        timeout.waitForUser("req-b")
        nowMs = 500L
        timeout.userAnswered("req-a")
        nowMs = 900L
        assertEquals(900L, timeout.remainingMs())

        nowMs = 1_000L
        timeout.userAnswered("req-b")
        assertEquals(900L, timeout.remainingMs())
        nowMs = 1_200L
        assertEquals(700L, timeout.remainingMs())
        timeout.cancel()
    }

    @Test
    fun expiresWhenTheBudgetRunsOut() {
        val expired = CountDownLatch(1)
        val timeout = newTimeout(totalMs = 50L, onExpired = { expired.countDown() })
        timeout.start()

        assertTrue(expired.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun doesNotExpireWhileWaitingForTheUser() {
        val expired = CountDownLatch(1)
        val timeout = newTimeout(totalMs = 50L, onExpired = { expired.countDown() })
        timeout.start()
        timeout.waitForUser("req-1")

        assertFalse(expired.await(300, TimeUnit.MILLISECONDS))
        timeout.cancel()
    }
}
