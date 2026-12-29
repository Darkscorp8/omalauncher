package dev.omalauncher.widgets.lang

import java.io.File
import java.util.concurrent.ConcurrentHashMap

class LauncherModules private constructor(
    private val files: ModuleResolver,
    private val rejected: MutableMap<String, String>,
    private val picked: MutableMap<String, PickedModule>,
    private val trying: Set<String>,
) : ModuleResolver {
    constructor(files: ModuleResolver) : this(files, ConcurrentHashMap(), ConcurrentHashMap(), emptySet())

    val rejections: Map<String, String> get() = rejected

    private class PickedModule(val sourceName: String, val resolved: ResolvedModule)

    override fun resolve(name: String): ResolvedModule? {
        if (ModuleResolver.validateName(name) != null) return null
        val module = name.removeSuffix(".owl")
        if (!module.startsWith(PREFIX)) return files.resolve(name)
        if (module in trying) return files.resolve(module)
        picked[module]?.let {
            if ((files as? FileModuleResolver)?.authorized(it.sourceName) != false) return it.resolved
            picked.remove(module, it)
        }
        val own = files.resolve(module)
        val stockName = STOCK_PREFIX + module.removePrefix(PREFIX)
        val stock = files.resolve(stockName) ?: return own
        val problem = own?.let { problemOf(module, it, stock) }
        if (problem != null) rejected[module] = problem else rejected.remove(module)
        val useOwn = own != null && problem == null
        val chosen = if (useOwn) checkNotNull(own) else stock
        val resolved = ResolvedModule(name, chosen.path, chosen.text, chosen.digest, fromLauncher = true)
        picked[module] = PickedModule(if (useOwn) module else stockName, resolved)
        return resolved
    }

    private fun problemOf(
        module: String,
        own: ResolvedModule,
        stock: ResolvedModule,
    ): String? {
        val offered =
            try {
                exports(own.text)
            } catch (e: CompileError) {
                return "${own.path}: ${Source(own.text).format(e)}"
            }
        val names = exports(stock.text)
        val missing = missingFrom(own, stock, offered, names)
        if (missing != null) return missing
        val probe = "widget \"probe\" {\n  meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }\n  import ${names.keys.joinToString()} from \"$module\"\n  Text { text: \"\" }\n}\n"
        return try {
            Compiler.compile(probe, "en", LauncherModules(files, ConcurrentHashMap(), ConcurrentHashMap(), trying + module))
            null
        } catch (e: CompileError) {
            Source(probe).format(e)
        }
    }

    private fun missingFrom(
        own: ResolvedModule,
        stock: ResolvedModule,
        offered: Map<String, Export>,
        expected: Map<String, Export>,
    ): String? {
        for ((name, wanted) in expected) {
            val has = offered[name] ?: return "${own.path}: it has to export '$name', as ${stock.path} does"
            if (has.component != wanted.component) return "${own.path}: '$name' has to be a ${if (wanted.component) "component" else "function"}, as in ${stock.path}"
            if (!wanted.component) {
                if (has.params.size != wanted.params.size) return "${own.path}: function '$name' has to take ${wanted.params.size} arguments, as in ${stock.path}"
                continue
            }
            (wanted.params - has.params).firstOrNull()?.let { return "${own.path}: component '$name' has to take '$it', as in ${stock.path}" }
            (has.required - wanted.required).firstOrNull()?.let { return "${own.path}: component '$name' needs a default for '$it', which its users don't give" }
        }
        return null
    }

    private class Export(
        val component: Boolean,
        val params: List<String>,
        val required: Set<String>,
    )

    private fun exports(text: String): Map<String, Export> =
        Parser.parseModule(text).body.decls.mapNotNull { d ->
            when (d) {
                is Decl.Component ->
                    if (d.exported) d.name to Export(true, d.params.map { it.name }, d.params.filter { it.default == null }.mapTo(HashSet()) { it.name }) else null
                is Decl.Fn -> if (d.exported) d.name to Export(false, d.params, emptySet()) else null
                else -> null
            }
        }.toMap()

    companion object {
        const val FOLDER = "launcher"
        const val STOCK_FOLDER = "launcher-stock"
        private const val PREFIX = "$FOLDER/"
        private const val STOCK_PREFIX = "$STOCK_FOLDER/"

        fun inFolder(
            components: File,
            readBytes: (File) -> ByteArray = File::readBytes,
        ) = LauncherModules(FileModuleResolver(components, readBytes))

        fun inPreparedFolder(components: File, read: (File) -> PreparedSourceBytes) =
            LauncherModules(FileModuleResolver.fromPrepared(components, read))
    }
}
