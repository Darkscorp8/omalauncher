package dev.omalauncher.widgets.lang

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class CompileCancelledException : RuntimeException("compilation cancelled")

class RevisionGate {
    private val revisions = ConcurrentHashMap<String, String>()

    fun begin(
        key: String,
        digest: String,
    ): () -> Boolean {
        revisions[key] = digest
        return { revisions[key] != digest }
    }

    fun isCurrent(
        key: String,
        digest: String,
    ): Boolean = revisions[key] == digest

    fun clear(key: String) {
        revisions.remove(key)
    }
}

internal class DeclEffects(
    val needs: Triple<Int, String, Int>? = null,
    val mixNeeds: Triple<Int, String, Int>? = null,
    val commands: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val scripts: List<String> = emptyList(),
    val shaders: List<String?> = emptyList(),
    val guest: Boolean = false,
    val animated: Boolean = false,
    val terminal: Boolean = false,
    val browser: Boolean = false,
    val webAt: Int? = null,
    val screenAction: Int? = null,
    val openScreen: Int? = null,
    val textsRtl: Boolean = false,
    val secretHosts: Map<String, Set<String>> = emptyMap(),
    val nodes: Int = 0,
)

internal class CachedModule(
    val name: String,
    val moduleDigest: String,
    val language: String,
    val compilerLevel: Int,
    val dependencyDigests: Map<String, String>,
    val scope: Compiler.ModuleScope,
    val effects: DeclEffects,
)

internal class CachedDecl(
    val kind: String,
    val baseLine: Int,
    val baseCol: Int,
    val value: Any,
    val effects: DeclEffects,
    val declLocs: List<String> = emptyList(),
)

private class CachedProgram(
    val sourceDigest: String,
    val language: String,
    val compilerLevel: Int,
    val dependencyDigests: Map<String, String>,
    val program: Program,
)

