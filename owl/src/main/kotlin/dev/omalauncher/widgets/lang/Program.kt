package dev.omalauncher.widgets.lang

interface Host {
    fun read(slot: Int): Value

    fun write(
        slot: Int,
        value: Value,
    )

    fun theme(name: String): Int?

    /** Seconds since the widget started animating; only drawing code should read this. */
    fun time(): Double

    fun handle(statements: () -> Unit) = statements()

    fun atomic(statements: () -> Unit)

    fun tile(name: String): Value = Null

    fun act(
        name: String,
        args: List<Value>,
    )

    fun runInto(
        command: String,
        slot: Int,
    ) {}

    fun shortcutsInto(
        key: String,
        slot: Int,
    ) {}

    fun notificationsInto(
        args: List<Value>,
        slot: Int,
    ) {}

    fun notificationInto(
        args: List<Value>,
        slot: Int,
    ) {
        act("notification", args)
    }

    fun notifyInto(
        args: List<Value>,
        slot: Int?,
    ) {
        act("notify", args)
    }

    fun notifyCancelInto(
        id: String,
        slot: Int?,
    ) {
        act("notifyCancel", listOf(Str(id)))
    }

    fun pasteInto(slot: Int) {}

    fun pickImagesInto(
        slot: Int,
        many: Boolean,
    ) {}

    fun post(
        url: String,
        body: Value,
        headers: Map<String, String>,
        slot: Int?,
        method: String,
        pin: String?,
    ) {}

    fun send(
        slot: Int,
        message: Value,
    ) {}

    fun emit(
        port: String,
        value: Value,
    ) {}

    fun storageInto(
        args: List<Value>,
        slot: Int?,
    ) {}

    val budget: Budget

    fun report(message: String) {}

    fun retract(message: String) {}
}

data class SlotMember(
    val slot: Int,
    val field: String,
)

interface SlotMemberHost : Host {
    fun readMember(member: SlotMember): Value
}

interface TurnLimit {
    fun enter()

    fun leave()
}

class Budget(
    private val limit: Int = 200_000,
    /** Each match gives up after half a second, but a map of them held the main thread past Android's five-second ANR. */
    private val regexNanos: Long = 1_000_000_000L,
    private val turn: TurnLimit? = null,
) {
    private data class MemoKey(
        val fn: Any,
        val args: List<Any?>,
    )

    private var steps = 0
    private val depthOnThread = ThreadLocal.withInitial { IntArray(1) }
    private var regexLeft = 0L
    private var memo: HashMap<MemoKey, Value>? = null

    private fun start(): IntArray {
        val depth = depthOnThread.get()
        if (depth[0] == 0) turn?.enter()
        if (depth[0]++ == 0) {
            steps = 0
            regexLeft = regexNanos
            memo?.clear()
        }
        return depth
    }

    private fun finish(depth: IntArray) {
        if (--depth[0] == 0) {
            turn?.leave()
            memo?.clear()
        }
    }

    fun <T> run(block: () -> T): T {
        val depth = start()
        try {
            return block()
        } finally {
            finish(depth)
        }
    }

    fun eval(
        ev: Ev,
        env: Env,
    ): Value {
        val depth = start()
        try {
            return ev(env)
        } finally {
            finish(depth)
        }
    }

    fun regexLeft(): Long = if (depthOnThread.get()[0] == 0) Long.MAX_VALUE else regexLeft

    fun regexSpent(nanos: Long) {
        if (depthOnThread.get()[0] > 0) regexLeft -= nanos
    }

    fun tick(n: Int = 1) {
        steps += n
        if (steps > limit) throw WidgetError("too much work in one update (over $limit steps)")
    }

    internal fun memoGet(
        fn: Any,
        args: List<Any?>,
    ): Value? {
        val m = memo ?: return null
        if (m.isEmpty()) return null
        return m[MemoKey(fn, args)]
    }

    internal fun memoPut(
        fn: Any,
        args: List<Any?>,
        value: Value,
    ) {
        if (depthOnThread.get()[0] <= 0) return
        val m = memo ?: HashMap<MemoKey, Value>().also { memo = it }
        if (m.size >= MAX_MEMO_ENTRIES) return
        m[MemoKey(fn, args)] = value
    }

    private companion object {
        const val MAX_MEMO_ENTRIES = 512
    }
}

