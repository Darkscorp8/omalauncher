package dev.omalauncher.widgets.lang

import dev.omalauncher.widgets.market.Review
import dev.omalauncher.widgets.market.Share
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FunctionTest {
    private fun resolver(map: Map<String, String>) =
        ModuleResolver { name ->
            map[name]?.let { ResolvedModule(name, "components/$name.owl", it) }
        }

    private fun compile(
        src: String,
        modules: Map<String, String> = emptyMap(),
        language: String = "en",
    ): Program = Compiler.compile(src, language, resolver(modules))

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

    private fun host(
        slots: Map<Int, Value> = emptyMap(),
        budget: Budget = Budget(),
    ): Host =
        object : Host {
            private val values = slots.toMutableMap()

            override fun read(slot: Int): Value = values[slot] ?: Null

            override fun write(
                slot: Int,
                value: Value,
            ) {
                values[slot] = value
            }

            override fun theme(name: String): Int? = null

            override fun time(): Double = 0.0

            override fun atomic(statements: () -> Unit) = statements()

            override fun act(
                name: String,
                args: List<Value>,
            ) {}

            override val budget: Budget = budget
        }

    private fun evalLet(
        p: Program,
        name: String,
        h: Host = host(),
    ): Value {
        val idx = p.globals.indexOfFirst { it.name == name }
        val g = p.globals[idx] as Global.Let
        return h.budget.eval(g.value, Env.root(h))
    }

    @Test fun localFunctionsFoldConstantsHandleNullAndReadDynamicValues() {
        val p =
            compile(
                """
                widget "test" {
                  meta { owl: 32; mix: 1 }
                  state count = 3
                  fn zero() = 42
                  fn pct(part, total) = total ? round(part / total * 100) : 0
                  fn safeLabel(v) = v ?? "none"
                  fn scaled(x) = pct(x, 10) + count
                  let c = pct(3, 4) + zero()
                  let d = scaled(2)
                  let n = safeLabel(null)
                  Text { text: "${'$'}{c}:${'$'}{d}:${'$'}{n}" }
                }
                """.trimIndent(),
            )
        assertEquals(Num(117.0), evalLet(p, "c"))
        assertEquals(Str("none"), evalLet(p, "n"))

        val stateSlot = p.globals.indexOfFirst { it.name == "count" }
        assertEquals(Num(23.0), evalLet(p, "d", host(mapOf(stateSlot to Num(3.0)))))
        assertEquals(Num(29.0), evalLet(p, "d", host(mapOf(stateSlot to Num(9.0)))))
    }

    @Test fun argumentsEvaluateOncePerCallAndChargeCallerBudget() {
        val p =
            compile(
                """
                widget "test" {
                  meta { owl: 32; mix: 1 }
                  state n = 5
                  fn quad(x) = x + x + x + x
                  fn bump(v) = v + 1
                  let res = quad(bump(n))
                  Text { text: "${'$'}{res}" }
                }
                """.trimIndent(),
            )
        val stateSlot = p.globals.indexOfFirst { it.name == "n" }
        val tight = host(mapOf(stateSlot to Num(5.0)), Budget(limit = 2))
        assertEquals(Num(24.0), evalLet(p, "res", tight))

        val tooTight = host(mapOf(stateSlot to Num(5.0)), Budget(limit = 1))
        val err =
            runCatching { evalLet(p, "res", tooTight) }.exceptionOrNull()
        assertTrue(err is WidgetError)

        val deep =
            compile(
                """
                widget "deep" {
                  meta { owl: 32; mix: 1 }
                  state n = 1
                  fn f0(x) = x + n
                  fn f1(x) = f0(x) + f0(x)
                  fn f2(x) = f1(x) + f1(x)
                  fn f3(x) = f2(x) + f2(x)
                  fn f4(x) = f3(x) + f3(x)
                  let out = map(range(200), i => f4(i))
                  Text { text: "${'$'}{len(out)}" }
                }
                """.trimIndent(),
            )
        val nSlot = deep.globals.indexOfFirst { it.name == "n" }
        val deepErr =
            runCatching { evalLet(deep, "out", host(mapOf(nSlot to Num(1.0)), Budget(limit = 1000))) }.exceptionOrNull()
        assertTrue(deepErr is WidgetError)
        assertTrue(deepErr?.message?.contains("too much work") == true)
    }

    @Test fun lexicalScopeDoesNotCaptureCallerLocalsOrLeakModuleInternals() {
        val leakLoop =
            failMessage(
                """
                widget "test" {
                  meta { owl: 32; mix: 1 }
                  fn readLoop() = item
                  Column {
                    for item in [1, 2] {
                      Text { text: "${'$'}{readLoop()}" }
                    }
                  }
                }
                """.trimIndent(),
            )
        assertTrue(leakLoop, leakLoop.contains("unknown name 'item'"))

        val modLeak =
            failMessage(
                """
                widget "test" {
                  meta { owl: 32; mix: 1 }
                  import bad from "m"
                  state x = 1
                  Text { text: "${'$'}{bad()}" }
                }
                """.trimIndent(),
                mapOf("m" to "export fn bad() = x"),
            )
        assertTrue(modLeak, modLeak.contains("can't read 'x' from the widget"))
    }

    @Test fun rejectsCollisionsDuplicatesArityNamedArgsAndOldOwlLevel() {
        val dupFn = failMessage("widget { meta { owl: 32; mix: 1 }; fn f(a) = a; fn f(b) = b; Text { text: \"x\" } }")
        assertTrue(dupFn, dupFn.contains("already declared"))

        val dupParam = failMessage("widget { meta { owl: 32; mix: 1 }; fn f(a, a) = a; Text { text: \"${'$'}{f(1, 2)}\" } }")
        assertTrue(dupParam, dupParam.contains("duplicate parameter 'a'"))

        val shadowBuiltin = failMessage("widget { meta { owl: 32; mix: 1 }; fn len(x) = x; Text { text: \"x\" } }")
        assertTrue(shadowBuiltin, shadowBuiltin.contains("built-in"))

        val shadowLet = failMessage("widget { meta { owl: 32; mix: 1 }; let x = 1; fn x() = 2; Text { text: \"x\" } }")
        assertTrue(shadowLet, shadowLet.contains("already declared"))

        val badArity = failMessage("widget { meta { owl: 32; mix: 1 }; fn f(a, b) = a + b; Text { text: \"${'$'}{f(1)}\" } }")
        assertTrue(badArity, badArity.contains("takes 2 arguments, not 1"))

        val namedArg = failMessage("widget { meta { owl: 32; mix: 1 }; fn f(a) = a; Text { text: \"${'$'}{f(a: 1)}\" } }")
        assertTrue(namedArg, namedArg.contains("takes no named arguments"))

        val oldLevel = failMessage("widget { meta { owl: 30 }; fn f(a) = a; Text { text: \"${'$'}{f(1)}\" } }")
        assertTrue(oldLevel, oldLevel.contains("mix 1"))

        val trAndMapKey =
            compile(
                """
                widget "ok" {
                  meta { owl: 32; mix: 1 }
                  strings { en { greet: who => "hi ${'$'}{who}" } }
                  fn greet(who) = "fn ${'$'}{who}"
                  let cfg = { fn: [1, 2] }
                  Text { text: "${'$'}{str.greet("a")}:${'$'}{greet("b")}:${'$'}{len(cfg.fn)}" }
                }
                """.trimIndent(),
            )
        assertNotNull(trAndMapKey)
    }

    @Test fun rejectsDirectAndIndirectRecursionWithDefinitionAndCallerLines() {
        val direct =
            failMessage(
                """
                widget "rec" {
                  meta { owl: 32; mix: 1 }
                  fn f(x) = x > 0 ? f(x - 1) : 0
                  Text { text: "${'$'}{f(3)}" }
                }
                """.trimIndent(),
            )
        assertTrue(direct, direct.contains("recursive function call"))
        assertTrue(direct, direct.contains("line 3"))

        val indirect =
            failMessage(
                """
                widget "rec" {
                  meta { owl: 32; mix: 1 }
                  fn a(x) = b(x)
                  fn b(x) = c(x)
                  fn c(x) = a(x)
                  Text { text: "${'$'}{a(1)}" }
                }
                """.trimIndent(),
            )
        assertTrue(indirect, indirect.contains("recursive function call"))
        assertTrue(indirect, indirect.contains("a (line 3 -> called at line 3) -> b (line 4 -> called at line 4) -> c (line 5 -> called at line 5) -> a (line 3)"))
    }

    @Test fun disallowsSideEffectsAndSecretsInFunctions() {
        val randInFn = failMessage("widget { meta { owl: 32; mix: 1 }; fn r() = random(); Text { text: \"${'$'}{r()}\" } }")
        assertTrue(randInFn, randInFn.contains("random()"))

        val secretInFn =
            failMessage(
                """
                widget "sec" {
                  meta { owl: 32; mix: 1 }
                  state token = null secret
                  fn leak() = token
                  Text { text: "${'$'}{leak()}" }
                }
                """.trimIndent(),
            )
        assertTrue(secretInFn, secretInFn.contains("secret"))
    }

    @Test fun twoWidgetsShareModuleHelperAndLinkedAgreesWithStandaloneBundle() {
        val modules =
            mapOf(
                "units" to
                    """
                    fn clampPct(v) = clamp(round(v), 0, 100)
                    export fn formatPct(part, total) = total > 0 ? "${'$'}{clampPct(part / total * 100)}%" : "0%"
                    export component PctText(label, part, total) {
                      Text { text: "${'$'}{label}: ${'$'}{formatPct(part, total)}" }
                    }
                    """.trimIndent(),
            )

        val w1Src =
            """
            widget "cpu" {
              meta { owl: 32; mix: 1 }
              import formatPct as pctLabel from "units"
              state used = 3
              let out = pctLabel(used, 4)
              Text { text: out }
            }
            """.trimIndent()
        val w2Src =
            """
            widget "mem" {
              meta { owl: 32; mix: 1 }
              import PctText from "units"
              state used = 1
              fn clampPct(v) = v
              let out = clampPct(9)
              Column {
                PctText { label: "ram"; part: used; total: 4 }
                Text { text: "${'$'}{out}" }
              }
            }
            """.trimIndent()

        val w1Linked = compile(w1Src, modules)
        assertEquals(Str("75%"), evalLet(w1Linked, "out", host(mapOf(w1Linked.globals.indexOfFirst { it.name == "used" } to Num(3.0)))))

        val w1Bundled = Share.bundle(w1Src, resolver(modules))
        val w1Standalone = Compiler.compile(w1Bundled.text)
        assertEquals(
            evalLet(w1Linked, "out", host(mapOf(w1Linked.globals.indexOfFirst { it.name == "used" } to Num(3.0)))),
            evalLet(w1Standalone, "out", host(mapOf(w1Standalone.globals.indexOfFirst { it.name == "used" } to Num(3.0)))),
        )

        val w2Linked = compile(w2Src, modules)
        val w2Bundled = Share.bundle(w2Src, resolver(modules))
        val w2Standalone = Compiler.compile(w2Bundled.text)
        assertEquals(Num(9.0), evalLet(w2Linked, "out"))
        assertEquals(Num(9.0), evalLet(w2Standalone, "out"))

        val privErr = failMessage("widget { meta { owl: 32; mix: 1 }; import clampPct from \"units\"; Text { text: \"x\" } }", modules)
        assertTrue(privErr, privErr.contains("private; mark it: export fn clampPct"))

        val bundledWithMeta =
            """
            widget "cpu" {
              meta { owl: 32; mix: 1; description: "CPU usage percentage widget"; version: "1.0"; license: "MIT"; category: "system" }
              import formatPct from "units"
              state used = 3
              Text { text: formatPct(used, 4) }
            }
            """.trimIndent()
        val review = Review("widgets/test/cpu/widget.owl", Share.bundle(bundledWithMeta, resolver(modules)).text)
        assertNull(review.errors.firstOrNull())
    }
}
