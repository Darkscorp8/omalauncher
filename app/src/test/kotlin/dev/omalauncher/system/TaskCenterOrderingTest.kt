package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class TaskCenterOrderingTest {
    @Test
    fun transformedIdEvictionStillRemovesTheRecordAndCallbacksIndexedByThatId() {
        val center = TaskCenter(clock = { 10L }, maxRecent = 0)
        val events = ArrayList<Pair<List<TaskRecord>, List<String>>>()
        val opened = ArrayList<String>()
        center.addListener { ordered, evicted -> events += ordered to evicted }
        val victim = TaskRecord("victim", TaskKind.TRANSFER, "Victim", TaskState.RUNNING, startedAtMs = 1L)
        val source = TaskRecord("source", TaskKind.TRANSFER, "Source", TaskState.RUNNING, startedAtMs = 2L)
        center.upsert(victim, TaskCallbacks(onOpen = { opened += "victim" }))
        center.upsert(source, TaskCallbacks(onOpen = { opened += "source" }))
        val alias = source.copy(id = "victim", state = TaskState.DONE, finishedAtMs = 10L)
        assertEquals(true, center.update("source") { alias })
        assertEquals(listOf(alias), center.snapshot())
        assertEquals(listOf(alias) to listOf("victim"), events.last())
        assertEquals(null, center.find("victim"))
        assertEquals(alias, center.find("source"))
        assertEquals(false, center.open("victim"))
        assertEquals(true, center.open("source"))
        assertEquals(listOf("source"), opened)
    }

    @Test
    fun stableOrderingAndEvictionMatchTheOldProjectionAcrossMutations() {
        for (maxRecent in listOf(0, 1, 5, 50)) {
            var now = 2L
            val center = TaskCenter(clock = { now }, maxRecent = maxRecent)
            val records = LinkedHashMap<String, TaskRecord>()
            val events = ArrayList<Pair<List<TaskRecord>, List<String>>>()
            center.addListener { ordered, evicted -> events += ordered to evicted }
            val random = Random(1947L)
            val times = longArrayOf(Long.MIN_VALUE, -1L, 0L, 0L, 1L, 1L, Long.MAX_VALUE)
            fun time() = times[random.nextInt(times.size)]
            fun status() = TaskState.entries[random.nextInt(TaskState.entries.size)]
            fun ordered() =
                records.values.filter { it.state.isActive }.sortedByDescending { it.startedAtMs } +
                    records.values.filter { it.state.isTerminal }.sortedByDescending { it.finishedAtMs ?: it.startedAtMs }
            fun trimmed(): List<String> {
                val finished = records.values.filter { it.state.isTerminal }.sortedByDescending { it.finishedAtMs ?: it.startedAtMs }
                if (finished.size <= maxRecent) return emptyList()
                val drop = finished.drop(maxRecent).map { it.id }
                drop.forEach(records::remove)
                return drop
            }
            fun normalization(record: TaskRecord, prev: TaskRecord?, upsert: Boolean): TaskRecord {
                val finish = when {
                    record.state.isActive -> null
                    record.finishedAtMs != null -> record.finishedAtMs
                    prev?.finishedAtMs != null && prev.state == record.state -> prev.finishedAtMs
                    else -> now
                }
                return record.copy(startedAtMs = if (upsert) prev?.startedAtMs ?: record.startedAtMs else record.startedAtMs, finishedAtMs = finish)
            }
            repeat(1400) { i ->
                now = time()
                val id = "task${random.nextInt(70)}"
                val prev = records[id]
                events.clear()
                var expectedEvicted: List<String>? = null
                when (random.nextInt(12)) {
                    0 -> {
                        val removed = records.values.filter { it.state.isTerminal }.map { it.id }
                        removed.forEach(records::remove)
                        assertEquals(removed, center.clearFinished())
                        if (removed.isNotEmpty()) expectedEvicted = removed
                    }
                    1 -> {
                        val had = records.remove(id) != null
                        assertEquals(had, center.remove(id))
                        if (had) expectedEvicted = listOf(id)
                    }
                    2 -> {
                        val changed = prev != null && prev.state.isActive && prev.canCancel
                        if (changed) {
                            records[id] = prev!!.copy(
                                state = TaskState.CANCELLED, finishedAtMs = now, requiresForegroundService = false, canCancel = false,
                            )
                            expectedEvicted = trimmed()
                        }
                        assertEquals(changed, center.cancel(id))
                    }
                    3 -> {
                        var any = false
                        for ((key, record) in records) {
                            if (record.state.isActive) {
                                records[key] = record.copy(
                                    state = TaskState.INTERRUPTED, finishedAtMs = now, detail = "interrupted", requiresForegroundService = false, canCancel = false,
                                )
                                any = true
                            }
                        }
                        if (any) expectedEvicted = trimmed()
                        center.interruptActive("interrupted")
                    }
                    4, 5, 6, 7 -> {
                        val update = prev?.copy(
                            id = if (i % 31 == 0) "alias$i" else prev.id, state = status(), startedAtMs = time(),
                            finishedAtMs = if (random.nextBoolean()) null else time(), detail = "progress$i",
                            requiresForegroundService = random.nextBoolean(), canCancel = random.nextBoolean(),
                        )
                        if (update != null) {
                            records[id] = normalization(update, prev, upsert = false)
                            expectedEvicted = trimmed()
                        }
                        assertEquals(update != null, center.update(id) { update!! })
                    }
                    else -> {
                        val record = TaskRecord(
                            id, TaskKind.TRANSFER, "Task $id", status(), startedAtMs = time(),
                            finishedAtMs = if (random.nextBoolean()) null else time(), canCancel = random.nextBoolean(),
                            requiresForegroundService = random.nextBoolean(),
                        )
                        records[id] = normalization(record, prev, upsert = true)
                        expectedEvicted = trimmed()
                        center.upsert(record)
                    }
                }
                val expected = ordered()
                assertEquals("retention=$maxRecent step=$i", expected, center.snapshot())
                assertEquals(expected, center.tasks.value)
                assertEquals(records.values.count { it.state.isActive }, center.activeCount())
                assertEquals(records.values.filter { it.state.isActive && it.requiresForegroundService }.mapTo(LinkedHashSet()) { "task:${it.id}" }, center.activeForegroundOwners())
                assertEquals(if (expectedEvicted == null) emptyList() else listOf(expected to expectedEvicted), events)
            }
        }
    }
}
