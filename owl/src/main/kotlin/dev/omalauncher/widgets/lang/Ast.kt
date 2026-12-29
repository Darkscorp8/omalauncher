package dev.omalauncher.widgets.lang

sealed interface Expr {
    val pos: Int

    data class Lit(
        val value: Value,
        override val pos: Int,
    ) : Expr

    data class Name(
        val name: String,
        override val pos: Int,
    ) : Expr

    data class Interp(
        val parts: List<Expr>,
        override val pos: Int,
    ) : Expr

    data class ListLit(
        val items: List<Expr>,
        override val pos: Int,
    ) : Expr

    data class MapLit(
        val entries: List<Pair<String, Expr>>,
        override val pos: Int,
    ) : Expr

    data class Unary(
        val op: String,
        val e: Expr,
        override val pos: Int,
    ) : Expr

    data class Binary(
        val op: String,
        val a: Expr,
        val b: Expr,
        override val pos: Int,
    ) : Expr

    data class Cond(
        val c: Expr,
        val a: Expr,
        val b: Expr,
        override val pos: Int,
    ) : Expr

    data class Member(
        val e: Expr,
        val name: String,
        override val pos: Int,
    ) : Expr

    data class Index(
        val e: Expr,
        val index: Expr,
        override val pos: Int,
    ) : Expr

    data class Call(
        val name: String,
        val args: List<Expr>,
        val named: List<Pair<String, Expr>>,
        override val pos: Int,
    ) : Expr

    data class Lambda(
        val params: List<String>,
        val body: Expr,
        override val pos: Int,
    ) : Expr
}

internal fun Expr.canonical(): String = buildString { appendCanonical(this@canonical) }

internal inline fun <T> StringBuilder.appendSeparated(
    values: Iterable<T>,
    separator: Char,
    appendValue: StringBuilder.(T) -> Unit,
) {
    var first = true
    for (value in values) {
        if (!first) append(separator)
        first = false
        appendValue(value)
    }
}

internal fun StringBuilder.appendCanonical(expr: Expr) {
    when (expr) {
        is Expr.Lit -> append("lit:").append(expr.value)
        is Expr.Name -> append("name:").append(expr.name)
        is Expr.Interp -> {
            append("interp(")
            appendSeparated(expr.parts, ',') { appendCanonical(it) }
            append(')')
        }
        is Expr.ListLit -> {
            append('[')
            appendSeparated(expr.items, ',') { appendCanonical(it) }
            append(']')
        }
        is Expr.MapLit -> {
            append('{')
            appendSeparated(expr.entries, ',') { (key, value) ->
                append(key).append(':')
                appendCanonical(value)
            }
            append('}')
        }
        is Expr.Unary -> {
            append('(').append(expr.op)
            appendCanonical(expr.e)
            append(')')
        }
        is Expr.Binary -> {
            append('(')
            appendCanonical(expr.a)
            append(expr.op)
            appendCanonical(expr.b)
            append(')')
        }
        is Expr.Cond -> {
            append('(')
            appendCanonical(expr.c)
            append('?')
            appendCanonical(expr.a)
            append(':')
            appendCanonical(expr.b)
            append(')')
        }
        is Expr.Member -> {
            appendCanonical(expr.e)
            append('.').append(expr.name)
        }
        is Expr.Index -> {
            appendCanonical(expr.e)
            append('[')
            appendCanonical(expr.index)
            append(']')
        }
        is Expr.Call -> {
            append(expr.name).append('(')
            appendSeparated(expr.args, ',') { appendCanonical(it) }
            append(';')
            appendSeparated(expr.named.sortedBy { it.first }, ',') { (key, value) ->
                append(key).append('=')
                appendCanonical(value)
            }
            append(')')
        }
        is Expr.Lambda -> {
            append('(')
            appendSeparated(expr.params, ',') { append(it) }
            append("->")
            appendCanonical(expr.body)
            append(')')
        }
    }
}

sealed interface Stmt {
    val pos: Int

    data class Assign(
        val name: String,
        val value: Expr,
        override val pos: Int,
    ) : Stmt

    data class Do(
        val call: Expr,
        override val pos: Int,
    ) : Stmt

    data class If(
        val cond: Expr,
        val then: List<Stmt>,
        val orElse: List<Stmt>,
        override val pos: Int,
    ) : Stmt

    data class Let(
        val name: String,
        val value: Expr,
        override val pos: Int,
    ) : Stmt

    data class Atomic(
        val body: List<Stmt>,
        override val pos: Int,
    ) : Stmt
}

class Body(
    val props: List<Prop>,
    val handlers: List<Handler>,
    val animations: List<Prop>,
    val items: List<Item>,
    val decls: List<Decl>,
)

