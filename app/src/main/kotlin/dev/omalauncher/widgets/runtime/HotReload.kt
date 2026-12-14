package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Budget
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Trigger
import dev.omalauncher.widgets.lang.TriggerKind
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.textFields
import dev.omalauncher.widgets.lang.textOrNull
import java.util.IdentityHashMap

class PersistenceFence {
    private var generation = 0L

    @Synchronized
    fun current(): Long = generation

    @Synchronized
    fun advance(): Long = ++generation

    @Synchronized
    fun <T> writeIfCurrent(
        gen: Long,
        block: () -> T,
    ): T? = if (gen == generation) block() else null
}

internal data class TriggerIdentity(
    val kind: TriggerKind,
    val key: String,
    val eachSource: String?,
    val first: Boolean,
    val dictation: Boolean,
)

internal class ProgramNodes(
    val keys: IdentityHashMap<WNode, String>,
    val elements: Map<String, ElementMeta>,
    val containerKindCounts: Map<Pair<String, String>, Int>,
) {
    data class ElementMeta(
        val key: String,
        val parentPath: String,
        val kind: String,
        val hasExplicitKey: Boolean,
    )
}

internal fun indexProgramNodes(program: Program): ProgramNodes {
    val keys = IdentityHashMap<WNode, String>()
    val elements = LinkedHashMap<String, ProgramNodes.ElementMeta>()
    val containerKindCounts = HashMap<Pair<String, String>, Int>()

    fun walk(
        nodes: List<WNode>,
        parentPath: String,
    ) {
        val counts = HashMap<String, Int>()
        for (node in nodes) {
            when (node) {
                is WNode.Element -> {
                    val explicitKey = node.props["key"]?.const?.toString()
                    val n = counts.merge(node.kind, 1, Int::plus)!!
                    val seg = if (explicitKey != null) "${node.kind}@$explicitKey" else "${node.kind}#${n - 1}"
                    val path = "$parentPath/$seg"
                    keys[node] = path
                    elements[path] = ProgramNodes.ElementMeta(path, parentPath, node.kind, explicitKey != null)
                    if (explicitKey == null) {
                        containerKindCounts[parentPath to node.kind] = n
                    }
                    walk(node.children, path)
                }
                is WNode.If -> {
                    val n = counts.merge("if", 1, Int::plus)!!
                    val path = "$parentPath/if#${n - 1}"
                    keys[node] = path
                    walk(node.then, "$path/then")
                    walk(node.orElse, "$path/else")
                }
                is WNode.For -> {
                    val n = counts.merge("for", 1, Int::plus)!!
                    val path = "$parentPath/for#${n - 1}"
                    keys[node] = path
                    walk(node.body, path)
                }
                is WNode.Lets -> {
                    val n = counts.merge("lets", 1, Int::plus)!!
                    val path = "$parentPath/lets#${n - 1}"
                    keys[node] = path
                    walk(node.children, path)
                }
                is WNode.Use -> {
                    val tag = "use(${node.component})"
                    val n = counts.merge(tag, 1, Int::plus)!!
                    val path = "$parentPath/$tag#${n - 1}"
                    keys[node] = path
                    walk(node.body, path)
                }
                is WNode.Draw -> {
                    val tag = "draw(${node.op})"
                    val n = counts.merge(tag, 1, Int::plus)!!
                    val path = "$parentPath/$tag#${n - 1}"
                    keys[node] = path
                    node.children?.let { walk(it, path) }
                }
            }
        }
    }

    walk(program.root, "root")
    program.screen?.let { walk(it, "screen") }
    return ProgramNodes(keys, elements, containerKindCounts)
}

internal sealed interface HotReloadPlan {
    val reason: String

    data class Cold(
        override val reason: String,
    ) : HotReloadPlan

