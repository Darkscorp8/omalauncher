package dev.omalauncher.widgets

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NamedStateListTest {
    private class Spec(val name: String)

    @Test fun unchangedReloadDoesNotPublishAListMutation() {
        val a = Spec("a")
        val b = Spec("b")
        val specs = mutableStateListOf(a, b)
        val index = NamedStateList(specs, Spec::name)
        assertSame(a, index["a"])
        Snapshot.sendApplyNotifications()
        var changes = 0
        val observer = Snapshot.registerApplyObserver { changed, _ ->
            if (specs in changed) changes++
        }
        try {
            repeat(10) {
                index.replace(listOf(a, b))
                Snapshot.sendApplyNotifications()
            }
            assertEquals(0, changes)
            val replacement = Spec("a")
            index.replace(listOf(replacement, b))
            Snapshot.sendApplyNotifications()
            assertEquals(1, changes)
            assertSame(replacement, index["a"])
            assertSame(b, index["b"])
        } finally {
            observer.dispose()
        }
    }

    @Test fun aReaderWithAnOlderSnapshotKeepsItsConsistentIndex() {
        val a = Spec("a")
        val b = Spec("b")
        val specs = mutableStateListOf(a, b)
        val index = NamedStateList(specs, Spec::name)
        assertSame(a, index["a"])
        val before = Snapshot.takeSnapshot()
        try {
            val c = Spec("c")
            index.replace(listOf(c))
            assertNull(index["a"])
            assertSame(c, index["c"])
            before.enter {
                assertEquals(listOf(a, b), specs.toList())
                assertSame(a, index["a"])
                assertSame(b, index["b"])
                assertNull(index["c"])
            }
        } finally {
            before.dispose()
        }
    }

    @Test fun explicitListInsertUpdateAndRemovalInvalidateTheIndex() {
        val old = Spec("a")
        val specs = mutableStateListOf(old)
        val index = NamedStateList(specs, Spec::name)
        assertSame(old, index["a"])
        val replacement = Spec("a")
        specs[0] = replacement
        assertSame(replacement, index["a"])
        val added = Spec("b")
        specs.add(added)
        assertSame(added, index["b"])
        specs.remove(replacement)
        assertNull(index["a"])
        assertSame(added, index["b"])
    }

    @Test fun aDuplicateNameKeepsTheSameFirstMatchAsTheOriginalLookup() {
        val first = Spec("a")
        val second = Spec("a")
        val specs = mutableStateListOf(first, second)
        val index = NamedStateList(specs, Spec::name)
        assertSame(first, index["a"])
        index.replace(listOf(second, first))
        assertSame(second, index["a"])
    }
}
