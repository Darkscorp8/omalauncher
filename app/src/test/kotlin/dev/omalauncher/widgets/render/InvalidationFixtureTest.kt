package dev.omalauncher.widgets.render

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.DiffKind
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.KeyedListDiffer
import dev.omalauncher.widgets.lang.KeyedListSnapshot
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.runtime.EvalCounts
import dev.omalauncher.widgets.runtime.NoServices
import dev.omalauncher.widgets.runtime.OwlProfiler
import dev.omalauncher.widgets.runtime.WidgetInstance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class InvalidationFixtureTest {
    private class Mirror(private val inst: WidgetInstance) {
        val out = sortedMapOf<String, String>()
        var derivedRuns = 0L
        private val memo = HashMap<List<Any>, Any>()

        private fun <T> derive(calc: () -> T) =
            derivedStateOf(structuralEqualityPolicy()) {
                derivedRuns++
                calc()
            }

        fun render(nodes: List<WNode>) {
            out.clear()
            all(nodes, inst.root, "")
        }

        private fun all(
            nodes: List<WNode>,
            env: Env,
            at: String,
        ) = nodes.forEachIndexed { i, n -> one(n, env, "$at/$i") }

        @Suppress("UNCHECKED_CAST")
        private fun <T : Any> memo(
            vararg key: Any,
            make: () -> T,
        ): T = memo.getOrPut(key.toList(), make) as T

        private fun one(
            n: WNode,
            env: Env,
            at: String,
        ) {
            when (n) {
                is WNode.Element -> {
                    val vis = n.props["visible"]
                    if (vis != null) {
                        val visible =
                            if (vis.const != null) {
                                vis.const!!.truthy
                            } else {
                                val s = memo(n, env, "visible") { derive { inst.eval(vis, env, "visible").truthy } }
                                out["$at.visible"] = s.value.toString()
                                s.value
                            }
                        if (!visible) return
                    }
                    for ((name, ev) in n.props) {
                        if (name == "visible" || ev.const != null) continue
                        val s = memo(n, env, name) { derive { inst.eval(ev, env, name) } }
                        out["$at.$name"] = s.value.toString()
                    }
                    all(n.children, env, at)
                }
                is WNode.If -> {
                    val c = memo(n, env, "if") { derive { inst.eval(n.cond, env, "if").truthy } }
                    all(if (c.value) n.then else n.orElse, env, at)
                }
                is WNode.For -> {
                    val list = memo(n, env, "for") { derive { inst.eval(n.list, env, "for") } }
                    val items = Builtins.iterable(list.value)
                    val snapshot =
                        if (n.key == null) {
                            val raw = List(items.size) { it.toString() }
                            KeyedListSnapshot(items, raw, raw, null)
                        } else {
                            val holder = memo(n, env, "forHolder") { arrayOfNulls<KeyedListSnapshot>(1) }
                            val diff =
                                KeyedListDiffer.update(holder[0], items, n.keyPurity, "") { i, v ->
                                    inst.eval(n.key!!, env.child(v, Num(i.toDouble())), "for key").toString()
                                }
                            holder[0] = diff.snapshot
                            diff.snapshot
                        }
                    snapshot.items.forEachIndexed { i, v ->
                        val k = snapshot.resolvedKeys[i]
                        val item = memo(n, env, "item", k) { mutableStateOf<Value>(v, structuralEqualityPolicy()) }
                        item.value = v
                        val index = memo(n, env, "index", k) { mutableStateOf<Value>(Num(i.toDouble()), structuralEqualityPolicy()) }
                        index.value = Num(i.toDouble())
                        val child = memo(n, env, "env", k) { env.childLazy(arrayOf<() -> Value>({ item.value }, { index.value })) }
                        all(n.body, child, "$at/$i")
                    }
                }
                is WNode.Lets -> {
                    val frame =
                        memo(n, env, "lets") {
                            lateinit var f: Env
                            val states = n.values.map { ev -> derive { inst.eval(ev, f, "let") } }
                            f = env.childLazy(Array(states.size) { i -> { states[i].value } })
                            f
                        }
                    all(n.children, frame, at)
                }
                is WNode.Use -> {
                    val vis = n.wrapper["visible"]
                    if (vis != null) {
                        val visible =
                            if (vis.const != null) {
                                vis.const!!.truthy
                            } else {
                                val s = memo(n, env, "wrapper:visible") { derive { inst.eval(vis, env, "visible").truthy } }
                                out["$at.visible"] = s.value.toString()
                                s.value
                            }
                        if (!visible) return
                    }
                    for ((name, ev) in n.wrapper) {
                        if (name == "visible" || ev.const != null) continue
                        val s = memo(n, env, "wrapper:$name") { derive { inst.eval(ev, env, name) } }
                        out["$at.$name"] = s.value.toString()
                    }
                    val inner =
                        memo(n, env, "use") {
                            Env(inst, inst.root, Array(n.args.size) { i -> { inst.eval(n.args[i], env, "${n.component} parameter") } }, n.callSite)
                        }
                    all(n.body, inner, at)
                }
                is WNode.Draw -> {}
            }
        }
    }

    private class Run(
        val evaluations: Long,
        val derived: Long,
        val changed: Int,
        val out: Map<String, String>,
    )

    private fun build(
        src: String,
        before: (WidgetInstance) -> Unit = {},
    ): Pair<WidgetInstance, Mirror> {
        val errors = ArrayList<String>()
        val inst = WidgetInstance(Compiler.compile(src), NoServices(), { errors += it })
        before(inst)
        assertTrue(errors.toString(), errors.isEmpty())
        return inst to Mirror(inst).also { it.render(inst.program.root) }
    }

    private fun incremental(
        name: String,
        src: String,
        change: (WidgetInstance) -> Unit,
    ): Run {
        val (inst, mirror) = build(src)
        val first = mirror.out.toMap()
        val evaluated = inst.evaluations
        val derived = mirror.derivedRuns
        change(inst)
        mirror.render(inst.program.root)
        val run = Run(inst.evaluations - evaluated, mirror.derivedRuns - derived, mirror.out.count { (k, v) -> first[k] != v }, mirror.out.toMap())
        val fresh = build(src, change).second.out
        assertEquals("$name: output after the change differs from a fresh render", fresh, run.out)
        println("INVALIDATION $name evaluations=${run.evaluations} derivedRuns=${run.derived} changedOutputs=${run.changed} outputs=${run.out.size}")
        return run
    }

    private fun cells(n: Int) = (0 until n).joinToString(", ") { "\"s$it\"" }

    private val sharedCells =
        "widget {\n meta { owl: 30 }\n state cells = [${cells(100)}]\n Column {\n" + (0 until 100).joinToString("\n") { "Text { text: cells[$it] }" } + "\n}\n}"

    private val perCell =
        "widget {\n meta { owl: 30 }\n" + (0 until 100).joinToString("\n") { "state c$it = \"s$it\"" } + "\nColumn {\n" +
            (0 until 100).joinToString("\n") { "Text { text: c$it }" } + "\n}\n}"

    private val fields = (0 until 200).joinToString(", ") { "f$it: 0" }

    private val largeObject =
        "widget {\n meta { owl: 30 }\n state data = { $fields }\n Column {\n" + (0 until 100).joinToString("\n") { "Text { text: data.f$it }" } + "\n}\n}"

    private val keyedRows =
        "widget {\n meta { owl: 30 }\n state rows = [" +
            (0 until 100).joinToString(", ") { "{ id: \"r$it\", label: \"row $it\" }" } +
            "]\n Column {\n for r, i in rows key r.id {\n Text { text: r.label }\n }\n }\n}"

    private val component =
        "widget {\n meta { owl: 30 }\n state data = { ${(0 until 50).joinToString(", ") { "v$it: 0" }} }\n" +
            "component Stat(label, value) { Text { text: label + \": \" + value } }\n Column {\n" +
            (0 until 50).joinToString("\n") { "Stat { label: \"s$it\"; value: data.v$it }" } + "\n}\n}"

    private val componentStates =
        "widget {\n meta { owl: 30 }\n" + (0 until 50).joinToString("\n") { "state v$it = 0" } + "\n" +
            "component Stat(label, value) { Text { text: label + \": \" + value } }\n Column {\n" +
            (0 until 50).joinToString("\n") { "Stat { label: \"s$it\"; value: v$it }" } + "\n}\n}"

    private val timed =
        "widget {\n meta { owl: 30 }\n Column {\n" + (0 until 50).joinToString("\n") { "Text { text: time }" } + "\n}\n}"

    @Before fun countingOn() {
        EvalCounts.enabled = true
    }

    private fun setCell(
        inst: WidgetInstance,
        index: Int,
        value: String,
    ) {
        val current = (inst.read(0) as Lst).items
        inst.setState("cells", Lst(current.mapIndexed { i, v -> if (i == index) Str(value) else v }))
    }

    @Test fun anUnchangedValueEvaluatesNothing() {
        val run = incremental("large object, same value written", largeObject) { it.setState("data", it.read(0)) }
        assertEquals(0L, run.derived)
        assertEquals(0L, run.evaluations)
        assertEquals(0, run.changed)
    }

    @Test fun oneCellOfASharedListReevaluatesEveryReader() {
        val run = incremental("static grid, one value in a shared list", sharedCells) { setCell(it, 42, "changed") }
        assertEquals(100L, run.derived)
        assertEquals(100L, run.evaluations)
        assertEquals(1, run.changed)
    }

    @Test fun oneCellOfItsOwnStateReevaluatesOnlyItself() {
        val run = incremental("static grid, one value in its own state", perCell) { it.setState("c42", Str("changed")) }
        assertEquals(1L, run.derived)
        assertEquals(1L, run.evaluations)
        assertEquals(1, run.changed)
    }

    @Test fun aFieldNobodyReadsDoesNotReevaluateStableReaders() {
        val run =
            incremental("large object, a field no Text reads", largeObject) { inst ->
                val data = inst.read(0) as Obj
                inst.setState("data", Obj(data.fields + ("f150" to Num(1.0))))
            }
        assertEquals(0L, run.derived)
        assertEquals(0L, run.evaluations)
        assertEquals(0, run.changed)
    }

    @Test fun oneFieldOfALargeObjectReevaluatesOnlyItsReader() {
        val run =
            incremental("large object, one read field", largeObject) { inst ->
                val data = inst.read(0) as Obj
                inst.setState("data", Obj(data.fields + ("f42" to Num(1.0))))
            }
        assertEquals(1L, run.derived)
        assertEquals(1L, run.evaluations)
        assertEquals(1, run.changed)
    }

    @Test fun oneRowOfAKeyedListReevaluatesThatRowAndItsKeyOnly() {
        val run =
            incremental("keyed list, one row changed", keyedRows) { inst ->
                val rows = (inst.read(0) as Lst).items
                inst.setState("rows", Lst(rows.mapIndexed { i, r -> if (i == 42) Obj(mapOf("id" to Str("r42"), "label" to Str("changed"))) else r }))
            }
        assertEquals(2L, run.derived)
        assertEquals(1L + 1L + 1L, run.evaluations)
        assertEquals(1, run.changed)
    }

    @Test fun reorderedKeyedRowsKeepTheirStateAndOnlyMoveOutput() {
        val run =
            incremental("keyed list, two rows swapped", keyedRows) { inst ->
                val rows = (inst.read(0) as Lst).items.toMutableList()
                rows[10] = rows[20].also { rows[20] = rows[10] }
                inst.setState("rows", Lst(rows))
            }
        assertEquals(1L, run.derived)
        assertEquals(1L, run.evaluations)
        assertEquals(2, run.changed)
    }

    @Test fun oneParameterOfARepeatedComponentFromASharedObject() {
        val run =
            incremental("component, parameter read from a shared object", component) { inst ->
                val data = inst.read(0) as Obj
                inst.setState("data", Obj(data.fields + ("v7" to Num(1.0))))
            }
        assertEquals(1L, run.derived)
        assertEquals(3L, run.evaluations)
        assertEquals(1, run.changed)
    }

    @Test fun oneParameterOfARepeatedComponentFromItsOwnState() {
        val run = incremental("component, parameter from its own state", componentStates) { it.setState("v7", Num(1.0)) }
        assertEquals(1L, run.derived)
        assertEquals(3L, run.evaluations)
        assertEquals(1, run.changed)
    }

    private fun media(position: Int, track: String = "song"): Value =
        Obj(mapOf(
            "available" to TRUE,
            "playing" to TRUE,
            "title" to Str(track),
            "artist" to Str("artist"),
            "album" to Str("album"),
            "app" to Str("player"),
            "package" to Str("test.player"),
            "position" to Num(position.toDouble()),
            "duration" to Num(180.0),
            "art" to dev.omalauncher.widgets.lang.Null,
            "canSeek" to FALSE,
            "speed" to Num(1.0),
            "actions" to Lst(emptyList()),
        ))

    private fun writeMedia(inst: WidgetInstance, position: Int, track: String = "song") {
        val slot = inst.program.globals.indexOfFirst { it.name == "m" }
        inst.write(slot, media(position, track))
    }

    @Test fun aPositionTickDoesNotReevaluateDirectStableSourceReaders() {
        val src = """
            widget {
              meta { owl: 35 }
              source m = android.media
              Column {
                Text { text: m.title }
                Text { text: m.artist }
                Text { text: m.duration }
                Text { text: m.position }
              }
            }
        """.trimIndent()
        val (inst, mirror) = build(src) { writeMedia(it, 0) }
        val beforeEval = inst.evaluations
        val beforeDerived = mirror.derivedRuns
        repeat(100) {
            writeMedia(inst, it + 1)
            mirror.render(inst.program.root)
        }
        assertEquals(100L, inst.evaluations - beforeEval)
        assertEquals(100L, mirror.derivedRuns - beforeDerived)
        assertEquals(build(src) { writeMedia(it, 100) }.second.out, mirror.out)
        writeMedia(inst, 100, "next song")
        mirror.render(inst.program.root)
        assertEquals(build(src) { writeMedia(it, 100, "next song") }.second.out, mirror.out)
    }

    @Test fun theShippedNowPlayingKeepsExactOutputDuringPositionUpdates() {
        val file = File("src/main/assets/widgets/examples/97-now-playing.owl").let {
            if (it.isFile) it else File("app/src/main/assets/widgets/examples/97-now-playing.owl")
        }
        val src = file.readText()
        val (inst, mirror) = build(src) { writeMedia(it, 0) }
        val beforeEval = inst.evaluations
        val beforeDerived = mirror.derivedRuns
        repeat(30) {
            writeMedia(inst, it + 1)
            mirror.render(inst.program.root)
        }
        val fresh = build(src) { writeMedia(it, 30) }.second.out
        assertEquals(fresh, mirror.out)
        println("INVALIDATION shipped now playing: 30 position ticks evaluations=${inst.evaluations - beforeEval} derivedRuns=${mirror.derivedRuns - beforeDerived} outputs=${mirror.out.size}")
    }

    @Test fun timeReadersAllRecomputeOnEachFrame() {
        val run = incremental("time-driven text, 50 readers", timed) { it.time = 1.0 }
        assertEquals(50L, run.derived)
        assertEquals(50L, run.evaluations)
        assertEquals(50, run.changed)
    }

    private fun tappedGrid(body: String) =
        "widget {\n meta { owl: 32; mix: 1 }\n state cells = [${cells(100)}]\n onTap: { $body }\n Column {\n" +
            (0 until 100).joinToString("\n") { "Text { text: cells[$it] }" } + "\n}\n}"

    @Test fun anAtomicBlockCostsWhatAPlainWriteCosts() {
        val plain = incremental("shared list, one cell written by a handler", tappedGrid("cells = set(cells, 42, \"changed\")")) { it.tap() }
        val atomic = incremental("shared list, one cell written in an atomic block", tappedGrid("atomic { cells = set(cells, 42, \"changed\") }")) { it.tap() }
        assertEquals(100L, atomic.derived)
        assertEquals(plain.derived, atomic.derived)
        assertEquals(plain.evaluations, atomic.evaluations)
        assertEquals(plain.changed, atomic.changed)
        assertEquals(1, atomic.changed)
    }

    @Test fun withCountingOffTheOutputIsTheSame() {
        val on = incremental("counting on, large object", largeObject) { it.setState("data", Obj(((it.read(0) as Obj).fields + ("f42" to Num(1.0))))) }
        EvalCounts.enabled = false
        try {
            val (inst, mirror) = build(largeObject)
            inst.setState("data", Obj((inst.read(0) as Obj).fields + ("f42" to Num(1.0))))
            mirror.render(inst.program.root)
            assertEquals(on.out, mirror.out.toMap())
            assertEquals(0L, inst.evaluations)
        } finally {
            EvalCounts.enabled = true
        }
    }

    @Test fun profileFixtureReportAttributesComponentCalls() {
        OwlProfiler.resetAll()
        OwlProfiler.start()
        try {
            val (inst, mirror) = build(componentStates)
            inst.setState("v7", Num(1.0))
            mirror.render(inst.program.root)
            val snap = OwlProfiler.snapshot()
            val report = OwlProfiler.formatReport(snap, mapOf(inst.program.name to inst.program.sourceDigest))
            println(report)
            assertTrue(report.contains("evals="))
            assertTrue(report.contains("<-"))
        } finally {
            OwlProfiler.resetAll()
        }
    }

    @Test fun hiddenIfBranchDoesNoWorkUntilShown() {
        val src =
            "widget {\n meta { owl: 30 }\n state show = false\n state x = 1\n let derived = x * 10 + 1\n" +
                " Column {\n if show { Text { text: derived } }\n }\n}"
        val (inst, mirror) = build(src)
        val before = inst.evaluations
        inst.setState("x", Num(2.0))
        mirror.render(inst.program.root)
        inst.setState("x", Num(3.0))
        mirror.render(inst.program.root)
        assertEquals(0L, inst.evaluations - before)
        inst.setState("show", dev.omalauncher.widgets.lang.TRUE)
        mirror.render(inst.program.root)
        assertEquals("31", mirror.out["/0/0/0.text"])
    }

    @Test fun hiddenVisibleElementAndComponentWrapperSkipEvaluations() {
        val src =
            "widget {\n meta { owl: 30 }\n state show = false\n state x = 1\n" +
                " component Card(v) { Text { text: v * 2 } }\n" +
                " Column {\n" +
                "  Box { visible: show; background: x; Text { text: x + 1 } }\n" +
                "  Card { visible: show; background: x; v: x + 2 }\n" +
                " }\n}"
        val (inst, mirror) = build(src)
        val before = inst.evaluations
        inst.setState("x", Num(5.0))
        mirror.render(inst.program.root)
        assertEquals(0L, inst.evaluations - before)
        inst.setState("show", dev.omalauncher.widgets.lang.TRUE)
        mirror.render(inst.program.root)
        assertEquals("6", mirror.out["/0/0/0.text"])
        assertEquals("14", mirror.out["/0/1/0.text"])
    }

    @Test fun handlerReadsHiddenLetOnDemand() {
        val src =
            "widget {\n meta { owl: 30 }\n state show = false\n state x = 2\n state out = 0\n" +
                " let hidden = x * 100\n onTap: { out = hidden }\n" +
                " Column {\n if show { Text { text: hidden } }\n Text { text: out }\n }\n}"
        val (inst, mirror) = build(src)
        inst.setState("x", Num(7.0))
        mirror.render(inst.program.root)
        assertEquals("0", mirror.out["/0/1.text"])
        inst.tap()
        mirror.render(inst.program.root)
        assertEquals("700", mirror.out["/0/1.text"])
    }

    @Test fun nestedConditionsAndRapidTogglesMatchFreshRender() {
        val src =
            "widget {\n meta { owl: 30 }\n state a = false\n state b = false\n state x = 1\n" +
                " let inner = x * 3\n" +
                " Column {\n if a { if b { Text { text: inner } } }\n }\n}"
        val (inst, mirror) = build(src)
        val steps = listOf(
            { inst.setState("x", Num(2.0)) },
            { inst.setState("a", dev.omalauncher.widgets.lang.TRUE) },
            { inst.setState("x", Num(4.0)) },
            { inst.setState("b", dev.omalauncher.widgets.lang.TRUE) },
            { inst.setState("b", dev.omalauncher.widgets.lang.FALSE) },
            { inst.setState("x", Num(9.0)) },
            { inst.setState("b", dev.omalauncher.widgets.lang.TRUE) },
        )
        for (step in steps) {
            step()
            mirror.render(inst.program.root)
        }
        assertEquals("27", mirror.out["/0/0/0/0.text"])
    }

    @Test fun closedScreenSkipsScreenLetsUntilOpened() {
        val src =
            "widget {\n meta { owl: 30 }\n state x = 1\n let onlyScreen = x * 50\n" +
                " Column { Text { text: \"home\" } }\n" +
                " screen { Column { Text { text: onlyScreen } } }\n}"
        val (inst, mirror) = build(src)
        val before = inst.evaluations
        inst.setState("x", Num(4.0))
        mirror.render(inst.program.root)
        assertEquals(0L, inst.evaluations - before)
        val screenMirror = Mirror(inst)
        screenMirror.render(inst.program.screen!!)
        assertEquals("200", screenMirror.out["/0/0.text"])
    }
}