class Prop(
    val name: String,
    val value: Expr,
    val pos: Int,
)

class Handler(
    val name: String,
    val stmts: List<Stmt>,
    val pos: Int,
)

sealed interface Item {
    val pos: Int

    class Node(
        val type: String,
        val body: Body,
        override val pos: Int,
    ) : Item

    class If(
        val cond: Expr,
        val then: Body,
        val orElse: Body?,
        override val pos: Int,
    ) : Item

    class For(
        val name: String,
        val index: String?,
        val list: Expr,
        val key: Expr?,
        val body: Body,
        override val pos: Int,
    ) : Item

    class Call(
        val call: Expr.Call,
        val body: Body?,
        override val pos: Int,
    ) : Item

    class Let(
        val name: String,
        val value: Expr,
        override val pos: Int,
    ) : Item
}

enum class ParamKind(
    val keyword: String,
) {
    NUMBER("number"),
    TEXT("text"),
    BOOL("bool"),
    COLOR("color"),
    LIST("list"),
    MAP("map"),
    GRADIENT("gradient"),
    EVENT("event"),
    ;

    companion object {
        val byKeyword: Map<String, ParamKind> = entries.associateBy { it.keyword }
    }
}

data class ParamType(
    val kind: ParamKind,
    val nullable: Boolean = false,
) {
    fun label(): String = if (nullable) "${kind.keyword}?" else kind.keyword
}

class ComponentParam(
    val name: String,
    val type: ParamType? = null,
    val default: Expr? = null,
    val pos: Int = 0,
)

sealed interface Decl {
    val name: String
    val pos: Int

    class Source(
        override val name: String,
        val expr: Expr,
        val every: Expr?,
        val json: Boolean,
        val timeout: Expr?,
        override val pos: Int,
        val status: Boolean = false,
        val optional: Boolean = false,
    ) : Decl

    class State(
        override val name: String,
        val init: Expr,
        override val pos: Int,
        val persist: Boolean = false,
        val secret: Boolean = false,
    ) : Decl

    class Let(
        override val name: String,
        val value: Expr,
        override val pos: Int,
        val persist: Boolean = false,
    ) : Decl

    class Asset(
        override val name: String,
        val base64: String,
        override val pos: Int,
    ) : Decl

    class Component(
        override val name: String,
        val params: List<ComponentParam>,
        val body: Body,
        override val pos: Int,
        val exported: Boolean = false,
    ) : Decl

    class Fn(
        override val name: String,
        val params: List<String>,
        val body: Expr,
        override val pos: Int,
        val endPos: Int,
        val exported: Boolean = false,
    ) : Decl

    class ImportEntry(
        val name: String,
        val alias: String?,
        val pos: Int,
    ) {
        val localName: String get() = alias ?: name
    }

    class Import(
        val entries: List<ImportEntry>,
        val from: String,
        override val pos: Int,
    ) : Decl {
        override val name get() = from
    }

    class Meta(
        val fields: List<Prop>,
        override val pos: Int,
    ) : Decl {
        override val name get() = "meta"
    }

    class Trigger(
        val kind: String,
        val expr: Expr,
        val stmts: List<Stmt>,
        override val pos: Int,
        val first: Boolean = false,
        val each: Boolean = false,
    ) : Decl {
        override val name get() = kind
    }

    class Strings(
        val sets: List<Pair<String, List<Prop>>>,
        override val pos: Int,
    ) : Decl {
        override val name get() = STRINGS
    }

    class Requires(
        val fields: List<Prop>,
        override val pos: Int,
    ) : Decl {
        override val name get() = "requires"
    }

    class InputPort(
        override val name: String,
        val type: ParamType?,
        override val pos: Int,
    ) : Decl

    class OutputPort(
        override val name: String,
        val type: ParamType?,
        val requires: Set<String>,
        override val pos: Int,
    ) : Decl
}

const val STRINGS = "str"

class WidgetAst(
    val name: String?,
    val body: Body,
    val kind: OwlKind = OwlKind.Widget,
)

class ModuleAst(
    val body: Body,
)

enum class OwlKind(
    val word: String,
) {
    Widget("widget"),
    Face("face"),
    App("app"),
    Panel("panel"),
    Keybar("keybar"),
    Strip("strip"),
    Wallpaper("wallpaper"),
    ;

    companion object {
        private val FIRST_WORD = Regex("""^(?:\s+|//[^\n]*|/\*[\s\S]*?\*/)*([A-Za-z_]\w*)""")

        fun of(src: String): OwlKind = FIRST_WORD.find(src)?.groupValues?.get(1)?.let { w -> entries.firstOrNull { it.word == w } } ?: Widget
    }
}
