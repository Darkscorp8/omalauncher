package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompatibilityCheckTest {
    @Test
    fun acceptsOldLevelsAndResolvedComponentsWithoutSideEffects() {
        val resolver =
            ModuleResolver { name ->
                if (name == "badge") {
                    ResolvedModule(
                        "badge",
                        "components/badge.owl",
                        """
                        export component Badge(label: text) {
                            Text { text: label }
                        }
                        """.trimIndent(),
                    )
                } else {
                    null
                }
            }
        val legacy = """widget "legacy" { Text { text: "ok" } }"""
        val modular =
            """
            widget "mod" {
                meta { owl: 32; mix: 1 }
                import Badge from "badge"
                source s = cmd("echo should-not-run")
                Badge { label: s ?? "hi" }
            }
            """.trimIndent()
        val report =
            CompatibilityChecker.check(
                listOf(
                    CompatibilityTarget("legacy.owl", legacy.toByteArray()),
                    CompatibilityTarget("mod.owl", modular.toByteArray()),
                ),
                modules = resolver,
            )
        assertTrue(report.failures.joinToString { "${it.name}: ${it.status} ${it.message}" }, report.ok)
        assertEquals(2, report.entries.size)
        assertEquals(1, report.entries[0].declaredLevel)
        assertEquals(32, report.entries[1].declaredLevel)
        assertTrue(report.entries[1].dependencyDigests.containsKey("badge"))
    }

    @Test
    fun classifiesUnsupportedLevelAndMissingDependencies() {
        val tooNew = """widget "future" { meta { owl: ${Compiler.LEVEL + 1} } Text { text: "hi" } }"""
        val missingMod = """widget "broken" { meta { owl: 32; mix: 1 } import Foo from "missing_mod" Foo {} }"""
        val partialMod =
            ModuleResolver { name ->
                if (name == "present") {
                    ResolvedModule("present", "components/present.owl", "export component A { Text { text: \"a\" } }")
                } else {
                    null
                }
            }
        val missingSym = """widget "sym" { meta { owl: 32; mix: 1 } import Missing from "present" Missing {} }"""
        val healthy = """widget "good" { Text { text: "ok" } }"""

        val report =
            CompatibilityChecker.check(
                listOf(
                    CompatibilityTarget("future.owl", tooNew.toByteArray()),
                    CompatibilityTarget("broken.owl", missingMod.toByteArray()),
                    CompatibilityTarget("sym.owl", missingSym.toByteArray()),
                    CompatibilityTarget("good.owl", healthy.toByteArray()),
                ),
                modules = partialMod,
            )

        assertFalse(report.ok)
        assertEquals(CompatibilityStatus.UNSUPPORTED_LEVEL, report.entries[0].status)
        assertTrue(report.entries[0].repair.orEmpty().contains("Update the launcher"))
        assertEquals(CompatibilityStatus.MISSING_DEPENDENCY, report.entries[1].status)
        assertTrue(report.entries[1].repair.orEmpty().contains("missing_mod"))
        assertEquals(CompatibilityStatus.MISSING_DEPENDENCY, report.entries[2].status)
        assertTrue(report.entries[2].repair.orEmpty().contains("Missing"))
        assertEquals(CompatibilityStatus.OK, report.entries[3].status)
    }

    @Test
    fun classifiesPreExistingFailureVsRegressionAndComparesCompilers() {
        val badSrc = """widget "bad" { Text { unknown_prop: 1 } }""".toByteArray()
        val badSha = sha256Hex(badSrc)

        val report =
            CompatibilityChecker.check(
                listOf(
                    CompatibilityTarget("pre.owl", badSrc, PriorCompatibility(badSha, ok = false, compiler = "owl 30")),
                    CompatibilityTarget("reg.owl", badSrc, PriorCompatibility(badSha, ok = true, compiler = "owl 30")),
                    CompatibilityTarget("fresh.owl", badSrc, null),
                ),
            )

        assertEquals(CompatibilityStatus.PRE_EXISTING_FAILURE, report.entries[0].status)
        assertEquals(CompatibilityStatus.REGRESSION, report.entries[1].status)
        assertEquals(CompatibilityStatus.COMPILE_ERROR, report.entries[2].status)
        assertNotNull(report.entries[1].location)

        val baseline =
            CompatibilityReport(
                compilerLevel = 30,
                compilerIdentity = "owl 30",
                entries =
                    listOf(
                        CompatibilityEntry("reg.owl", OwlKind.Widget, CompatibilityStatus.OK, 30, badSha, emptyMap(), 1, null, null, null, emptyList(), 1),
                        CompatibilityEntry("pre.owl", OwlKind.Widget, CompatibilityStatus.COMPILE_ERROR, 30, badSha, emptyMap(), 1, "pre.owl:1:1", "err", null, emptyList(), 1),
                    ),
                timedOut = false,
                truncated = false,
                elapsedMs = 2,
            )
        val cmp = CompatibilityChecker.compare(baseline, report)
        assertEquals(listOf("reg.owl"), cmp.regressions.map { it.name })
        assertEquals(2, cmp.preExistingFailures.size)
    }

    @Test
    fun boundsLargeInstallationsAndTimeouts() {
        val okBytes = """widget "w" { Text { text: "ok" } }""".toByteArray()
        val many = (1..20).map { CompatibilityTarget("w$it.owl", okBytes) }
        val capped = CompatibilityChecker.check(many, limits = CompatibilityLimits(maxFiles = 5))
        assertTrue(capped.truncated)
        assertEquals(5, capped.entries.count { it.status == CompatibilityStatus.OK })
        assertEquals(15, capped.entries.count { it.status == CompatibilityStatus.SKIPPED_BUDGET })

        var now = 0L
        val timed =
            CompatibilityChecker.check(
                many,
                limits =
                    CompatibilityLimits(
                        timeoutMs = 10L,
                        clock = {
                            now += 6_000_000L
                            now
                        },
                    ),
            )
        assertTrue(timed.timedOut)
        assertTrue(timed.entries.any { it.status == CompatibilityStatus.SKIPPED_BUDGET })
    }
}