class Env(
    val host: Host,
    val parent: Env?,
    slots: Array<out Any?>,
    val callSite: SourceSite? = null,
) {
    @Volatile private var slotStorage: Any = slots

    private constructor(parent: Env, value: Value, callSite: SourceSite?) : this(parent.host, parent, NONE, callSite) {
        slotStorage = value
    }

    val slots: Array<out Any?>
        get() {
            val storage = slotStorage
            if (storage is Array<*>) return storage
            return synchronized(this) {
                val current = slotStorage
                if (current is Array<*>) current
                else arrayOf(current as Value).also { slotStorage = it }
            }
        }

    fun local(
        depth: Int,
        index: Int,
    ): Value {
        var e = this
        repeat(depth) { e = e.parent!! }
        val storage = e.slotStorage
        val slots = if (storage is Array<*>) {
            storage
        } else {
            if (index == 0) return storage as Value
            e.slots
        }
        return when (val s = slots[index]) {
            is Value -> s
            is Ev -> s(e).also { @Suppress("UNCHECKED_CAST") (slots as Array<Any?>)[index] = it }
            else -> @Suppress("UNCHECKED_CAST") (s as () -> Value)()
        }
    }

    fun child(vararg values: Value) = Env(host, this, values, callSite)

    fun childOne(value: Value) = Env(this, value, callSite)

    fun childLazy(slots: Array<() -> Value>) = Env(host, this, slots, callSite)

    fun lets(values: List<Ev>) = Env(host, this, Array<Any?>(values.size) { values[it] }, callSite)

    companion object {
        private val NONE = emptyArray<Any?>()

        fun root(host: Host) = Env(host, null, NONE)

        internal fun single(parent: Env, value: Value) = Env(parent, value, null)
    }
}

internal fun Fn.callOne(value: Value): Value =
    when (val f = call) {
        is LambdaCall -> f.one(value)
        else -> f(listOf(value))
    }

internal fun Fn.callIndexed(value: Value, index: Int): Value =
    when (val f = call) {
        is LambdaCall -> f.indexed(value, index)
        else -> f(listOf(value, Num(index.toDouble())))
    }

internal fun Fn.callFold(acc: Value, value: Value, index: Int): Value =
    when (val f = call) {
        is LambdaCall -> f.fold(acc, value, index)
        else -> f(listOf(acc, value, Num(index.toDouble())))
    }

internal class LambdaCall(
    private val env: Env,
    private val body: Ev,
    private val arity: Int,
) : (List<Value>) -> Value {
    private inline fun evaluate(crossinline argument: (Int) -> Value): Value {
        env.host.budget.tick()
        return body(if (arity == 1) Env.single(env, argument(0)) else Env(env.host, env, Array<Value>(arity) { argument(it) }))
    }

    override fun invoke(args: List<Value>): Value = evaluate { args.getOrElse(it) { Null } }

    fun one(value: Value): Value = evaluate { if (it == 0) value else Null }

    fun indexed(value: Value, index: Int): Value = evaluate {
        when (it) {
            0 -> value
            1 -> Num(index.toDouble())
            else -> Null
        }
    }

    fun fold(acc: Value, value: Value, index: Int): Value = evaluate {
        when (it) {
            0 -> acc
            1 -> value
            2 -> Num(index.toDouble())
            else -> Null
        }
    }
}

data class SourceSite(
    val file: String?,
    val line: Int,
    val col: Int,
    val symbol: String? = null,
) {
    internal fun rebaseLines(delta: Int): SourceSite =
        if (delta == 0 || file != null) this else copy(line = line + delta)
}

object EvalTrace {
    interface Listener {
        fun <T> call(
            host: Host,
            defSite: SourceSite?,
            callSite: SourceSite?,
            block: () -> T,
        ): T
    }

    @JvmField @Volatile var enabled: Boolean = false

    @JvmField @Volatile var listener: Listener? = null
}

class Ev internal constructor(
    val const: Value?,
    private val f: (Env) -> Value,
    internal val fast: Fast?,
    private val slow: Ev? = null,
) {
    constructor(const: Value?, f: (Env) -> Value) : this(const, f, null)

    var items: List<Ev>? = null
        internal set

    var site: SourceSite? = null
        internal set

    operator fun invoke(env: Env): Value = const ?: f(env)

    fun num(
        env: Env,
        default: Double,
    ): Double {
        if (fast != null) {
            val d = fast.of(env)
            if (!d.isNaN()) return d
            if (slow != null) return slow(env).let { if (it is Num) it.v else it.num() ?: default }
        }
        val v = invoke(env)
        return if (v is Num) v.v else v.num() ?: default
    }

    internal fun rebaseLines(delta: Int): Ev {
        if (delta == 0) return this
        val copy = Ev(const, f, fast, slow)
        copy.items = items?.map { it.rebaseLines(delta) }
        copy.site = site?.rebaseLines(delta)
        return copy
    }

    companion object {
        fun of(v: Value) = Ev(v, { v }, (v as? Num)?.let { n -> Fast { n.v } })
    }
}

