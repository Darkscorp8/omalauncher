package dev.omalauncher.widgets.lang

import dev.omalauncher.widgets.market.Review
import dev.omalauncher.widgets.market.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ModuleTest {
    private fun resolver(map: Map<String, String>) =
        ModuleResolver { name ->
            map[name]?.let { ResolvedModule(name, "components/$name.owl", it) }
        }

    private fun compile(
        src: String,
        modules: Map<String, String> = emptyMap(),
    ): Program = Compiler.compile(src, "en", resolver(modules))

    private fun failMessage(
        src: String,
        modules: Map<String, String> = emptyMap(),
    ): String {
        val err =
            try {
                compile(src, modules)
                throw AssertionError("expected CompileError")
            } catch (e: CompileError) {
                e
            }
        return Source(src).format(err)
    }

    @Test fun step0StatExtractsCleanlyWithDefaultsAliasAndLoop() {
        val statModule = """
            export component Stat(glyph, label, value, tint = foreground) {
              Row {
                gap: 10
                align: center
                padding: [10, 8]
                border: 1
                borderColor: alpha(muted, 0.3)
                Text { text: glyph; font: icon; fontSize: 22; color: tint; width: 28; align: center }
                Column {
                  gap: 0
                  weight: 1
                  Text { text: label; style: label; color: muted; maxLines: 1 }
                  Text { text: value; style: body; maxLines: 1 }
                }
              }
            }
        """.trimIndent()
        val p =
            compile(
                """
                widget "weather" {
                  meta { owl: 32; mix: 1 }
                  import Stat as Metric from "weather"
                  let items = [{k: "a", v: "1"}, {k: "b", v: "2"}]
                  Column {
                    Metric { glyph: "x"; label: "pressure"; value: "1012" }
                    for it in items key it.k {
                      Metric { glyph: "y"; label: it.k; value: it.v; tint: accent }
                    }
                  }
                }
                """.trimIndent(),
                mapOf("weather" to statModule),
            )
        assertTrue(p.dependencies.containsKey("weather"))
        val col = p.root.single() as WNode.Element
        assertEquals(2, col.children.size)
        val firstUse = col.children[0] as WNode.Use
        assertEquals("Metric", firstUse.component)
        assertEquals(Col("foreground", 0xff888888.toInt()), firstUse.args[3].const)
    }

    @Test fun step0MeterBindsPrivateLineIsolatedFromCallerLine() {
        val sysModule = """
            component Line(key, value, size = 10, keyWidth = 56) {
              Row {
                gap: 6
                Text { text: key; fontSize: size; font: mono; color: accent; width: keyWidth; maxLines: 1 }
                Text { text: value; fontSize: size; font: mono; maxLines: 1; weight: 1 }
              }
            }

            export component Meter(label, used, total, tint = accent) {
              Column {
                gap: 3
                Line { key: label; value: total ? "${'$'}{used}/${'$'}{total}" : null; size: 13; keyWidth: 110 }
                Progress { value: total ? round(used / total * 100) : 0; color: tint }
              }
            }
        """.trimIndent()
        val p =
            compile(
                """
                widget "sys" {
                  meta { owl: 32; mix: 1 }
                  import Meter from "sys"
                  component Line(label) {
                    Text { text: label }
                  }
                  Column {
                    Line { label: "local" }
                    Meter { label: "mem"; used: 4; total: 8 }
                  }
                }
                """.trimIndent(),
                mapOf("sys" to sysModule),
            )
        val col = p.root.single() as WNode.Element
        val localLine = col.children[0] as WNode.Use
        assertEquals(1, localLine.args.size)
        val meter = col.children[1] as WNode.Use
        val meterCol = meter.body.single() as WNode.Element
        val privateLine = meterCol.children[0] as WNode.Use
        assertEquals(4, privateLine.args.size)
    }

    @Test fun step0FeedRejectsSilentCaptureAndSupportsCallerBoundEvent() {
        val badModule = """
            export component Feed(id, label) {
              Text {
                text: label
                borderColor: feed == id ? accent : muted
                onTap: feed = id
              }
            }
        """.trimIndent()
        val err =
            failMessage(
                """
                widget "w" {
                  meta { owl: 32; mix: 1 }
                  state feed = "wttr"
                  import Feed from "weather"
                  Feed { id: "wttr"; label: "wttr.in" }
                }
                """.trimIndent(),
                mapOf("weather" to badModule),
            )
        assertTrue(err, err.contains("components/weather.owl"))
        assertTrue(err, err.contains("can't"))

        val eventModule = """
            export component Feed(id, label, active = false, onSelect) {
              Text {
                text: label
                color: active ? accent : muted
                onTap: onSelect(id)
              }
            }
        """.trimIndent()
        val p =
            compile(
                """
                widget "w" {
                  meta { owl: 32; mix: 1 }
                  state feed = "wttr"
                  import Feed from "weather"
                  Row {
                    Feed { id: "wttr"; label: "wttr.in"; active: feed == "wttr"; onSelect: feed = value }
                    Feed { id: "open-meteo"; label: "open-meteo"; active: feed == "open-meteo"; onSelect: feed = value }
                  }
                }
                """.trimIndent(),
                mapOf("weather" to eventModule),
            )
        var slotValue: Value = Str("wttr")
        val host =
            object : Host {
                override val budget = Budget(10_000)
                override fun read(slot: Int) = slotValue
                override fun write(slot: Int, value: Value) {
                    slotValue = value
                }
                override fun theme(name: String): Int? = null
                override fun time() = 0.0
                override fun atomic(statements: () -> Unit) = statements()
                override fun act(name: String, args: List<Value>) {}
            }
        val row = p.root.single() as WNode.Element
        val secondFeed = row.children[1] as WNode.Use
        val rootEnv = Env.root(host)
        val innerEnv = Env(host, rootEnv, Array(secondFeed.args.size) { i -> { secondFeed.args[i](rootEnv) } })
        val text = secondFeed.body.single() as WNode.Element
        text.handlers["onTap"]!!.run(innerEnv, emptyList())
        assertEquals(Str("open-meteo"), slotValue)
    }

    @Test fun rejectsPrivateMissingCyclesPathEscapesAndOwnershipViolations() {
        val priv = failMessage("widget { meta { owl: 32; mix: 1 }; import Hidden from \"m\"; Hidden {} }", mapOf("m" to "component Hidden() { Text { text: \"x\" } }"))
        assertTrue(priv, priv.contains("private"))

        val missing = failMessage("widget { meta { owl: 32; mix: 1 }; import A from \"missing\"; A {} }")
        assertTrue(missing, missing.contains("can't find module 'missing'"))

        val cycle =
            failMessage(
                "widget { meta { owl: 32; mix: 1 }; import A from \"a\"; A {} }",
                mapOf(
                    "a" to "import B from \"b\"\nexport component A() { B {} }",
                    "b" to "import A from \"a\"\nexport component B() { A {} }",
                ),
            )
        assertTrue(cycle, cycle.contains("import cycle: a -> b -> a"))

        val escape = failMessage("widget { meta { owl: 32; mix: 1 }; import A from \"../secret\"; A {} }")
        assertTrue(escape, escape.contains("'..'"))

        val url = failMessage("widget { meta { owl: 32; mix: 1 }; import A from \"https://evil.com/a\"; A {} }")
        assertTrue(url, url.contains("URL"))

        val shadow = failMessage("widget { meta { owl: 32; mix: 1 }; import A as Text from \"m\"; Text { text: \"x\" } }", mapOf("m" to "export component A() { Box {} }"))
        assertTrue(shadow, shadow.contains("built-in node"))

        val actionInMod =
            failMessage(
                "widget { meta { owl: 32; mix: 1 }; import A from \"m\"; A {} }",
                mapOf("m" to "export component A() { Text { text: \"x\"; onTap: run(\"ls\") } }"),
            )
        assertTrue(actionInMod, actionInMod.contains("can't run 'run(...)'"))

        val stateInMod =
            failMessage(
                "widget { meta { owl: 32; mix: 1 }; import A from \"m\"; A {} }",
                mapOf("m" to "state x = 1\nexport component A() { Text { text: \"x\" } }"),
            )
        assertTrue(stateInMod, stateInMod.contains("only 'import', 'component' and 'fn'"))

        val oldLevel = failMessage("widget { meta { owl: 30 }; import A from \"m\"; A {} }", mapOf("m" to "export component A() { Text { text: \"x\" } }"))
        assertTrue(oldLevel, oldLevel.contains("mix 1"))
    }

    @Test fun fileModuleResolverBlocksEscapesAndLoadsInsideComponentsRoot() {
        val root = createTempDirectory("owl-mod-test").toFile()
        try {
            val compDir = File(root, "components").apply { mkdirs() }
            File(compDir, "stats.owl").writeText("export component Tag(t) { Text { text: t } }")
            File(root, "outside.owl").writeText("export component Bad() { Text { text: \"no\" } }")
            val res = FileModuleResolver(compDir)
            assertNotNull(res.resolve("stats"))
            assertNull(res.resolve("../outside"))
            assertNull(res.resolve("/outside"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun preparedFileResolverChecksThePathBeforeConsultingItsSource() {
        val root = createTempDirectory("owl-prepared-mod").toFile()
        try {
            val compDir = File(root, "components").apply { mkdirs() }
            val inside = File(compDir, "inside.owl").apply { writeText("export fn value() = 1") }
            val outside = File(root, "outside.owl").apply { writeText("export fn value() = 2") }
            val link = File(compDir, "linked.owl")
            try {
                java.nio.file.Files.createSymbolicLink(link.toPath(), inside.toPath())
            } catch (e: Exception) {
                org.junit.Assume.assumeNoException(e)
            }
            val payload = PreparedSourceBytes(inside.readBytes())
            var calls = 0
            val prepared = FileModuleResolver.fromPrepared(compDir) { calls++; payload }
            val first = prepared.resolve("linked")!!
            assertEquals(inside.readText(), first.text)
            assertEquals(sha256Hex(inside.readBytes()), first.digest)
            assertTrue(first.text === prepared.resolve("linked")!!.text)
            assertEquals(2, calls)
            java.nio.file.Files.delete(link.toPath())
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertNull(prepared.resolve("linked"))
            assertNull(prepared.resolve("../outside"))
            assertEquals(2, calls)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun preparedResolverAndCompatibilityDoNotTurnCancellationIntoMissingModule() {
        val root = createTempDirectory("owl-prepared-cancel").toFile()
        try {
            File(root, "m.owl").writeText("export fn value() = 1")
            val source = "widget { meta { owl: 32; mix: 1 }; import value from \"m\"; Text { text: value() } }"
            val resolver = FileModuleResolver.fromPrepared(root) { throw java.util.concurrent.CancellationException("pass stopped") }
            try {
                CompatibilityChecker.check(listOf(CompatibilityTarget("w.owl", PreparedSourceBytes(source.toByteArray()))), resolver, "en")
                fail("a cancelled pass became a compile report")
            } catch (e: java.util.concurrent.CancellationException) {
                assertEquals("pass stopped", e.message)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun extractorReportsHelpersAndCapturesAndSupportsRoundTripLocalCopy() {
        val meterWidget = """
            widget "sys" {
              meta { owl: 30 }
              component Line(key, value) {
                Row {
                  Text { text: key }
                  Text { text: value }
                }
              }
              component Meter(label, used, total) {
                Column {
                  Line { key: label; value: "${'$'}{used}/${'$'}{total}" }
                  Progress { value: used; max: total }
                }
              }
              Column {
                Line { key: "cpu"; value: "4" }
                Meter { label: "mem"; used: 4; total: 8 }
              }
            }
        """.trimIndent()
        val plan = ComponentExtractor.planExtraction(meterWidget, "Meter", "sys")
        assertTrue(plan.errors.joinToString(), plan.errors.isEmpty())
        assertEquals(listOf("Line"), plan.report.helpersToCopy)
        assertTrue(plan.report.helpersToMove.isEmpty())
        assertTrue(plan.updatedWidgetSrc!!.contains("import Meter from \"sys\""))
        assertTrue(plan.updatedWidgetSrc!!.contains("component Line("))
        assertTrue(!plan.updatedWidgetSrc!!.contains("component Meter("))
        assertTrue(plan.updatedModuleSrc!!.contains("component Line("))
        assertTrue(plan.updatedModuleSrc!!.contains("export component Meter("))

        val copyPlan =
            ComponentExtractor.planLocalCopy(
                plan.updatedWidgetSrc!!,
                "Meter",
                resolver(mapOf("sys" to plan.updatedModuleSrc!!)),
            )
        assertTrue(copyPlan.errors.joinToString(), copyPlan.errors.isEmpty())
        assertTrue(copyPlan.updatedWidgetSrc!!.contains("component Meter("))
        assertTrue(copyPlan.updatedWidgetSrc!!.contains("component Line2("))
        assertTrue(!copyPlan.updatedWidgetSrc!!.contains("import Meter"))
    }

    @Test fun extractionWritesOnlyTheLevelsTheWidgetNeeds() {
        val plain = """
            widget "sys" {
              component Line(key) {
                Text { text: key }
              }
              component Meter(label) {
                Row { Line { key: label } }
              }
              Column { Meter { label: "mem" } }
            }
        """.trimIndent()
        val plan = ComponentExtractor.planExtraction(plain, "Meter", "sys")
        assertTrue(plan.errors.joinToString(), plan.errors.isEmpty())
        assertTrue(plan.updatedWidgetSrc!!, plan.updatedWidgetSrc!!.contains("meta { mix: 1 }"))
        assertTrue(plan.updatedWidgetSrc!!, !plan.updatedWidgetSrc!!.contains("owl:"))
    }

    @Test fun extractionWritesMixThreeOnlyWhenTheComponentUsesALookName() {
        val look = """
            widget "sys" {
              component Look(label) {
                Row { Text { text: label }; Text { text: buttonStyle } }
              }
              Column { Look { label: "look" } }
            }
        """.trimIndent()
        val plan = ComponentExtractor.planExtraction(look, "Look", "sys")
        assertTrue(plan.errors.joinToString(), plan.errors.isEmpty())
        assertTrue(plan.updatedWidgetSrc!!.contains("meta { mix: 3 }"))
        assertTrue(!plan.updatedWidgetSrc!!.contains("owl:"))
    }

    @Test fun extractionWritesTheOwlLevelTheComponentNeeds() {
        val frame = """
            widget "sys" {
              component Frame(label) {
                Box { radius: screenRadius
                  Text { text: label }
                }
              }
              Column { Frame { label: "x" } }
            }
        """.trimIndent()
        val plan = ComponentExtractor.planExtraction(frame, "Frame", "sys")
        assertTrue(plan.errors.joinToString(), plan.errors.isEmpty())
        assertTrue(plan.updatedWidgetSrc!!, plan.updatedWidgetSrc!!.contains("owl: 31"))
        assertTrue(plan.updatedWidgetSrc!!, !plan.updatedWidgetSrc!!.contains("mix: 3"))
    }

    @Test fun extractionKeepsLevelsTheWidgetAlreadyDeclares() {
        val declared = """
            widget "sys" {
              meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }
              component Line(key) {
                Text { text: key }
              }
              component Meter(label) {
                Row { Line { key: label } }
              }
              Column { Meter { label: "mem" } }
            }
        """.trimIndent()
        val plan = ComponentExtractor.planExtraction(declared, "Meter", "sys")
        assertTrue(plan.errors.joinToString(), plan.errors.isEmpty())
        assertTrue(plan.updatedWidgetSrc!!.contains("meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }"))
    }

    @Test fun extractorRejectsCapturedStateAndSecretAndActions() {
        val feedWidget = """
            widget "w" {
              state feed = "wttr"
              state token = null secret
              component Feed(id, label) {
                Text {
                  text: label
                  color: feed == id ? accent : muted
                  onTap: feed = id
                }
              }
              component BadAction() {
                Text { text: "go"; onTap: run("true") }
              }
              component BadSecret() {
                Text { text: token == null ? "no" : "yes" }
              }
              Column {
                Feed { id: "a"; label: "a" }
                BadAction {}
                BadSecret {}
              }
            }
        """.trimIndent()
        val r1 = ComponentExtractor.analyzeExtraction(feedWidget, "Feed", "weather")
        assertTrue(!r1.canExtract)
        assertTrue(r1.captures.any { it.name == "feed" && it.write })

        val r2 = ComponentExtractor.analyzeExtraction(feedWidget, "BadAction", "weather")
        assertTrue(!r2.canExtract)
        assertTrue("run" in r2.actions)

        val r3 = ComponentExtractor.analyzeExtraction(feedWidget, "BadSecret", "weather")
        assertTrue(!r3.canExtract)
        assertTrue(r3.captures.any { it.name == "token" && it.secret })
    }

    @Test fun shareBundleProducesStandaloneWidgetAndReviewRejectsUnbundledImport() {
        val sysModule = """
            component Line(key, value) {
              Row { Text { text: key }; Text { text: value } }
            }
            export component Meter(label, used, total) {
              Column {
                Line { key: label; value: "${'$'}{used}/${'$'}{total}" }
                Progress { value: used; max: total }
              }
            }
        """.trimIndent()
        val linkedWidget = """
            widget "sys" {
              meta { owl: 32; mix: 1; description: "Memory and disk usage widget"; version: "1.0.0"; license: "MIT" }
              size: 3x2
              import Meter from "sys"
              Meter { label: "mem"; used: 4; total: 8 }
            }
        """.trimIndent()
        val unbundledReview = Review("widgets/you/sys/widget.owl", linkedWidget)
        assertTrue(unbundledReview.errors.any { it.contains("imports aren't available") })

        val bundled = Share.bundle(linkedWidget, resolver(mapOf("sys" to sysModule)))
        assertEquals(listOf("sys"), bundled.modules)
        assertTrue(!bundled.text.contains("import "))
        assertTrue(!bundled.text.contains("export "))
        Compiler.compile(bundled.text)
        val bundledReview = Review("widgets/you/sys/widget.owl", bundled.text)
        assertTrue(bundledReview.errors.joinToString(), bundledReview.errors.isEmpty())
    }

    @Test fun importedAndAliasedComponentsKeepParameterTypesAndExtraction() {
        val statsModule = """
            export component Gauge(label: text, amount: number, tint: color = accent) {
              Column {
                Text { text: label }
                Progress { value: amount; color: tint }
              }
            }
        """.trimIndent()
        val okWidget = """
            widget "ok" {
              meta { owl: 32; mix: 1 }
              import Gauge as UsageBar from "stats"
              UsageBar { label: "cpu"; amount: 42 }
            }
        """.trimIndent()
        Compiler.compile(okWidget, modules = resolver(mapOf("stats" to statsModule)))

        val badWidget = """
            widget "bad" {
              meta { owl: 32; mix: 1 }
              import Gauge as UsageBar from "stats"
              UsageBar { label: "cpu"; amount: "bad" }
            }
        """.trimIndent()
        val err =
            try {
                Compiler.compile(badWidget, modules = resolver(mapOf("stats" to statsModule)))
                error("expected CompileError")
            } catch (e: CompileError) {
                e
            }
        val formatted = Source(badWidget).format(err)
        assertTrue(formatted, formatted.startsWith("4:36:"))
        assertTrue(formatted, formatted.contains("components/stats.owl:1:37"))
        assertTrue(formatted, formatted.contains("expected number, got text"))

        val localWidget = """
            widget "extract-typed" {
              meta { owl: 32; mix: 1 }
              component Gauge(label: text, amount: number? = null) {
                Text { text: "${'$'}{label}:${'$'}{amount ?? 0}" }
              }
              Gauge { label: "cpu"; amount: 10 }
            }
        """.trimIndent()
        val extPlan = ComponentExtractor.planExtraction(localWidget, "Gauge", "stats")
        assertTrue(extPlan.errors.joinToString(), extPlan.errors.isEmpty())
        assertTrue(extPlan.updatedModuleSrc!!.contains("label: text, amount: number? = null"))

        val bundled = Share.bundle(okWidget, resolver(mapOf("stats" to statsModule)))
        assertTrue(bundled.text.contains("label: text, amount: number, tint: color = accent"))
        Compiler.compile(bundled.text)
    }
}
