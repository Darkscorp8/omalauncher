package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotMemberTest {
    private open class PlainHost : Host {
        val values = HashMap<Int, Value>()
        val reads = ArrayList<Int>()
        override fun read(slot: Int): Value {
            reads += slot
            return values[slot] ?: Null
        }
        override fun write(slot: Int, value: Value) {
            values[slot] = value
        }
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
        override val budget = Budget()
    }

    private class ProjectingHost : PlainHost(), SlotMemberHost {
        val fields = ArrayList<SlotMember>()
        override fun readMember(member: SlotMember): Value {
            fields += member
            return Builtins.member(values[member.slot] ?: Null, member.field)
        }
    }

    @Test
    fun directGlobalsUseTheMemberHostButAliasesAndShadowedLocalsDoNot() {
        val src = """
            widget {
              meta { owl: 35; mix: 7 }
              source m = android.media
              state data = {a: 1}
              let alias = m
              component Card(m) { Text { text: m.title } }
              Column {
                Text { text: m.title }
                Text { text: data.a }
                Text { text: alias.title }
                Card { m: {title: "local"} }
              }
            }
        """.trimIndent()
        val p = Compiler.compile(src, "en")
        val m = p.globals.indexOfFirst { it.name == "m" }
        val d = p.globals.indexOfFirst { it.name == "data" }
        val a = p.globals.indexOfFirst { it.name == "alias" }
        assertEquals(listOf(SlotMember(m, "title"), SlotMember(d, "a")), p.projectedMembers)
        val children = (p.root.single() as WNode.Element).children
        val direct = children.take(3).map { (it as WNode.Element).props.getValue("text") }
        val card = children.last() as WNode.Use
        fun populate(host: PlainHost) {
            host.values[m] = Obj(mapOf("title" to Str("source")))
            host.values[d] = Obj(mapOf("a" to Num(8.0)))
            host.values[a] = Obj(mapOf("title" to Str("alias")))
        }
        fun read(host: PlainHost): List<Value> {
            populate(host)
            val env = Env.root(host)
            val out = direct.map { host.budget.eval(it, env) }
            val inner = Env(host, env, Array<Any?>(card.args.size) { card.args[it](env) }, card.callSite)
            val text = (card.body.single() as WNode.Element).props.getValue("text")
            return out + host.budget.eval(text, inner)
        }
        val ordinary = PlainHost()
        val projected = ProjectingHost()
        assertEquals(listOf(Str("source"), Num(8.0), Str("alias"), Str("local")), read(ordinary))
        assertEquals(read(PlainHost()), read(projected))
        assertEquals(listOf(m, d, a), ordinary.reads)
        assertEquals(listOf(a), projected.reads)
        assertEquals(p.projectedMembers, projected.fields)
    }

    @Test
    fun missingNullAndNonObjectMembersKeepTheOriginalMeaning() {
        val p = Compiler.compile("widget {\n meta { owl: 35 }\n state data = null\n Text { text: [data.length, data.missing] }\n}", "en")
        val ev = (p.root.single() as WNode.Element).props.getValue("text")
        val old = PlainHost()
        val new = ProjectingHost()
        for (v in listOf(Null, Obj(emptyMap()), Obj(mapOf("length" to Null)), Obj(mapOf("length" to Num(9.0))), Str("abc"), Lst(listOf(Num(1.0))), Num(2.0))) {
            old.values[0] = v
            new.values[0] = v
            assertEquals(old.budget.eval(ev, Env.root(old)), new.budget.eval(ev, Env.root(new)))
        }
    }

    @Test
    fun sourceFeatureGateAndSecretChecksAreNotBypassed() {
        val oldLevel = "widget {\n meta { owl: 32 }\n source m = android.motion\n Text { text: m.spin }\n}"
        val e = runCatching { Compiler.compile(oldLevel, "en") }.exceptionOrNull() as CompileError
        assertTrue(e.message.orEmpty().contains("android.motion.spin needs owl 33"))
        assertEquals(oldLevel.indexOf("m.spin") + 2, e.pos)
        val valid = Compiler.compile(oldLevel.replace("owl: 32", "owl: 33"), "en")
        assertEquals(listOf(SlotMember(0, "spin")), valid.projectedMembers)
        val secret = runCatching {
            Compiler.compile("widget {\n meta { owl: 35 }\n state token = \"x\" secret\n Text { text: token.length }\n}", "en")
        }.exceptionOrNull() as CompileError
        assertTrue(secret.message.orEmpty().contains("secret"))
    }

    @Test
    fun reusedDeclarationsReplayMembersEvenWhenAnEarlierReaderWasRemoved() {
        val src = """
            widget {
              meta { owl: 35; mix: 7 }
              source m = android.media
              let earlier = m.title
              fn label() = m.artist
              component Card() { Text { text: m.title + label() } }
              Column { Card {} ; Text { text: "one" } }
            }
        """.trimIndent()
        val cache = CompileCache()
        val cold = cache.compile(src, "en")
        assertEquals(setOf(SlotMember(0, "title"), SlotMember(0, "artist")), cold.projectedMembers.toSet())
        val edited = src.replace("  let earlier = m.title\n", "").replace("\"one\"", "\"two\"")
        val hits = cache.declHits
        val warm = cache.compile(edited, "en")
        assertTrue(cache.declHits > hits)
        assertEquals(Compiler.compile(edited, "en").projectedMembers.toSet(), warm.projectedMembers.toSet())
        assertEquals(cold.projectedMembers.toSet(), warm.projectedMembers.toSet())
    }

    @Test
    fun projectionDescriptorBudgetIsBoundedWithoutRestrictingLanguageValues() {
        val expr = (0 until 140).joinToString(", ") { "data.f$it" }
        val p = Compiler.compile("widget {\n meta { owl: 35 }\n state data = null\n Text { text: [$expr] }\n}", "en")
        assertEquals(128, p.projectedMembers.size)
        val old = PlainHost()
        val new = ProjectingHost()
        val data = Obj((0 until 140).associate { "f$it" to Num(it.toDouble()) })
        old.values[0] = data
        new.values[0] = data
        val ev = (p.root.single() as WNode.Element).props.getValue("text")
        assertEquals(Lst((0 until 140).map { Num(it.toDouble()) }), old.budget.eval(ev, Env.root(old)))
        assertEquals(old.budget.eval(ev, Env.root(old)), new.budget.eval(ev, Env.root(new)))
    }
}
