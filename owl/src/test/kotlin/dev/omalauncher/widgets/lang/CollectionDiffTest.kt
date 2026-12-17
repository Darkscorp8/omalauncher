package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionDiffTest {
    private fun row(
        id: String,
        label: String,
    ) = Obj(mapOf("id" to Str(id), "label" to Str(label)))

    private fun rows(n: Int) = List(n) { i -> row("r$i", "row $i") }

    @Test fun initialAndUnchangedSkipKeyEvaluations() {
        val list = rows(100)
        var evals = 0
        val init =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                evals++
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INITIAL, init.kind)
        assertEquals(100, evals)
        assertEquals("0:r0", init.snapshot.resolvedKeys[0])
        assertEquals("0:r99", init.snapshot.resolvedKeys[99])

        evals = 0
        val same =
            KeyedListDiffer.update(init.snapshot, rows(100), WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                evals++
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.UNCHANGED, same.kind)
        assertEquals(0, evals)
        assertTrue(same.removedKeys.isEmpty())
    }

    @Test fun oneFieldEditEvaluatesOnlyChangedRowKey() {
        val list = rows(100)
        val init =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }

        val edited = list.toMutableList()
        edited[42] = row("r42", "changed")
        var evals = 0
        val res =
            KeyedListDiffer.update(init.snapshot, edited, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                evals++
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INCREMENTAL, res.kind)
        assertEquals(1, evals)
        assertEquals(init.snapshot.resolvedKeys, res.snapshot.resolvedKeys)
        assertTrue(res.removedKeys.isEmpty())
    }

    @Test fun insertionAndReorderReuseUnchangedItemKeys() {
        val list = rows(100)
        val init =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_ONLY, "") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }

        val inserted = listOf(row("new", "head")) + list
        var evals = 0
        val insRes =
            KeyedListDiffer.update(init.snapshot, inserted, WNode.KeyPurity.ITEM_ONLY, "") { _, v ->
                evals++
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INCREMENTAL, insRes.kind)
        assertEquals(1, evals)
        assertEquals("new", insRes.snapshot.resolvedKeys[0])
        assertEquals("r0", insRes.snapshot.resolvedKeys[1])
        assertTrue(insRes.removedKeys.isEmpty())

        val swapped = list.toMutableList()
        swapped[10] = swapped[20].also { swapped[20] = swapped[10] }
        evals = 0
        val swapRes =
            KeyedListDiffer.update(init.snapshot, swapped, WNode.KeyPurity.ITEM_ONLY, "") { _, v ->
                evals++
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INCREMENTAL, swapRes.kind)
        assertEquals(0, evals)
        assertEquals("r20", swapRes.snapshot.resolvedKeys[10])
        assertEquals("r10", swapRes.snapshot.resolvedKeys[20])
        assertTrue(swapRes.removedKeys.isEmpty())
    }

    @Test fun deletionReportsRemovedKey() {
        val list = rows(10)
        val init =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        val filtered = list.filterIndexed { i, _ -> i != 3 && i != 7 }
        val res =
            KeyedListDiffer.update(init.snapshot, filtered, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INCREMENTAL, res.kind)
        assertEquals(setOf("0:r3", "0:r7"), res.removedKeys)
        assertEquals(8, res.snapshot.resolvedKeys.size)
    }

    @Test fun duplicateKeysKeepRemainingEqualRowIdentityWhenEarlierDuplicateIsDeleted() {
        val first = row("dup", "first")
        val second = row("dup", "second")
        val third = row("other", "third")
        val init =
            KeyedListDiffer.update(null, listOf(first, second, third), WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(listOf("0:dup", "0:dup#1", "0:other"), init.snapshot.resolvedKeys)

        val afterDelete =
            KeyedListDiffer.update(init.snapshot, listOf(second, third), WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.INCREMENTAL, afterDelete.kind)
        assertEquals(listOf("0:dup#1", "0:other"), afterDelete.snapshot.resolvedKeys)
        assertEquals(setOf("0:dup"), afterDelete.removedKeys)

        val afterSwap =
            KeyedListDiffer.update(init.snapshot, listOf(second, first, third), WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(listOf("0:dup#1", "0:dup", "0:other"), afterSwap.snapshot.resolvedKeys)
    }

    @Test fun largeReplacementFallsBackAboveCrossoverAndBoundsIndex() {
        val list = rows(20)
        val init =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        val replaced = List(20) { i -> row("x$i", "new $i") }
        val res =
            KeyedListDiffer.update(init.snapshot, replaced, WNode.KeyPurity.ITEM_ONLY, "0:") { _, v ->
                ((v as Obj).fields["id"]!!).toString()
            }
        assertEquals(DiffKind.REPLACE, res.kind)
        assertEquals(20, res.removedKeys.size)

        val bounded =
            KeyedListDiffer.update(
                init.snapshot,
                rows(20),
                WNode.KeyPurity.ITEM_ONLY,
                "0:",
                evalKey = { _, v -> ((v as Obj).fields["id"]!!).toString() },
                maxIndexEntries = 10,
            )
        assertEquals(DiffKind.UNCHANGED, bounded.kind)

        val edited = list.toMutableList().also { it[0] = row("r0", "changed") }
        val overBound =
            KeyedListDiffer.update(
                init.snapshot,
                edited,
                WNode.KeyPurity.ITEM_ONLY,
                "0:",
                evalKey = { _, v -> ((v as Obj).fields["id"]!!).toString() },
                maxIndexEntries = 10,
            )
        assertEquals(DiffKind.REPLACE, overBound.kind)
    }

    @Test fun itemAndIndexAndGeneralPuritiesBehaveSafely() {
        val list = rows(5)
        val initIdx =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.ITEM_AND_INDEX, "") { i, v ->
                "${(v as Obj).fields["id"]}:$i"
            }
        val moved = list.drop(1)
        var evals = 0
        val resIdx =
            KeyedListDiffer.update(initIdx.snapshot, moved, WNode.KeyPurity.ITEM_AND_INDEX, "") { i, v ->
                evals++
                "${(v as Obj).fields["id"]}:$i"
            }
        assertEquals(4, evals)
        assertEquals(DiffKind.REPLACE, resIdx.kind)

        var ext = "a"
        val initGen =
            KeyedListDiffer.update(null, list, WNode.KeyPurity.GENERAL, "") { _, v ->
                "$ext:${(v as Obj).fields["id"]}"
            }
        ext = "b"
        evals = 0
        val resGen =
            KeyedListDiffer.update(initGen.snapshot, list, WNode.KeyPurity.GENERAL, "") { _, v ->
                evals++
                "$ext:${(v as Obj).fields["id"]}"
            }
        assertEquals(5, evals)
        assertEquals(DiffKind.REPLACE, resGen.kind)
    }

    @Test fun compilerClassifiesForKeyPurity() {
        val src =
            """
            widget {
                meta { owl: 32; mix: 1 }
                state prefix = "p"
                state rows = [{ id: "1" }]
                fn mk(x) = x
                component ItemRow(r) { Text { text: r.id } }
                Column {
                    for r, i in rows key r.id { ItemRow { r: r } }
                    for r, i in rows key r.id + "-" + i { Text { text: r.id } }
                    for r, i in rows key prefix + r.id { Text { text: r.id } }
                    for r, i in rows key mk(r.id) { Text { text: r.id } }
                }
            }
            """.trimIndent()
        val p = Compiler.compile(src)
        val col = p.root.single() as WNode.Element
        val fors = col.children.filterIsInstance<WNode.For>()
        assertEquals(4, fors.size)
        assertEquals(WNode.KeyPurity.ITEM_ONLY, fors[0].keyPurity)
        assertEquals(WNode.KeyPurity.ITEM_AND_INDEX, fors[1].keyPurity)
        assertEquals(WNode.KeyPurity.GENERAL, fors[2].keyPurity)
        assertEquals(WNode.KeyPurity.GENERAL, fors[3].keyPurity)
    }
}