internal fun interface Fast {
    fun of(env: Env): Double
}

class Action(
    val params: List<String>,
    val run: (Env, List<Value>) -> Unit,
)

sealed interface WNode {
    val pos: Int

    fun rebaseLines(delta: Int): WNode =
        if (delta == 0) {
            this
        } else {
            when (this) {
                is Element ->
                    Element(
                        kind = kind,
                        props = props.mapValues { it.value.rebaseLines(delta) },
                        handlers = handlers,
                        animations = animations.mapValues { it.value.rebaseLines(delta) },
                        children = children.map { it.rebaseLines(delta) },
                        pos = pos,
                        site = site?.rebaseLines(delta),
                    )
                is If -> If(cond.rebaseLines(delta), then.map { it.rebaseLines(delta) }, orElse.map { it.rebaseLines(delta) }, pos)
                is For ->
                    For(list.rebaseLines(delta), key?.rebaseLines(delta), body.map { it.rebaseLines(delta) }, pos).also {
                        it.compactDrawFrame = compactDrawFrame
                    }
                is Lets -> Lets(values.map { it.rebaseLines(delta) }, children.map { it.rebaseLines(delta) }, pos)
                is Use ->
                    Use(
                        component = component,
                        args = args.map { it.rebaseLines(delta) },
                        wrapper = wrapper.mapValues { it.value.rebaseLines(delta) },
                        body = body.map { it.rebaseLines(delta) },
                        pos = pos,
                        defSite = defSite?.rebaseLines(delta),
                        callSite = callSite?.rebaseLines(delta),
                    )
                is Draw ->
                    Draw(
                        op = op,
                        args = args.map { it.rebaseLines(delta) },
                        named = named.mapValues { it.value.rebaseLines(delta) },
                        children = children?.map { it.rebaseLines(delta) },
                        pos = pos,
                        site = site?.rebaseLines(delta),
                    )
            }
        }

    class Element(
        val kind: String,
        val props: Map<String, Ev>,
        val handlers: Map<String, Action>,
        val animations: Map<String, Ev>,
        val children: List<WNode>,
        override val pos: Int,
        val site: SourceSite? = null,
    ) : WNode

    class If(
        val cond: Ev,
        val then: List<WNode>,
        val orElse: List<WNode>,
        override val pos: Int,
    ) : WNode

    enum class KeyPurity {
        GENERAL,
        ITEM_AND_INDEX,
        ITEM_ONLY,
    }

    class For(
        val list: Ev,
        val key: Ev?,
        val body: List<WNode>,
        override val pos: Int,
        val keyPurity: KeyPurity = KeyPurity.GENERAL,
    ) : WNode {
        var compactDrawFrame: Boolean = false
            internal set
    }

    class Lets(
        val values: List<Ev>,
        val children: List<WNode>,
        override val pos: Int,
    ) : WNode

    class Use(
        val component: String,
        val args: List<Ev>,
        val wrapper: Map<String, Ev>,
        val body: List<WNode>,
        override val pos: Int,
        val defSite: SourceSite? = null,
        val callSite: SourceSite? = null,
    ) : WNode

    class Draw(
        val op: String,
        val args: List<Ev>,
        val named: Map<String, Ev>,
        val children: List<WNode>?,
        override val pos: Int,
        val site: SourceSite? = null,
    ) : WNode
}

sealed interface Global {
    val name: String

    class Source(
        override val name: String,
        val kind: String,
        val arg: Ev?,
        val every: Double,
        val json: Boolean,
        val timeout: Int,
        val status: Boolean = false,
        val headers: Ev? = null,
        val optional: Boolean = false,
        val pin: Ev? = null,
        val exprKey: String = "",
    ) : Global

    class State(
        override val name: String,
        val init: Ev,
        val persist: Boolean = false,
        /** `secret`: saved across restarts encrypted, apart from [persist]'s values; it only goes into requests. */
        val secret: Boolean = false,
    ) : Global

    class Let(
        override val name: String,
        val value: Ev,
    ) : Global

    class Sampled(
        override val name: String,
        val of: Ev,
        val keep: Int,
        val prev: Boolean,
        val persist: Boolean = false,
        val ofKey: String = "",
    ) : Global

    class Asset(
        override val name: String,
        val bytes: ByteArray,
    ) : Global {
        val value = Str("asset:$name")
    }

    class InputPort(
        override val name: String,
        val type: ParamType?,
    ) : Global
}

data class PortSpec(
    val name: String,
    val type: ParamType?,
    val slot: Int = -1,
    val requires: Set<String> = emptySet(),
)

