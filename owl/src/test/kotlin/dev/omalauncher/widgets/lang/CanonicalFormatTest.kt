package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalFormatTest {
    private val x = Expr.Name("x", 0)
    private val one = Expr.Lit(Num(1.0), 0)
    private val str = Expr.Lit(Str("Ω"), 0)
    private val empty = Body(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    private val prop = Prop("text", str, 0)
    private val assign = Stmt.Assign("x", one, 0)
    private val call = Expr.Call("f", listOf(x), listOf("z" to one, "a" to str, "a" to x), 0)

    @Test
    fun expressionSpellingAndOrderingStayExact() {
        val branches = listOf(
            Expr.Unary("-", one, 0),
            Expr.Binary("+", x, one, 0),
            Expr.Cond(x, one, str, 0),
            Expr.Member(x, "field", 0),
            Expr.Index(x, one, 0),
            Expr.ListLit(listOf(x, one), 0),
            Expr.MapLit(listOf("z" to str, "a" to one), 0),
            Expr.Interp(listOf(str, x), 0),
            call,
            Expr.Lambda(listOf("x", "y"), call, 0),
        )
        assertEquals(
            listOf(
                "(-lit:1)", "(name:x+lit:1)", "(name:x?lit:1:lit:Ω)", "name:x.field", "name:x[lit:1]",
                "[name:x,lit:1]", "{z:lit:Ω,a:lit:1}", "interp(lit:Ω,name:x)",
                "f(name:x;a=lit:Ω,a=name:x,z=lit:1)", "(x,y->f(name:x;a=lit:Ω,a=name:x,z=lit:1))",
            ),
            branches.map { it.canonical() },
        )
    }

    @Test
    fun declarationsAndEmptySectionsKeepTheirCacheKeyBytes() {
        val declarations = listOf(
            Decl.Source("s", x, null, false, null, 0),
            Decl.Source("s", x, one, true, one, 0, status = true, optional = true),
            Decl.State("x", one, 0, true, true),
            Decl.Let("x", one, 0, true),
            Decl.Asset("image", "YWJj", 0),
            Decl.Component("C", listOf(ComponentParam("x"), ComponentParam("label", ParamType(ParamKind.TEXT, true), str)), empty, 0, true),
            Decl.Fn("f", listOf("x"), call, 0, 0, true),
            Decl.Import(listOf(Decl.ImportEntry("f", "g", 0), Decl.ImportEntry("C", null, 0)), "module", 0),
            Decl.Meta(listOf(prop), 0),
            Decl.Trigger("on", x, listOf(assign), 0, true, false),
            Decl.Strings(listOf("en" to listOf(prop), "ru" to emptyList()), 0),
            Decl.Requires(listOf(prop), 0),
            Decl.InputPort("x", null, 0),
            Decl.OutputPort("x", ParamType(ParamKind.TEXT), linkedSetOf("z", "a"), 0),
        )
        assertEquals(
            listOf(
                "src:s:name:x:null:false:null:false:false", "src:s:name:x:lit:1:true:lit:1:true:true",
                "st:x:lit:1:true:true", "let:x:lit:1:true", "asset:image:YWJj",
                "comp:true:C(x:=,label:text?=lit:Ω){B(||||)}", "fn:true:f(x){f(name:x;a=lit:Ω,a=name:x,z=lit:1)}",
                "imp:module(f->g,C->C)", "meta(text:lit:Ω)", "trig:on:true:false:name:x{set:x=lit:1}",
                "str(en{text:lit:Ω};ru{})", "req(text:lit:Ω)", "in:x:", "out:x:text:a,z",
            ),
            declarations.map { it.canonical() },
        )
        val stmts = listOf(assign, Stmt.Do(call, 0), Stmt.If(x, listOf(assign), emptyList(), 0), Stmt.Let("v", x, 0), Stmt.Atomic(listOf(assign), 0))
        assertEquals(
            listOf("set:x=lit:1", "do:f(name:x;a=lit:Ω,a=name:x,z=lit:1)", "if:name:x{set:x=lit:1}{}", "let:v=name:x", "atomic{set:x=lit:1}"),
            stmts.map { it.canonical() },
        )
        val nodes = listOf(Item.Node("Text", empty, 0), Item.If(x, empty, null, 0), Item.For("v", null, x, null, empty, 0), Item.Call(call, null, 0), Item.Let("v", x, 0))
        assertEquals(
            listOf("N:Text{B(||||)}", "I:name:x{B(||||)}{}", "F:v,null,name:x,{B(||||)}", "C:f(name:x;a=lit:Ω,a=name:x,z=lit:1){}", "L:v=name:x"),
            nodes.map { it.canonical() },
        )
        assertEquals("B(text:lit:Ω;|onTap{set:x=lit:1;}|text:lit:Ω;|L:v=name:x;|in:x:;)", Body(listOf(prop), listOf(Handler("onTap", listOf(assign), 0)), listOf(prop), listOf(nodes.last()), listOf(declarations[12])).canonical())
    }
}
