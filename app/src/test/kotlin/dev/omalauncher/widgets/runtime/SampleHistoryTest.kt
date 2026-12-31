package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test
import java.util.Collections
import java.util.Random

class SampleHistoryTest {
    @Test fun exactLegacyPrefixAndOverfullResultsForNormalAndOtherLists() {
        val random = Random(1732)
        repeat(2500) {
            val size = random.nextInt(1300)
            val keep = random.nextInt(1001)
            val data = ArrayList<Value>(size).apply { repeat(size) { add(if (it % 5 == 0) Null else Num(random.nextInt(10).toDouble())) } }
            val items = when (it % 4) {
                0 -> data
                1 -> data.toList()
                2 -> Collections.unmodifiableList(data)
                else -> java.util.LinkedList(data)
            }
            val value = if (it % 7 == 0) Lst(listOf(Num(2.0))) else Str("sample$it")
            assertEquals((items + value).takeLast(keep), appendSampleHistory(items, value, keep))
            assertEquals(size, data.size)
        }
    }

    @Test fun fullHistoryNeverMutatesOrReturnsAliasedInput() {
        val old = arrayListOf<Value>(Num(1.0), Null, Num(3.0), Num(4.0))
        val original = old.toList()
        val next = appendSampleHistory(old, Num(5.0), 3)
        assertEquals(listOf(Num(3.0), Num(4.0), Num(5.0)), next)
        assertNotSame(old, next)
        assertEquals(original, old)
        (next as MutableList<Value>)[0] = Num(99.0)
        assertEquals(original, old)
        assertEquals(listOf(Num(99.0), Num(4.0), Num(5.0)), next)
    }

    @Test fun unusualKeepValuesAndCustomListReadErrorsUseLegacyBehavior() {
        val values = arrayListOf<Value>(Num(1.0), Num(2.0))
        for (keep in listOf(-2, -1, 0, 1)) {
            val old = runCatching { (values + Null).takeLast(keep) }
            val new = runCatching { appendSampleHistory(values, Null, keep) }
            assertEquals(old.getOrNull(), new.getOrNull())
            assertEquals(old.exceptionOrNull()?.javaClass, new.exceptionOrNull()?.javaClass)
            assertEquals(old.exceptionOrNull()?.message, new.exceptionOrNull()?.message)
        }
        val custom = object : AbstractList<Value>() {
            override val size = 5
            override fun get(index: Int): Value {
                if (index == 0) error("old prefix unreadable")
                return Num(index.toDouble())
            }
        }
        val legacy = runCatching { (custom + Null).takeLast(2) }.exceptionOrNull()
        val candidate = runCatching { appendSampleHistory(custom, Null, 2) }.exceptionOrNull()
        assertEquals("old prefix unreadable", legacy?.message)
        assertEquals(legacy?.javaClass, candidate?.javaClass)
        assertEquals(legacy?.message, candidate?.message)
    }
}
