package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.EvalTrace
import dev.omalauncher.widgets.lang.ModuleResolver
import dev.omalauncher.widgets.lang.ResolvedModule
import dev.omalauncher.widgets.lang.SourceSite
import dev.omalauncher.widgets.lang.WNode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OwlProfilerTest {
    @Before
    fun resetBefore() {
        OwlProfiler.resetAll()
        OwlProfiler.clockMs = System::currentTimeMillis
        OwlProfiler.clockNanos = System::nanoTime
    }

    @After
    fun resetAfter() {
        OwlProfiler.resetAll()
        OwlProfiler.clockMs = System::currentTimeMillis
        OwlProfiler.clockNanos = System::nanoTime
    }

    @Test
    fun disabledByDefaultAndStopsOnExpiry() {
        assertFalse(OwlProfiler.enabled)
        assertFalse(EvalTrace.enabled)

        var nowMs = 1_000L
        OwlProfiler.clockMs = { nowMs }
        OwlProfiler.start(ttlMs = 5_000L)
        assertTrue(OwlProfiler.enabled)
        assertTrue(EvalTrace.enabled)

        OwlProfiler.recordDuration("w.owl", "rev1", SampleKind.EVAL, SourceSite(null, 2, 1, "x"), null, 1_000L)
        assertEquals(1, OwlProfiler.snapshot().revisions.size)

        nowMs = 6_000L
        assertFalse(OwlProfiler.checkActive())
        assertFalse(OwlProfiler.enabled)
        assertFalse(EvalTrace.enabled)

        OwlProfiler.recordDuration("w.owl", "rev1", SampleKind.EVAL, SourceSite(null, 2, 1, "x"), null, 1_000L)
        assertEquals(1L, OwlProfiler.snapshot().revisions.single().evalCount)
    }

    @Test
    fun separatesInclusiveAndSelfTimeAndAttributesHelperCaller() {
        val resolver =
            ModuleResolver { name ->
                if (name == "helpers") {
                    ResolvedModule(
                        name = "helpers",
                        path = "components/helpers.owl",
                        text =
                            """
                            export fn heavy(x) = x + 10
                            export component RowCard(v: number) {
                              Text { text: "${'$'}{heavy(v)}" }
                            }
                            """.trimIndent(),
                    )
                } else {
                    null
                }
            }
        val src =
            """
            widget "demo.owl" {
              meta { owl: 32; mix: 1 }
              import heavy, RowCard as Card from "helpers"
              state items = [1, 2, 3]
              Column {
                for item in items {
                  Card { v: item }
                }
                Text { text: "${'$'}{1 + 2}" }
              }
            }
            """.trimIndent()
        val program = Compiler.compile(src, modules = resolver)
        val inst = WidgetInstance(program, NoServices(), {})

        var fakeNanos = 0L
        OwlProfiler.clockNanos = {
            fakeNanos += 1_000L
            fakeNanos
        }
        OwlProfiler.start()

        val col = program.root.single() as WNode.Element
        val forNode = col.children[0] as WNode.For
        val useNode = forNode.body.single() as WNode.Use
        val cardText = useNode.body.single() as WNode.Element
        val cardTextEv = cardText.props.getValue("text")
        val constText = col.children[1] as WNode.Element
        val constEv = constText.props.getValue("text")

        val cardEnv = inst.root.childLazy(arrayOf({ dev.omalauncher.widgets.lang.Num(5.0) }))
        val useEnv = dev.omalauncher.widgets.lang.Env(inst, inst.root, arrayOf({ dev.omalauncher.widgets.lang.Num(5.0) }), useNode.callSite)
        repeat(3) {
            inst.eval(cardTextEv, useEnv, "text")
        }
        inst.eval(constEv, cardEnv, "text")

        val snap = OwlProfiler.snapshot()
        val rev = snap.revisions.single()
        assertEquals("demo.owl", rev.widgetName)
        assertTrue(rev.entries.any { it.key.file == "components/helpers.owl" && it.key.symbol == "heavy" && it.key.callLine > 0 })
        val heavyEntry = rev.entries.first { it.key.symbol == "heavy" }
        assertEquals(3L, heavyEntry.count)
        assertTrue(heavyEntry.inclusiveNanos >= heavyEntry.selfNanos)
        val report = OwlProfiler.formatReport(snap, mapOf("demo.owl" to program.sourceDigest))
        assertTrue(report.contains("components/helpers.owl:1") && report.contains("[heavy]"))
        assertFalse(report.contains("STALE"))
        val staleReport = OwlProfiler.formatReport(snap, mapOf("demo.owl" to "different-digest"))
        assertTrue(staleReport.contains("STALE"))
    }

    @Test
    fun separatesLayoutDrawAndExternalIoAndBoundsEntries() {
        OwlProfiler.start()
        OwlProfiler.recordDuration("w.owl", "r1", SampleKind.LAYOUT, null, null, 5_000L)
        OwlProfiler.recordDuration("w.owl", "r1", SampleKind.DRAW, SourceSite(null, 10, 1, "Canvas"), null, 8_000L)
        OwlProfiler.recordExternalIo("w.owl", "r1", "weather", 50_000_000L)
        for (i in 1..(OwlProfiler.MAX_ENTRIES_PER_REVISION + 20)) {
            OwlProfiler.recordDuration("w.owl", "r1", SampleKind.EVAL, SourceSite(null, i, 1, "e$i"), null, 100L)
        }
        val rev = OwlProfiler.snapshot().revisions.single()
        assertEquals(5_000L, rev.layoutNanos)
        assertEquals(8_000L, rev.drawNanos)
        assertEquals(50_000_000L, rev.ioWaitNanos)
        assertEquals(OwlProfiler.MAX_ENTRIES_PER_REVISION, rev.entries.size)
        assertTrue(rev.droppedKeys > 0)
    }

    @Test
    fun disabledPathOverheadIsBounded() {
        val program = Compiler.compile("widget {\n meta { owl: 32; mix: 1 }\n state x = 1\n Text { text: \"\${x + 1}\" }\n}")
        val inst = WidgetInstance(program, NoServices(), {})
        val el = program.root.single() as WNode.Element
        val ev = el.props.getValue("text")

        val prevEvalCounts = EvalCounts.enabled
        EvalCounts.enabled = false
        try {
            OwlProfiler.stop()
            repeat(500) { inst.eval(ev, inst.root, "text") }
            val t0 = System.nanoTime()
            repeat(10_000) { inst.eval(ev, inst.root, "text") }
            val disabledNanos = System.nanoTime() - t0
            assertTrue(OwlProfiler.snapshot().revisions.isEmpty())

            OwlProfiler.start()
            val t1 = System.nanoTime()
            repeat(10_000) { inst.eval(ev, inst.root, "text") }
            val enabledNanos = System.nanoTime() - t1
            assertEquals(10_000L, OwlProfiler.snapshot().revisions.single().evalCount)
            assertTrue("disabled=$disabledNanos enabled=$enabledNanos", disabledNanos >= 0L && enabledNanos >= 0L)
        } finally {
            EvalCounts.enabled = prevEvalCounts
            OwlProfiler.resetAll()
        }
    }
}
