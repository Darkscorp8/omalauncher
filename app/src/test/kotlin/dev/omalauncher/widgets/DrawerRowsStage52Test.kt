package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class DrawerRowsStage52Test {
    private data class Item(val id: String, val value: Int)
    private data class Out(val input: Item, val ordinal: Int)

    private class Harness {
        val old = OldDrawerRows<Item, Out>()
        val new = DrawerRows<Item, Out>()
        var oldBuild = 0
        var newBuild = 0
        var previous: Pair<List<Out>,List<Out>>? = null

        fun render(items: List<Item>, fail: Pair<String, Int>? = null): Pair<List<Out>,List<Out>>? {
            val aTrace = mutableListOf<String>()
            val bTrace = mutableListOf<String>()
            fun tap(trace: MutableList<String>, what: String, i: Int, value: Item): Item {
                trace += "$what:$i:$value"
                if (fail == what to i) error("fail:$what:$i")
                return value
            }
            var ai = 0
            var bi = 0
            val a = runCatching {
                old.render(items, { tap(aTrace, "key", ai, it).id }, { tap(aTrace, "field", ai++, it) }) {
                    Out(tap(aTrace, "build", ai - 1, it), ++oldBuild)
                }
            }
            val b = runCatching {
                new.render(items, { tap(bTrace, "key", bi, it).id }, { tap(bTrace, "field", bi++, it) }) {
                    Out(tap(bTrace, "build", bi - 1, it), ++newBuild)
                }
            }
            assertEquals(aTrace,bTrace)
            assertEquals(a.exceptionOrNull()?.message,b.exceptionOrNull()?.message)
            assertEquals(oldBuild,newBuild)
            val av = a.getOrNull() ?: return null
            val bv = b.getOrThrow()
            assertEquals(av,bv)
            previous?.let { (pa,pb) ->
                val mapA = pa.associateBy { it.ordinal }
                val mapB = pb.associateBy { it.ordinal }
                for(i in av.indices) assertEquals(av[i] === mapA[av[i].ordinal],bv[i] === mapB[bv[i].ordinal])
                assertNotSame(pa,av)
                assertNotSame(pb,bv)
            }
            previous = av to bv
            return previous
        }
    }

    @Test fun stableSparseAndReorderedDuplicatesPreserveReadOrderAndRowIdentity() {
        val h=Harness()
        val base=List(1000){ Item("app$it",0) }
        h.render(base)
        h.render(base)
        h.render(base)
        val sparse=base.toMutableList().also { it[10]=it[10].copy(value=1); it[999]=it[999].copy(value=2) }
        h.render(sparse)
        h.render(sparse)
        h.render(sparse)
        val duplicate=sparse.toMutableList().also { it[100]=it[10].copy(value=3); it[990]=it[10] }
        h.render(duplicate)
        h.render(duplicate)
        h.render(sparse)
        h.render(sparse.reversed())
        h.render(sparse.take(31))
        h.render(sparse)
        h.render(emptyList())
        h.render(sparse)
    }

    @Test fun failedFieldReadAndBuildDoNotPublishStagedRows() {
        val h=Harness()
        val base=MutableList(64){Item("app$it",0)}
        repeat(3){h.render(base)}
        val changed=base.map { it.copy(value=1) }
        for (fail in listOf("key","field","build")) {
            for(i in base.indices) base[i]=changed[i]
            h.render(base, fail to 63)
            for(i in base.indices) base[i]=base[i].copy(value=0)
            h.render(base)
        }
        val changedOrder=changed.toMutableList().also { val temp=it[25]; it[25]=it[26]; it[26]=temp }
        for (fail in listOf("key","field","build")) {
            for(i in base.indices) base[i]=changedOrder[i]
            h.render(base, fail to 63)
            for(i in base.indices) base[i]=Item("app$i",0)
            h.render(base)
        }
    }

    @Test fun randomVariableSizesAndKeyCollisions() {
        val h=Harness()
        val random=Random(891)
        var rows=List(100){Item("app$it",0)}
        repeat(5000) {
            rows=when(random.nextInt(8)){
                0->rows
                1->if(rows.isEmpty())rows else rows.toMutableList().also { val i=random.nextInt(it.size); it[i]=it[i].copy(value=random.nextInt()) }
                2->rows.shuffled(random)
                3->rows.dropLast(random.nextInt(rows.size+1))
                4->rows + Item("app${random.nextInt(200)}",random.nextInt())
                5->List(random.nextInt(130)){Item("app$it",random.nextInt(3))}
                6->List(random.nextInt(130)){Item("app${random.nextInt(200)}",random.nextInt(4))}
                else->rows.map{it.copy(value=0)}
            }
            h.render(rows)
        }
    }

    @Test fun sameReferenceKeyMutationFallbackHandlesLateDuplicateAndRemovals() {
        val h=Harness()
        val base=MutableList(64){Item("app$it",0)}
        repeat(3){h.render(base)}
        base[0]=base[0].copy(value=99)
        base[63]=base[0].copy(value=42)
        h.render(base)
        h.render(base)
        base[63]=Item("app63",0)
        repeat(3){h.render(base)}
        base.removeAt(63)
        h.render(base)
        base.add(Item("app63",3))
        h.render(base)
    }

    @Test fun returnedListRemainsIndependentOfFutureRenders() {
        val rows=DrawerRows<Item,Out>()
        val items=List(64){Item("app$it",0)}
        val first=rows.render(items,Item::id,{it}){Out(it,0)}
        val snapshot=first.toList()
        @Suppress("UNCHECKED_CAST")
        (first as MutableList<Out>).clear()
        val next=rows.render(items,Item::id,{it}){error("should reuse previous rows")}
        assertEquals(snapshot,next)
    }
}

private class OldDrawerRows<K, V : Any> {
    private var previous = emptyMap<String, Pair<K, V>>()

    fun <T> render(
        items: List<T>,
        key: (T) -> String,
        fields: (T) -> K,
        build: (K) -> V,
    ): List<V> {
        val next = HashMap<String, Pair<K, V>>(items.size)
        val result = items.map { item ->
            val id = key(item)
            val input = fields(item)
            val row = previous[id]?.takeIf { it.first == input } ?: (input to build(input))
            next[id] = row
            row.second
        }
        previous = next
        return result
    }
}
