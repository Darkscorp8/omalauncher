package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityPreparedTest {
    private val kinds = listOf("widget", "app", "face", "panel", "keybar", "strip", "wallpaper")

    private fun target(name: String, text: String, prior: PriorCompatibility? = null) =
        CompatibilityTarget("$name.owl", text.toByteArray(), prior)

    private fun widget(name: String, body: String = "Text { text: \"ok\" }") =
        target(name, """widget "$name" { meta { owl: 35; mix: 7 } $body }""")

    private fun signature(e: CompatibilityEntry) =
        listOf(e.name, e.kind, e.status, e.compilerLevel, e.sourceSha256, e.dependencyDigests, e.declaredLevel, e.location, e.message, e.repair, e.warnings)

    @Test
    fun allKindsHaveRootProvenanceAndReuseExactly() {
        val targets = kinds.map { kind -> target(kind, """$kind "$kind" { meta { owl: 35; mix: 7 } Text { text: "ok" } }""") }
        val programs = HashMap<String, Program>()
        val first = CompatibilityChecker.check(targets, language = "en", onCompiled = { name, program -> programs[name] = program })
        assertTrue(first.failures.joinToString { "${it.name}: ${it.message}" }, first.ok)
        assertEquals(kinds.size, programs.size)
        for (t in targets) {
            val p = programs.getValue(t.name)
            assertEquals(sha256Hex(t.bytes), p.rootSourceSha256)
            assertEquals("en", p.compilationLanguage)
            assertEquals(Compiler.IDENTITY, p.compilationCompiler)
        }
        val calls = mutableListOf<String>()
        val again = CompatibilityChecker.check(targets, language = "en", prepared = programs, onCompiled = { name, _ -> calls += name })
        assertEquals(first.entries.map(::signature), again.entries.map(::signature))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun rawSourceLanguageAndTransitiveImportMustMatch() {
        val source = widget("a", """import Card from "card" Card {}""")
        val other = widget("b")
        var leaf = """export component Leaf { Text { text: "one" } }"""
        val resolver = ModuleResolver { name ->
            when (name) {
                "card" -> ResolvedModule(name, "card.owl", """import Leaf from "leaf" export component Card { Leaf {} }""")
                "leaf" -> ResolvedModule(name, "leaf.owl", leaf)
                else -> null
            }
        }
        val programs = HashMap<String, Program>()
        val before = CompatibilityChecker.check(listOf(source, other), resolver, "en", onCompiled = { name, program -> programs[name] = program })
        assertTrue(before.failures.joinToString { it.message.orEmpty() }, before.ok)
        assertEquals(setOf("card", "leaf"), programs.getValue(source.name).dependencies.keys)
        val calls = mutableListOf<String>()
        fun run(targets: List<CompatibilityTarget>, language: String): CompatibilityReport {
            calls.clear()
            return CompatibilityChecker.check(targets, resolver, language, prepared = programs, onCompiled = { name, _ -> calls += name })
        }
        assertTrue(run(listOf(source, other), "en").ok)
        assertTrue(calls.isEmpty())
        val edited = widget("b", """Text { text: "changed" }""")
        assertTrue(run(listOf(source, edited), "en").ok)
        assertEquals(listOf(other.name), calls)
        leaf = """export component Leaf { Text { text: "two" } }"""
        val after = run(listOf(source, other), "en")
        assertTrue(after.ok)
        assertEquals(listOf(source.name), calls)
        assertNotEquals(before.entries[0].dependencyDigests, after.entries[0].dependencyDigests)
        assertEquals(CompatibilityChecker.check(listOf(source, other), resolver, "en").entries.map(::signature), after.entries.map(::signature))
        assertTrue(run(listOf(source, other), "ru").ok)
        assertEquals(listOf(source.name, other.name), calls)
        leaf = """export component Another { Text { text: "gone" } }"""
        val failed = run(listOf(source, other), "en")
        assertFalse(failed.ok)
        assertEquals(CompatibilityStatus.MISSING_DEPENDENCY, failed.entries.first().status)
        assertEquals(CompatibilityChecker.check(listOf(source, other), resolver, "en").entries.map(::signature), failed.entries.map(::signature))
    }

    @Test
    fun wallpaperImportsRemainInvalidatable() {
        val source = target("wall", """wallpaper "wall" { meta { owl: 35; mix: 7 } import Card from "card" Card {} }""")
        var mod = """export component Card { Text { text: "one" } }"""
        val resolver = ModuleResolver { n -> if (n == "card") ResolvedModule(n, "card.owl", mod) else null }
        val programs = HashMap<String, Program>()
        val first = CompatibilityChecker.check(listOf(source), resolver, "en", onCompiled = { name, program -> programs[name] = program })
        assertTrue(first.failures.joinToString { it.message.orEmpty() }, first.ok)
        assertTrue(programs.getValue(source.name).dependencies.containsKey("card"))
        mod = """export component Another { Text { text: "gone" } }"""
        val next = CompatibilityChecker.check(listOf(source), resolver, "en", prepared = programs)
        assertEquals(CompatibilityStatus.MISSING_DEPENDENCY, next.entries.single().status)
    }

    @Test
    fun preparedProgramsDoNotBypassLimitsOrWrongSourceFailures() {
        val a = widget("a")
        val b = widget("b")
        val programs = mapOf(a.name to Compiler.compile(a.bytes.decodeToString(), "en"), b.name to Compiler.compile(b.bytes.decodeToString(), "en"))
        val calls = mutableListOf<String>()
        val capped = CompatibilityChecker.check(listOf(a, b), language = "en", limits = CompatibilityLimits(maxFiles = 1), prepared = programs, onCompiled = { name, _ -> calls += name })
        assertTrue(capped.truncated)
        assertEquals(CompatibilityStatus.OK, capped.entries[0].status)
        assertEquals(CompatibilityStatus.SKIPPED_BUDGET, capped.entries[1].status)
        val oversized = CompatibilityChecker.check(listOf(a, b), language = "en", limits = CompatibilityLimits(maxBytesPerFile = 1), prepared = programs)
        assertTrue(oversized.entries.all { it.status == CompatibilityStatus.SKIPPED_BUDGET })
        val total = CompatibilityChecker.check(listOf(a, b), language = "en", limits = CompatibilityLimits(maxTotalBytes = a.bytes.size.toLong()), prepared = programs)
        assertEquals(CompatibilityStatus.SKIPPED_BUDGET, total.entries[1].status)
        var now = 0L
        val timed = CompatibilityChecker.check(listOf(a, b), language = "en", limits = CompatibilityLimits(timeoutMs = 1, clock = { now += 2_000_000; now }), prepared = programs)
        assertTrue(timed.timedOut)
        assertTrue(timed.entries.all { it.status == CompatibilityStatus.SKIPPED_BUDGET })
        assertTrue(calls.isEmpty())
        val broken = widget("a", """Text { unknown_prop: 1 }""")
        val regression = CompatibilityTarget(a.name, broken.bytes, PriorCompatibility(sha256Hex(broken.bytes), true))
        val checked = CompatibilityChecker.check(listOf(regression, b), language = "en", prepared = programs)
        assertEquals(CompatibilityStatus.REGRESSION, checked.entries[0].status)
        assertEquals(CompatibilityStatus.OK, checked.entries[1].status)
        assertEquals(CompatibilityChecker.check(listOf(regression, b), language = "en").entries.map(::signature), checked.entries.map(::signature))
        val renamed = CompatibilityTarget("new.owl", a.bytes)
        val current = CompatibilityChecker.check(listOf(renamed), language = "en", prepared = programs)
        assertEquals(listOf("new.owl"), current.entries.map { it.name })
    }

    @Test
    fun cachedAndUncachedProgramsProduceTheSameReport() {
        val a = widget("a")
        val cache = CompileCache()
        val expected = CompatibilityChecker.check(listOf(a), language = "en")
        val seen = HashMap<String, Program>()
        val checked = CompatibilityChecker.check(listOf(a), language = "en", cache = cache, onCompiled = { n, p -> seen[n] = p })
        assertEquals(expected.entries.map(::signature), checked.entries.map(::signature))
        assertEquals(0L, cache.programHits)
        val p = cache.compile(a.bytes.decodeToString(), "en")
        assertTrue(p === seen[a.name])
        val skipped = CompatibilityChecker.check(listOf(a), language = "en", cache = cache, prepared = seen, onCompiled = { _, _ -> error("should reuse") })
        assertEquals(checked.entries.map(::signature), skipped.entries.map(::signature))
    }
}