class CompileCache(
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_BYTES: Long = 4L shl 20
    }

    private enum class EntryKind {
        AST,
        MODULE,
        DECL,
        PROGRAM,
    }

    private class CacheEntry(
        val kind: EntryKind,
        val bytes: Long,
        val value: Any,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, CacheEntry>(64, 0.75f, true)
    private var totalBytes: Long = 0L

    private val _astHits = AtomicLong(0L)
    private val _astMisses = AtomicLong(0L)
    private val _moduleHits = AtomicLong(0L)
    private val _moduleMisses = AtomicLong(0L)
    private val _declHits = AtomicLong(0L)
    private val _declMisses = AtomicLong(0L)
    private val _programHits = AtomicLong(0L)
    private val _programMisses = AtomicLong(0L)

    val astHits: Long get() = _astHits.get()
    val astMisses: Long get() = _astMisses.get()
    val moduleHits: Long get() = _moduleHits.get()
    val moduleMisses: Long get() = _moduleMisses.get()
    val declHits: Long get() = _declHits.get()
    val declMisses: Long get() = _declMisses.get()
    val programHits: Long get() = _programHits.get()
    val programMisses: Long get() = _programMisses.get()

    fun usedBytes(): Long = synchronized(lock) { totalBytes }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun clear(): Long = evictTo(0L)

    fun evictTo(targetBytes: Long): Long =
        synchronized(lock) {
            val target = targetBytes.coerceAtLeast(0L)
            val before = totalBytes
            val it = entries.entries.iterator()
            while (totalBytes > target && it.hasNext()) {
                val e = it.next()
                totalBytes -= e.value.bytes
                it.remove()
            }
            if (totalBytes < 0L) totalBytes = 0L
            (before - totalBytes).coerceAtLeast(0L)
        }

    fun compile(
        src: String,
        language: String = phoneLanguage(),
        modules: ModuleResolver? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Program = Compiler.compile(src, language, modules, this, isCancelled)

    internal fun getOrParseWidget(
        src: String,
        digest: String,
    ): WidgetAst {
        val key = "ast:w:$digest"
        synchronized(lock) {
            val hit = entries[key]?.value as? WidgetAst
            if (hit != null) {
                _astHits.incrementAndGet()
                return hit
            }
        }
        _astMisses.incrementAndGet()
        val parsed = Parser.parse(src)
        put(key, EntryKind.AST, src.length * 2L + 256L, parsed)
        return parsed
    }

    internal fun getOrParseModule(
        src: String,
        digest: String,
    ): ModuleAst {
        val key = "ast:m:$digest"
        synchronized(lock) {
            val hit = entries[key]?.value as? ModuleAst
            if (hit != null) {
                _astHits.incrementAndGet()
                return hit
            }
        }
        _astMisses.incrementAndGet()
        val parsed = Parser.parseModule(src)
        put(key, EntryKind.AST, src.length * 2L + 256L, parsed)
        return parsed
    }

    internal fun getProgram(
        sourceDigest: String,
        language: String,
        compilerLevel: Int,
        modules: ModuleResolver?,
    ): Program? {
        val key = "prog:$compilerLevel:$language:$sourceDigest"
        val cached =
            synchronized(lock) {
                entries[key]?.value as? CachedProgram
            }
        if (cached == null) {
            _programMisses.incrementAndGet()
            return null
        }
        if (cached.dependencyDigests.isNotEmpty()) {
            if (modules == null) {
                _programMisses.incrementAndGet()
                return null
            }
            for ((depName, depDigest) in cached.dependencyDigests) {
                val current = modules.resolve(depName)?.digest
                if (current != depDigest) {
                    _programMisses.incrementAndGet()
                    return null
                }
            }
        }
        _programHits.incrementAndGet()
        return cached.program
    }

    internal fun putProgram(
        sourceDigest: String,
        language: String,
        compilerLevel: Int,
        srcLength: Int,
        program: Program,
    ) {
        val key = "prog:$compilerLevel:$language:$sourceDigest"
        val bytes = srcLength * 4L + program.nodeCount * 256L + program.globals.size * 128L + 1024L
        put(
            key,
            EntryKind.PROGRAM,
            bytes,
            CachedProgram(sourceDigest, language, compilerLevel, program.dependencies, program),
        )
    }

    internal fun getModule(
        name: String,
        moduleDigest: String,
        language: String,
        compilerLevel: Int,
        modules: ModuleResolver,
        importStack: List<String>,
        currentDepsCount: Int,
        maxModules: Int,
    ): CachedModule? {
        val key = "mod:$compilerLevel:$language:$name:$moduleDigest"
        val cached =
            synchronized(lock) {
                entries[key]?.value as? CachedModule
            }
        if (cached == null) {
            _moduleMisses.incrementAndGet()
            return null
        }
        if (cached.dependencyDigests.keys.any { it in importStack }) {
            _moduleMisses.incrementAndGet()
            return null
        }
        if (currentDepsCount + cached.dependencyDigests.size + 1 > maxModules) {
            _moduleMisses.incrementAndGet()
            return null
        }
        for ((depName, depDigest) in cached.dependencyDigests) {
            if (modules.resolve(depName)?.digest != depDigest) {
                _moduleMisses.incrementAndGet()
                return null
            }
        }
        _moduleHits.incrementAndGet()
        return cached
    }

    internal fun putModule(
        name: String,
        moduleDigest: String,
        language: String,
        compilerLevel: Int,
        srcLength: Int,
        dependencyDigests: Map<String, String>,
        scope: Compiler.ModuleScope,
        effects: DeclEffects,
    ) {
        val key = "mod:$compilerLevel:$language:$name:$moduleDigest"
        val bytes = srcLength * 2L + 512L
        put(
            key,
            EntryKind.MODULE,
            bytes,
            CachedModule(name, moduleDigest, language, compilerLevel, dependencyDigests, scope, effects),
        )
    }

    internal fun getDecl(key: String): CachedDecl? {
        val hit =
            synchronized(lock) {
                entries[key]?.value as? CachedDecl
            }
        if (hit != null) {
            _declHits.incrementAndGet()
        } else {
            _declMisses.incrementAndGet()
        }
        return hit
    }

    internal fun putDecl(
        key: String,
        bytes: Long,
        entry: CachedDecl,
    ) {
        put(key, EntryKind.DECL, bytes, entry)
    }

    private fun put(
        key: String,
        kind: EntryKind,
        bytes: Long,
        value: Any,
    ) {
        if (maxBytes <= 0L || bytes > maxBytes) return
        synchronized(lock) {
            entries.remove(key)?.let { totalBytes -= it.bytes }
            entries[key] = CacheEntry(kind, bytes, value)
            totalBytes += bytes
            if (totalBytes > maxBytes) {
                val it = entries.entries.iterator()
                while (totalBytes > maxBytes && it.hasNext()) {
                    val e = it.next()
                    if (e.key == key) continue
                    totalBytes -= e.value.bytes
                    it.remove()
                }
            }
        }
    }
}

internal fun Body.canonical(): String {
    val sb = StringBuilder()
    sb.append("B(")
    props.forEach { sb.append(it.name).append(':').append(it.value.canonical()).append(';') }
    sb.append('|')
    handlers.forEach { h ->
        sb.append(h.name).append('{')
        h.stmts.forEach { sb.append(it.canonical()).append(';') }
        sb.append('}')
    }
    sb.append('|')
    animations.forEach { sb.append(it.name).append(':').append(it.value.canonical()).append(';') }
    sb.append('|')
    items.forEach { sb.append(it.canonical()).append(';') }
    sb.append('|')
    decls.forEach { sb.append(it.canonical()).append(';') }
    sb.append(')')
    return sb.toString()
}

internal fun Stmt.canonical(): String =
    when (this) {
        is Stmt.Assign -> "set:$name=${value.canonical()}"
        is Stmt.Do -> "do:${call.canonical()}"
        is Stmt.If -> "if:${cond.canonical()}{${then.joinToString(";") { it.canonical() }}}{${orElse.joinToString(";") { it.canonical() }}}"
        is Stmt.Let -> "let:$name=${value.canonical()}"
        is Stmt.Atomic -> "atomic{${body.joinToString(";") { it.canonical() }}}"
    }

internal fun Item.canonical(): String =
    when (this) {
        is Item.Node -> "N:$type{${body.canonical()}}"
        is Item.If -> "I:${cond.canonical()}{${then.canonical()}}{${orElse?.canonical().orEmpty()}}"
        is Item.For -> "F:$name,$index,${list.canonical()},${key?.canonical().orEmpty()}{${body.canonical()}}"
        is Item.Call -> "C:${call.canonical()}{${body?.canonical().orEmpty()}}"
        is Item.Let -> "L:$name=${value.canonical()}"
    }

internal fun Decl.canonical(): String =
    when (this) {
        is Decl.Source -> "src:$name:${expr.canonical()}:${every?.canonical()}:$json:${timeout?.canonical()}:$status:$optional"
        is Decl.State -> "st:$name:${init.canonical()}:$persist:$secret"
        is Decl.Let -> "let:$name:${value.canonical()}:$persist"
        is Decl.Asset -> "asset:$name:$base64"
        is Decl.Component -> {
            val ps = params.joinToString(",") { "${it.name}:${it.type?.label().orEmpty()}=${it.default?.canonical().orEmpty()}" }
            "comp:$exported:$name($ps){${body.canonical()}}"
        }
        is Decl.Fn -> "fn:$exported:$name(${params.joinToString(",")}){${body.canonical()}}"
        is Decl.Import -> "imp:$from(${entries.joinToString(",") { "${it.name}->${it.localName}" }})"
        is Decl.Meta -> "meta(${fields.joinToString(",") { "${it.name}:${it.value.canonical()}" }})"
        is Decl.Trigger -> "trig:$kind:$first:$each:${expr.canonical()}{${stmts.joinToString(";") { it.canonical() }}}"
        is Decl.Strings -> "str(${sets.joinToString(";") { (lang, props) -> "$lang{${props.joinToString(",") { "${it.name}:${it.value.canonical()}" }}}" }})"
        is Decl.Requires -> "req(${fields.joinToString(",") { "${it.name}:${it.value.canonical()}" }})"
        is Decl.InputPort -> "in:$name:${type?.label().orEmpty()}"
        is Decl.OutputPort -> "out:$name:${type?.label().orEmpty()}:${requires.sorted().joinToString(",")}"
    }

internal fun collectReferencedNames(
    expr: Expr,
    out: MutableSet<String>,
) {
    when (expr) {
        is Expr.Lit -> {}
        is Expr.Name -> out += expr.name
        is Expr.Interp -> expr.parts.forEach { collectReferencedNames(it, out) }
        is Expr.ListLit -> expr.items.forEach { collectReferencedNames(it, out) }
        is Expr.MapLit -> expr.entries.forEach { collectReferencedNames(it.second, out) }
        is Expr.Unary -> collectReferencedNames(expr.e, out)
        is Expr.Binary -> {
            collectReferencedNames(expr.a, out)
            collectReferencedNames(expr.b, out)
        }
        is Expr.Cond -> {
            collectReferencedNames(expr.c, out)
            collectReferencedNames(expr.a, out)
            collectReferencedNames(expr.b, out)
        }
        is Expr.Member -> collectReferencedNames(expr.e, out)
        is Expr.Index -> {
            collectReferencedNames(expr.e, out)
            collectReferencedNames(expr.index, out)
        }
        is Expr.Call -> {
            out += expr.name
            expr.args.forEach { collectReferencedNames(it, out) }
            expr.named.forEach { collectReferencedNames(it.second, out) }
        }
        is Expr.Lambda -> collectReferencedNames(expr.body, out)
    }
}

internal fun collectReferencedNames(
    stmt: Stmt,
    out: MutableSet<String>,
) {
    when (stmt) {
        is Stmt.Assign -> {
            out += stmt.name
            collectReferencedNames(stmt.value, out)
        }
        is Stmt.Do -> collectReferencedNames(stmt.call, out)
        is Stmt.If -> {
            collectReferencedNames(stmt.cond, out)
            stmt.then.forEach { collectReferencedNames(it, out) }
            stmt.orElse.forEach { collectReferencedNames(it, out) }
        }
        is Stmt.Let -> collectReferencedNames(stmt.value, out)
        is Stmt.Atomic -> stmt.body.forEach { collectReferencedNames(it, out) }
    }
}

internal fun collectReferencedNames(
    item: Item,
    out: MutableSet<String>,
) {
    when (item) {
        is Item.Node -> {
            out += item.type
            collectReferencedNames(item.body, out)
        }
        is Item.If -> {
            collectReferencedNames(item.cond, out)
            collectReferencedNames(item.then, out)
            item.orElse?.let { collectReferencedNames(it, out) }
        }
        is Item.For -> {
            collectReferencedNames(item.list, out)
            item.key?.let { collectReferencedNames(it, out) }
            collectReferencedNames(item.body, out)
        }
        is Item.Call -> {
            out += item.call.name
            item.call.args.forEach { collectReferencedNames(it, out) }
            item.call.named.forEach { collectReferencedNames(it.second, out) }
            item.body?.let { collectReferencedNames(it, out) }
        }
        is Item.Let -> collectReferencedNames(item.value, out)
    }
}

internal fun collectReferencedNames(
    body: Body,
    out: MutableSet<String>,
) {
    body.props.forEach { collectReferencedNames(it.value, out) }
    body.handlers.forEach { h -> h.stmts.forEach { collectReferencedNames(it, out) } }
    body.animations.forEach { collectReferencedNames(it.value, out) }
    body.items.forEach { collectReferencedNames(it, out) }
}
