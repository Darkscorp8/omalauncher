package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.runtime.structuralEqualityPolicy
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.SlotMember
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotMemberStatesTest {
    private val title = SlotMember(0, "title")
    private val position = SlotMember(0, "position")

    private fun media(position: Int, title: String = "track"): Value =
        Obj(mapOf("title" to Str(title), "position" to Num(position.toDouble())))

    @Test
    fun unchangedFieldDoesNotRecalculateNestedDerivedConsumers() {
        val cell = mutableStateOf(media(0), structuralEqualityPolicy())
        val fields = SlotMemberStates(listOf(title, position)) { cell.value }
        var wholeCalls = 0
        var titleCalls = 0
        var positionCalls = 0
        val whole = derivedStateOf(structuralEqualityPolicy()) {
            wholeCalls++
            Builtins.member(cell.value, title.field)
        }
        val projected = derivedStateOf(structuralEqualityPolicy()) {
            titleCalls++
            fields.read(title)
        }
        val progress = derivedStateOf(structuralEqualityPolicy()) {
            positionCalls++
            fields.read(position)
        }
        assertEquals(Str("track"), whole.value)
        assertEquals(Str("track"), projected.value)
        assertEquals(Num(0.0), progress.value)
        val beforeWhole = wholeCalls
        val beforeTitle = titleCalls
        val beforePosition = positionCalls
        for (i in 1..100) {
            Snapshot.withMutableSnapshot { cell.value = media(i) }
            assertEquals(whole.value, projected.value)
            assertEquals(Num(i.toDouble()), progress.value)
        }
        assertEquals(100, wholeCalls - beforeWhole)
        assertEquals(0, titleCalls - beforeTitle)
        assertEquals(100, positionCalls - beforePosition)
        Snapshot.withMutableSnapshot { cell.value = media(100, "next") }
        assertEquals(Str("next"), projected.value)
        assertEquals(1, titleCalls - beforeTitle)
    }

    @Test
    fun observerForStableFieldIsNotInvalidatedByChangingPosition() {
        val cell = mutableStateOf(media(0), structuralEqualityPolicy())
        val fields = SlotMemberStates(listOf(title, position)) { cell.value }
        val observer = SnapshotStateObserver { it() }
        val scope = Any()
        var invalidations = 0
        val changed: (Any) -> Unit = { invalidations++ }
        observer.start()
        try {
            observer.observeReads(scope, changed) { assertEquals(Str("track"), fields.read(title)) }
            repeat(30) { i ->
                Snapshot.withMutableSnapshot { cell.value = media(i + 1) }
                Snapshot.sendApplyNotifications()
            }
            assertEquals(0, invalidations)
            Snapshot.withMutableSnapshot { cell.value = media(31, "next") }
            Snapshot.sendApplyNotifications()
            assertEquals(1, invalidations)
        } finally {
            observer.stop()
            observer.clear()
        }
    }

    @Test
    fun readWithinSnapshotsAndAfterRollbackRemainsExact() {
        val cell = mutableStateOf<Value>(Null, structuralEqualityPolicy())
        val fields = SlotMemberStates(listOf(title)) { cell.value }
        assertEquals(Null, fields.read(title))
        Snapshot.withMutableSnapshot { cell.value = Obj(emptyMap()) }
        assertEquals(Null, fields.read(title))
        Snapshot.withMutableSnapshot {
            cell.value = media(1)
            assertEquals(Str("track"), fields.read(title))
            assertEquals(Num(1.0), fields.read(position))
        }
        val rollback = Snapshot.takeMutableSnapshot()
        try {
            rollback.enter {
                cell.value = media(2, "uncommitted")
                assertEquals(Str("uncommitted"), fields.read(title))
            }
        } finally {
            rollback.dispose()
        }
        assertEquals(Str("track"), fields.read(title))
        assertEquals(Num(1.0), fields.read(position))
        Snapshot.withMutableSnapshot { cell.value = Null }
        assertEquals(Null, fields.read(title))
        assertEquals(Null, fields.read(position))
    }
    @Test
    fun widgetAtomicReadsOwnProjectedWritesAndDiscardsFailedWrites() {
        val program = Compiler.compile("""
            widget {
              meta { owl: 35; mix: 7 }
              state data = {title: "original"}
              Text { text: data.title }
            }
        """.trimIndent())
        val inst = WidgetInstance(program, NoServices(), { error(it) }, null, null)
        val slot = program.globals.indexOfFirst { it.name == "data" }
        val expr = (program.root.single() as WNode.Element).props.getValue("text")
        val env = Env.root(inst)
        fun read() = inst.eval(expr, env, "test")
        try {
            assertEquals(Str("original"), read())
            inst.atomic {
                inst.write(slot, Obj(mapOf("title" to Str("committed"))))
                assertEquals(Str("committed"), read())
            }
            assertEquals(Str("committed"), read())
            val failure = runCatching {
                inst.atomic {
                    inst.write(slot, Obj(mapOf("title" to Str("uncommitted"))))
                    assertEquals(Str("uncommitted"), read())
                    throw IllegalStateException("rollback")
                }
            }.exceptionOrNull()
            assertTrue(failure is IllegalStateException && failure.message == "rollback")
            assertEquals(Str("committed"), read())
        } finally {
            inst.stop()
        }
    }
}