fun Value.matchesParamType(type: ParamType): Boolean =
    when (this) {
        Null -> type.nullable
        is Num -> type.kind == ParamKind.NUMBER
        is Str -> type.kind == ParamKind.TEXT
        is Bool -> type.kind == ParamKind.BOOL
        is Col -> type.kind == ParamKind.COLOR
        is Lst -> type.kind == ParamKind.LIST
        is Obj -> type.kind == ParamKind.MAP
        is Gradient -> type.kind == ParamKind.GRADIENT
        is Fn -> type.kind == ParamKind.EVENT
        is Mesh -> false
    }

enum class TriggerKind(
    val word: String,
) {
    EVERY("every"),
    AT("at"),
    WHEN("when"),
    ON("on"),

    FRAME("every frame"),
    ;

    companion object {
        fun of(word: String) = entries.first { it.word == word }
    }
}

class Trigger(
    val kind: TriggerKind,
    val expr: Ev,
    val action: Action,
    val pos: Int,
    val first: Boolean = false,
    /**
     * `on said.final` for a `source said = android.speech`: runs as a dictation ends, with what was heard, and may
     * type it with typeText and pressKey, which other triggers can't (see WidgetInstance).
     */
    val dictation: Boolean = false,
    val each: Int? = null,
    val key: String = "",
    val notify: Boolean = false,
)

data class LevelNeeds(
    val owl: Int = 1,
    val mix: Int = 0,
)

class Program(
    val name: String,
    val meta: Map<String, Value>,
    val level: Int,
    val mix: Int = 0,
    val needs: LevelNeeds = LevelNeeds(),
    /** Only owl 27 or later: an older file stays left to right on every phone, as it was made. */
    val rtl: Boolean = false,
    val size: Pair<Int, Int>? = null,
    val minSize: Pair<Int, Int> = 1 to 1,
    val statusBar: Ev? = null,
    val lock: Ev? = null,
    val fps: Ev? = null,
    val page: Int = 1,
    val order: Int = 0,
    val padding: Double = 12.0,
    val background: Ev? = null,
    val globals: List<Global>,
    val root: List<WNode> = emptyList(),
    val screen: List<WNode>? = null,
    val screenTitle: Ev? = null,
    val back: Ev? = null,
    val onBack: Action? = null,
    val edge: Boolean = false,
    val onSubmit: Action? = null,
    val onKey: Action? = null,
    val enter: Ev? = null,
    val opacity: Ev? = null,
    val keyboard: Boolean = true,
    val bar: Ev? = null,
    val onTap: Action? = null,
    val triggers: List<Trigger>,
    val commands: List<String>,
    /** Each `secret` state's servers, sorted: its sealed value is kept only while these stay the same. */
    val secretHosts: Map<String, List<String>> = emptyMap(),
    val requires: Map<String, List<String>>,
    val needsLinux: Boolean,
    val programs: Set<String>,
    val animated: Boolean,
    val terminal: Boolean = false,
    val browser: Boolean = false,
    val shaders: List<String?> = emptyList(),
    val nodeCount: Int,
    val kind: OwlKind = OwlKind.Widget,
    val icon: String? = null,
    val iconImage: ByteArray? = null,
    val warnings: List<String> = emptyList(),
    val dependencies: Map<String, String> = emptyMap(),
    val inputs: List<PortSpec> = emptyList(),
    val outputs: List<PortSpec> = emptyList(),
    val sourceDigest: String = "",
    val rootSourceSha256: String = "",
    val compilationLanguage: String? = null,
    val compilationCompiler: String? = null,
) {
    var projectedMembers: List<SlotMember> = emptyList()
        internal set

    val iconKey: String? by lazy { icon ?: iconImage?.let { "image:" + it.contentHashCode() } }

    val isFace get() = kind == OwlKind.Face

    val screenTerminal: Boolean by lazy { screen.orEmpty().holdsKind("Terminal") }

    fun asset(name: String): ByteArray? = (globals.firstOrNull { it.name == name } as? Global.Asset)?.bytes
}

private fun List<WNode>.holdsKind(kind: String): Boolean =
    any { node ->
        when (node) {
            is WNode.Element -> node.kind == kind || node.children.holdsKind(kind)
            is WNode.If -> node.then.holdsKind(kind) || node.orElse.holdsKind(kind)
            is WNode.For -> node.body.holdsKind(kind)
            is WNode.Lets -> node.children.holdsKind(kind)
            is WNode.Use -> node.body.holdsKind(kind)
            is WNode.Draw -> node.children.orEmpty().holdsKind(kind)
        }
    }
