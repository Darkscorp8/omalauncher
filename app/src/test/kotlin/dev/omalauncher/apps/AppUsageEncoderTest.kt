package dev.omalauncher.apps

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUsageEncoderTest {
    @Test
    fun cachedAndDirectDocumentsMatchAcrossUpdatesAndEviction() {
        val scores = mutableStateMapOf<String, Pair<Double, Long>>()
        val encoder = AppUsageEncoder(maxEntries = 16, maxChars = 512)
        val random = Random(91842)
        val keys = List(24) { "a:example/$it@3" } + listOf("a:quote\" slash\\ newline\n 猫", "BB", "Aa", "big:" + "x".repeat(600))
        repeat(1000) { i ->
            val key = keys.random(random)
            when (i % 13) {
                0 -> scores.remove(key)
                1 -> if (i % 39 == 1) {
                    scores.clear()
                    encoder.clear()
                } else scores[key] = -0.0 to Long.MIN_VALUE
                else -> scores[key] = Double.fromBits(random.nextLong()) to random.nextLong()
            }
            assertEquals(AppUsageFormat.encodeScores(scores), encoder.encode(scores.toMap()))
            assertTrue(encoder.retainedEntries <= 16)
            assertTrue(encoder.retainedChars <= 512)
        }
        encoder.clear()
        assertEquals(0, encoder.retainedEntries)
        assertEquals(0, encoder.retainedChars)
    }

    @Test
    fun bulkReadPreservesOldParserAndSnapshotOrder() {
        val raw = linkedMapOf(
            "Aa" to "1.1,3", "BB" to "-0.0,3", "same" to " 2.5,4", "double" to "10.1,9",
            "empty" to ",1", "missing" to "1.0", "extra" to "1.0,2,3", "invalid" to "x,1",
            "invalidLong" to "1.0,z", "trailing" to "1.0,", "nan" to "NaN,2", "inf" to "Infinity,10",
            "negative" to "1.0,-9223372036854775808", "hex" to "0x1.0p2,+9",
        )
        repeat(1000) { raw["app:$it"] = "${it.toDouble()},${it % 9}" }
        val old = mutableStateMapOf<String, Pair<Double, Long>>()
        for ((key, value) in raw) {
            val (score, at) = value.split(',').takeIf { it.size == 2 } ?: continue
            old[key] = (score.toDoubleOrNull() ?: continue) to (at.toLongOrNull() ?: continue)
        }
        val next = mutableStateMapOf<String, Pair<Double, Long>>()
        next.putAll(AppUsageFormat.decodeScores(raw))
        assertEquals(old.toMap(), next.toMap())
        assertEquals(old.entries.map { it.key }, next.entries.map { it.key })
        assertEquals(old.entries.map { it.key }, next.toMap().entries.map { it.key })
        assertEquals(AppUsageFormat.encodeScores(old), AppUsageFormat.encodeScores(next))
    }

    @Test
    fun entryPointKeepsImmediateOrderedPreferenceWritesAndMigration() {
        val prefs = Preferences(mapOf("a:one" to "2.0,100", "a:two@3" to "4.0,100", "unknown" to 5))
        var clock = 100L
        val usage = AppUsage(prefs.api) { clock }
        assertEquals(listOf("commit"), prefs.operations)
        assertEquals(5, prefs.values["unknown"])
        assertEquals(2.0, usage.score("a:one"), 0.0)
        assertEquals(null, prefs.values["a:one"])
        usage.record("a:one")
        assertEquals(listOf("commit", "apply"), prefs.operations)
        assertEquals("3.0,100", prefs.scores()["a:one"])
        clock += 1
        usage.record("a:new")
        assertEquals("1.0,101", prefs.scores()["a:new"])
        usage.resetProfile("@3")
        assertEquals(setOf("a:one", "a:new"), prefs.scores().keys)
        val restored = AppUsage(prefs.api) { clock }
        assertEquals(usage.score("a:one"), restored.score("a:one"), 0.0)
        assertEquals(listOf("a:new", "a:one"), restored.recent)
        usage.reset()
        assertTrue(prefs.values.isEmpty())
        usage.record("a:two@3")
        assertEquals(mapOf("a:two@3" to "1.0,101"), prefs.scores())
        assertEquals(listOf("commit", "apply", "apply", "apply", "apply", "apply"), prefs.operations)
    }

    @Test
    fun concurrentRecordsCannotPublishOutOfOrder() {
        val prefs = Preferences(emptyMap())
        val usage = AppUsage(prefs.api) { 100L }
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val jobs = List(2) { pool.submit { start.await(); repeat(100) { usage.record("a:one") } } }
            start.countDown()
            jobs.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(200.0, usage.score("a:one"), 0.0)
        assertEquals("200.0,100", prefs.scores()["a:one"])
        assertEquals(List(200) { "apply" }, prefs.operations)
    }

    @Test
    fun unchangedSettlesStillAdvanceAndChangesAppearAtTheSameBoundary() {
        val prefs = Preferences(mapOf("a:one" to "2.0,100", "a:two@3" to "4.0,99"))
        var clock = 101L
        val usage = AppUsage(prefs.api) { clock }
        assertEquals(listOf("a:one", "a:two@3"), usage.recent)
        val before = usage.recent
        repeat(20) { usage.settle() }
        assertEquals(20, usage.settled)
        assertTrue(before === usage.recent)
        usage.record("a:two@3")
        assertEquals(listOf("a:one", "a:two@3"), usage.recent)
        usage.settle()
        assertEquals(listOf("a:two@3", "a:one"), usage.recent)
        clock++
        usage.record("a:new")
        usage.resetProfile("@3")
        assertEquals(listOf("a:new", "a:one"), usage.recent)
        usage.settle()
        assertEquals(23, usage.settled)
        usage.reset()
        usage.settle()
        assertEquals(25, usage.settled)
        assertTrue(usage.recent.isEmpty())
    }

    @Test
    fun discardedSnapshotSettleCannotClearPendingRecentRefresh() {
        val usage = AppUsage(Preferences(mapOf("a:one" to "1.0,100")).api) { 101L }
        usage.record("a:two")
        val snapshot = Snapshot.takeMutableSnapshot()
        try {
            snapshot.enter {
                usage.settle()
                assertEquals(listOf("a:two", "a:one"), usage.recent)
            }
        } finally {
            snapshot.dispose()
        }
        assertEquals(listOf("a:one"), usage.recent)
        usage.settle()
        assertEquals(listOf("a:two", "a:one"), usage.recent)
        assertEquals(1, usage.settled)
    }

    private class Preferences(initial: Map<String, Any>) {
        val values = initial.toMutableMap()
        val operations = arrayListOf<String>()

        fun scores(): Map<String, String> = AppUsageFormat.load(values).scores

        val api: SharedPreferences = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getAll" -> values.toMap()
                "edit" -> editor()
                else -> error("Unexpected preference call: ${method.name}")
            }
        } as SharedPreferences

        private fun editor(): SharedPreferences.Editor {
            val changed = linkedMapOf<String, String?>()
            var clear = false
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "putString" -> proxy.also { changed[args[0] as String] = args[1] as String? }
                    "remove" -> proxy.also { changed[args[0] as String] = null }
                    "clear" -> proxy.also { clear = true }
                    "apply", "commit" -> {
                        if (clear) values.clear()
                        changed.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        operations += method.name
                        if (method.name == "commit") true else null
                    }
                    else -> error("Unexpected editor call: ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }
}