    data class Hot(
        val stateMatches: Map<Int, Int>,
        val sampledMatches: Map<Int, Int>,
        val sourceKeepLive: Map<Int, Int>,
        val triggerMatches: Map<Int, Int>,
        val nodeMatches: Map<String, String>,
        val oldNodes: ProgramNodes,
        val newNodes: ProgramNodes,
        override val reason: String = "compatible",
    ) : HotReloadPlan
}

private class ReadOnlyHost(
    private val old: WidgetInstance,
    private val program: Program,
    private val cells: Array<Value>,
) : Host {
    override val budget = Budget()
    lateinit var env: Env
    private val computed = BooleanArray(program.globals.size)
    private val computing = BooleanArray(program.globals.size)

    override fun read(slot: Int): Value {
        if (slot !in program.globals.indices) return Null
        val g = program.globals[slot]
        if (g is Global.Let && !computed[slot]) {
            if (computing[slot]) return Null
            computing[slot] = true
            cells[slot] = runCatching { g.value(env) }.getOrDefault(Null)
            computing[slot] = false
            computed[slot] = true
        }
        return cells[slot]
    }

    override fun write(
        slot: Int,
        value: Value,
    ) {}

    override fun send(
        slot: Int,
        message: Value,
    ) {}

    override fun report(message: String) {}

    override fun theme(name: String): Int? = old.theme(name)

    override fun time(): Double = 0.0

    override fun atomic(statements: () -> Unit) {}

    override fun act(
        name: String,
        args: List<Value>,
    ) {}
}

private fun safeEval(
    ev: Ev?,
    env: Env,
): Value? {
    if (ev == null) return null
    if (ev.const != null) return ev.const
    return runCatching { ev(env) }.getOrNull()
}

private fun sourceInputs(
    g: Global.Source,
    env: Env,
): Triple<Value?, Map<String, String>, String?> {
    val arg = safeEval(g.arg, env)
    val headers = safeEval(g.headers, env).textFields()
    val pin = safeEval(g.pin, env).textOrNull()
    return Triple(arg, headers, pin)
}

private fun triggerIdentity(
    t: Trigger,
    program: Program,
): TriggerIdentity {
    val eachName = t.each?.let { program.globals.getOrNull(it)?.name }
    return TriggerIdentity(t.kind, t.key, eachName, t.first, t.dictation)
}

