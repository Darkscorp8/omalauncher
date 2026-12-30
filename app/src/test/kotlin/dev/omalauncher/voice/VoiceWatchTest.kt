package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWatchTest {
    private class Fixture {
        var running = false
        var turns = 0
        var ticks = 0
        var posts = 0
        var now = 0L
        var onTick: () -> Unit = {}
        val pending = LinkedHashMap<Runnable, Long>()
        val watch =
            VoiceWatch(
                needed = { running && turns > 0 },
                post = { callback, delay ->
                    assertEquals(1000L, delay)
                    assertTrue(pending.put(callback, now + delay) == null)
                    posts++
                },
                remove = { pending.remove(it) },
                tick = { ticks++; onTick() },
            )

        fun demand(run: Boolean, turns: Int) {
            running = run
            this.turns = turns
            watch.update()
        }

        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = pending.entries.minByOrNull { it.value } ?: break
                if (next.value > end) break
                now = next.value
                pending.remove(next.key)
                next.key.run()
            }
            now = end
        }
    }

    @Test fun idleOpenSessionHasNoPeriodicCallbacks() {
        val f = Fixture()
        f.demand(true, 0)
        f.advance(3_600_000)
        assertEquals(0, f.posts)
        assertEquals(0, f.ticks)
        assertTrue(f.pending.isEmpty())
    }

    @Test fun busyTurnsKeepOneCallbackAndOneSecondCadence() {
        val f = Fixture()
        f.demand(true, 1)
        f.advance(400)
        f.demand(true, 2)
        assertEquals(1, f.posts)
        assertEquals(0, f.ticks)
        f.advance(600)
        assertEquals(1, f.ticks)
        assertEquals(1, f.pending.size)
        f.demand(true, 1)
        f.advance(44_000)
        assertEquals(45, f.ticks)
        f.advance(75_000)
        assertEquals(120, f.ticks)
        f.demand(true, 0)
        val posts = f.posts
        f.advance(3_600_000)
        assertEquals(posts, f.posts)
        assertEquals(120, f.ticks)
        assertTrue(f.pending.isEmpty())
    }

    @Test fun aFreshPromptAfterCompletionRearmsWithoutAnIdleCallback() {
        val f = Fixture()
        f.demand(true, 1)
        f.advance(900)
        f.demand(true, 0)
        f.advance(60_000)
        assertEquals(0, f.ticks)
        f.demand(true, 1)
        f.advance(999)
        assertEquals(0, f.ticks)
        f.advance(1)
        assertEquals(1, f.ticks)
    }

    @Test fun foldingDuringTheTickDoesNotRepostAfterTheLastTurn() {
        val f = Fixture()
        f.demand(true, 2)
        f.onTick = { f.demand(true, 0) }
        f.advance(1000)
        assertEquals(1, f.ticks)
        assertEquals(1, f.posts)
        assertTrue(f.pending.isEmpty())
    }

    @Test fun stoppedRunAndLateCallbackCannotRestartAnOldWatch() {
        val f = Fixture()
        f.demand(true, 1)
        val old = f.pending.keys.single()
        f.demand(false, 1)
        f.demand(true, 1)
        val new = f.pending.keys.single()
        assertNotSame(old, new)
        old.run()
        assertEquals(0, f.ticks)
        assertEquals(listOf(new), f.pending.keys.toList())
        f.advance(1000)
        assertEquals(1, f.ticks)
        f.watch.stop()
        new.run()
        assertEquals(1, f.ticks)
        assertTrue(f.pending.isEmpty())
    }

    @Test fun constructorDoesNotReadOrScheduleSnapshotState() {
        var reads = 0
        val watch =
            VoiceWatch(
                needed = { reads++; error("read outside an active session") },
                post = { _, _ -> error("posted on construction") },
                remove = { error("removed on construction") },
                tick = { error("ticked on construction") },
            )
        watch.stop()
        assertEquals(0, reads)
    }
}