internal fun planHotReload(
    old: WidgetInstance,
    newProgram: Program,
    widgetId: String,
    cold: Boolean = false,
    permissionChanged: Boolean = false,
): HotReloadPlan {
    if (cold) return HotReloadPlan.Cold("deliberate cold reload")
    if (old.frozen) return HotReloadPlan.Cold("instance is frozen by recovery")
    if (permissionChanged) return HotReloadPlan.Cold("permissions changed")
    if (old.owner.id != widgetId) return HotReloadPlan.Cold("widget identity changed")
    if (old.program.kind != newProgram.kind) return HotReloadPlan.Cold("widget kind changed")
    if (old.program.needsLinux != newProgram.needsLinux) return HotReloadPlan.Cold("linux requirement changed")

    val oldByName = old.program.globals.withIndex().associateBy { it.value.name }

    val stateMatches = HashMap<Int, Int>()
    val sampledMatches = HashMap<Int, Int>()
    val sourceKeepLive = HashMap<Int, Int>()

    val candidateCells = Array<Value>(newProgram.globals.size) { Null }
    val candidateHost = ReadOnlyHost(old, newProgram, candidateCells)
    val candidateEnv = Env.root(candidateHost)
    candidateHost.env = candidateEnv

    newProgram.globals.forEachIndexed { i, g ->
        when (g) {
            is Global.Asset -> candidateCells[i] = g.value
            is Global.State -> {
                val match = oldByName[g.name]
                val oldState = match?.value as? Global.State
                if (oldState != null) {
                    val secretOk =
                        (!oldState.secret && !g.secret) ||
                            (oldState.secret == g.secret && old.program.secretHosts[g.name] == newProgram.secretHosts[g.name])
                    if (secretOk) {
                        stateMatches[i] = match.index
                        candidateCells[i] = old.read(match.index)
                        return@forEachIndexed
                    }
                }
                candidateCells[i] = safeEval(g.init, candidateEnv) ?: Null
            }
            is Global.Sampled -> {
                val match = oldByName[g.name]
                val oldSampled = match?.value as? Global.Sampled
                if (oldSampled != null && oldSampled.keep == g.keep && oldSampled.prev == g.prev && oldSampled.ofKey == g.ofKey) {
                    sampledMatches[i] = match.index
                    candidateCells[i] = old.read(match.index)
                }
            }
            is Global.Source -> {
                val match = oldByName[g.name]
                val oldSource = match?.value as? Global.Source
                if (oldSource != null) {
                    candidateCells[i] = old.read(match.index)
                }
            }
            is Global.Let -> {
                candidateCells[i] = safeEval(g.value, candidateEnv) ?: Null
            }
            is Global.InputPort -> {
                candidateCells[i] = Null
            }
        }
    }

    newProgram.globals.forEachIndexed { i, g ->
        if (g !is Global.Source) return@forEachIndexed
        val match = oldByName[g.name] ?: return@forEachIndexed
        val oldSource = match.value as? Global.Source ?: return@forEachIndexed
        if (oldSource.kind != g.kind ||
            oldSource.json != g.json ||
            oldSource.status != g.status ||
            oldSource.optional != g.optional ||
            oldSource.every != g.every ||
            oldSource.timeout != g.timeout ||
            (oldSource.exprKey.isNotEmpty() && g.exprKey.isNotEmpty() && oldSource.exprKey != g.exprKey)
        ) {
            return@forEachIndexed
        }
        val oldSecretHosts = old.program.secretHosts.filterValues { it.isNotEmpty() }
        val newSecretHosts = newProgram.secretHosts.filterValues { it.isNotEmpty() }
        if (g.kind == "http" || g.kind == "ws") {
            if (oldSecretHosts != newSecretHosts) return@forEachIndexed
        }
        val oldInputs = sourceInputs(oldSource, old.root)
        val newInputs = sourceInputs(g, candidateEnv)
        if (oldInputs != newInputs) return@forEachIndexed
        sourceKeepLive[i] = match.index
    }

    val oldTriggersById = old.program.triggers.withIndex().groupBy { triggerIdentity(it.value, old.program) }
    val newTriggersById = newProgram.triggers.withIndex().groupBy { triggerIdentity(it.value, newProgram) }
    val triggerMatches = HashMap<Int, Int>()
    for ((id, newList) in newTriggersById) {
        if (newList.size != 1) continue
        val oldList = oldTriggersById[id] ?: continue
        if (oldList.size != 1) continue
        triggerMatches[newList[0].index] = oldList[0].index
    }

    val oldNodes = indexProgramNodes(old.program)
    val newNodes = indexProgramNodes(newProgram)
    val nodeMatches = HashMap<String, String>()
    for ((path, meta) in newNodes.elements) {
        val oldMeta = oldNodes.elements[path] ?: continue
        if (oldMeta.kind != meta.kind) continue
        if (!meta.hasExplicitKey) {
            val oldCount = oldNodes.containerKindCounts[meta.parentPath to meta.kind] ?: 0
            val newCount = newNodes.containerKindCounts[meta.parentPath to meta.kind] ?: 0
            if (oldCount != newCount) continue
        }
        nodeMatches[path] = oldMeta.key
    }

    return HotReloadPlan.Hot(
        stateMatches = stateMatches,
        sampledMatches = sampledMatches,
        sourceKeepLive = sourceKeepLive,
        triggerMatches = triggerMatches,
        nodeMatches = nodeMatches,
        oldNodes = oldNodes,
        newNodes = newNodes,
    )
}
