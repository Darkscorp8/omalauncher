package dev.omalauncher.widgets.lang

data class CaptureInfo(
    val name: String,
    val kind: String,
    val write: Boolean,
    val secret: Boolean,
)

data class ExtractionReport(
    val componentName: String,
    val moduleName: String,
    val helpersToCopy: List<String>,
    val helpersToMove: List<String>,
    val captures: List<CaptureInfo>,
    val actions: List<String>,
    val blockers: List<String>,
) {
    val canExtract: Boolean get() = blockers.isEmpty()
}

data class ExtractionPlan(
    val report: ExtractionReport,
    val updatedWidgetSrc: String?,
    val updatedModuleSrc: String?,
    val errors: List<String>,
)

data class LocalCopyPlan(
    val componentName: String,
    val moduleName: String,
    val copiedHelpers: List<String>,
    val updatedWidgetSrc: String?,
    val errors: List<String>,
)

object ComponentExtractor {
    fun analyzeExtraction(
        widgetSrc: String,
        componentName: String,
        moduleName: String,
        moduleSrc: String? = null,
    ): ExtractionReport {
        val ast = Parser.parse(widgetSrc)
        val decls = ast.body.decls
        val components = decls.filterIsInstance<Decl.Component>().associateBy { it.name }
        val target = components[componentName]
            ?: return ExtractionReport(componentName, moduleName, emptyList(), emptyList(), emptyList(), emptyList(), listOf("component '$componentName' not found"))

        val globals = HashMap<String, Pair<String, Boolean>>()
        for (d in decls) {
            when (d) {
                is Decl.State -> globals[d.name] = "state" to d.secret
                is Decl.Source -> globals[d.name] = "source" to false
                is Decl.Let -> globals[d.name] = "let" to false
                is Decl.Asset -> globals[d.name] = "asset" to false
                is Decl.Strings -> globals[d.name] = "strings" to false
                is Decl.InputPort -> globals[d.name] = "input" to false
                is Decl.OutputPort -> globals[d.name] = "output" to false
                else -> {}
            }
        }

        val usedInTarget = linkedSetOf<String>()
        collectUsedComponents(target.body, components.keys, usedInTarget)
        val closure = linkedSetOf<String>()
        val queue = ArrayDeque(usedInTarget)
        while (queue.isNotEmpty()) {
            val h = queue.removeFirst()
            if (h == componentName || !closure.add(h)) continue
            components[h]?.let { comp ->
                val nested = linkedSetOf<String>()
                collectUsedComponents(comp.body, components.keys, nested)
                queue.addAll(nested)
            }
        }

        val usedOutside = linkedSetOf<String>()
        collectUsedComponents(ast.body, components.keys, usedOutside, skipComponents = closure + componentName)

        val helpersToCopy = closure.filter { it in usedOutside }
        val helpersToMove = closure.filter { it !in usedOutside }

        val captures = LinkedHashMap<String, CaptureInfo>()
        val actions = LinkedHashSet<String>()
        val forbiddenNodes = LinkedHashSet<String>()
        for (cName in listOf(componentName) + closure) {
            val comp = components[cName] ?: continue
            scanComponentOwnership(comp, globals, captures, actions, forbiddenNodes)
        }

        val blockers = ArrayList<String>()
        ModuleResolver.validateName(moduleName)?.let { blockers += it }
        if (target.name in KINDS) blockers += "'${target.name}' shadows a built-in node"
        for (cap in captures.values) {
            val what = if (cap.secret) "secret state '${cap.name}'" else "${cap.kind} '${cap.name}'"
            val hint =
                when {
                    cap.secret -> "keep secrets in the widget; pass non-secret display data as parameters"
                    cap.write -> "pass a state parameter (e.g. active) and an event parameter (e.g. onSelect), or wrap in Box { onTap: ... }"
                    else -> "pass '${cap.name}' as a parameter"
                }
            blockers += "captures $what (${if (cap.write) "read/write" else "read"}): $hint"
        }
        for (act in actions) {
            blockers += "runs action '$act(...)': pass an event parameter (e.g. onTap) and run '$act(...)' in the widget"
        }
        for (node in forbiddenNodes) {
            blockers += "uses $node: keep $node in the widget"
        }

        if (moduleSrc != null) {
            val modAst = Parser.parseModule(moduleSrc)
            val existingNames = modAst.body.decls.filterIsInstance<Decl.Component>().map { it.name }.toSet()
            if (componentName in existingNames) blockers += "module '$moduleName' already defines '$componentName'"
            for (h in closure) {
                if (h in existingNames) blockers += "module '$moduleName' already defines helper '$h'"
            }
        }

        return ExtractionReport(
            componentName = componentName,
            moduleName = moduleName,
            helpersToCopy = helpersToCopy,
            helpersToMove = helpersToMove,
            captures = captures.values.toList(),
            actions = actions.toList(),
            blockers = blockers,
        )
    }

    fun planExtraction(
        widgetSrc: String,
        componentName: String,
        moduleName: String,
        moduleSrc: String? = null,
        resolver: ModuleResolver? = null,
    ): ExtractionPlan {
        val report = analyzeExtraction(widgetSrc, componentName, moduleName, moduleSrc)
        if (!report.canExtract) {
            return ExtractionPlan(report, null, null, report.blockers)
        }
        val ast = Parser.parse(widgetSrc)
        val tokens = Lexer(widgetSrc).run()
        val decls = ast.body.decls
        val declSpans = decls.filterIsInstance<Decl.Component>().associate { it.name to spanOfDecl(widgetSrc, tokens, it.pos) }
        val targetSpan = declSpans[componentName]
            ?: return ExtractionPlan(report, null, null, listOf("can't locate '$componentName' in source"))

        val moduleAdditions = StringBuilder()
        for (h in report.helpersToCopy + report.helpersToMove) {
            val span = declSpans[h] ?: continue
            moduleAdditions.append(widgetSrc.substring(span.start, span.end).trim()).append("\n\n")
        }
        moduleAdditions.append("export ").append(widgetSrc.substring(targetSpan.start, targetSpan.end).trim()).append("\n")

        val nextModuleSrc =
            if (moduleSrc.isNullOrBlank()) {
                moduleAdditions.toString()
            } else {
                moduleSrc.trimEnd() + "\n\n" + moduleAdditions.toString()
            }

        val toRemove = (report.helpersToMove + componentName).mapNotNull { declSpans[it] }.sortedBy { it.start }
        val importLine = "${indentAt(widgetSrc, targetSpan.start)}import $componentName from \"$moduleName\""
        val nextWidgetBuilder = StringBuilder()
        var cursor = 0
        var insertedImport = false
        for (span in toRemove) {
            val lineStart = lineStart(widgetSrc, span.start)
            val lineEnd = lineEndWithNewline(widgetSrc, span.end)
            if (cursor < lineStart) nextWidgetBuilder.append(widgetSrc, cursor, lineStart)
            if (!insertedImport) {
                nextWidgetBuilder.append(importLine).append('\n')
                insertedImport = true
            }
            cursor = lineEnd
        }
        if (cursor < widgetSrc.length) nextWidgetBuilder.append(widgetSrc, cursor, widgetSrc.length)
        val rewrittenSrc = nextWidgetBuilder.toString()
        val checkResolver =
            ModuleResolver { name ->
                if (name == moduleName) ResolvedModule(name, "components/$name.owl", nextModuleSrc) else resolver?.resolve(name)
            }
        val newestLevelsSrc = ensureMeta(ensureMeta(rewrittenSrc, "owl", Compiler.LEVEL), "mix", Compiler.MIX_LEVEL)
        val needs =
            try {
                Compiler.compile(newestLevelsSrc, modules = checkResolver).needs
            } catch (e: CompileError) {
                return ExtractionPlan(report, null, null, listOf(Source(newestLevelsSrc).format(e)))
            }
        val nextWidgetSrc = withNeededLevels(rewrittenSrc, needs)
        val compileError =
            try {
                Compiler.compile(nextWidgetSrc, modules = checkResolver)
                null
            } catch (e: CompileError) {
                Source(nextWidgetSrc).format(e)
            }
        if (compileError != null) {
            return ExtractionPlan(report, null, null, listOf(compileError))
        }
        return ExtractionPlan(report, nextWidgetSrc, nextModuleSrc, emptyList())
    }

    private fun withNeededLevels(
        src: String,
        needs: LevelNeeds,
    ): String {
        val withOwl = if (needs.owl > 1) ensureMeta(src, "owl", needs.owl) else src
        return if (needs.mix > 0) ensureMeta(withOwl, "mix", needs.mix) else withOwl
    }

    fun planLocalCopy(
        widgetSrc: String,
        componentName: String,
        resolver: ModuleResolver,
    ): LocalCopyPlan {
        val ast = Parser.parse(widgetSrc)
        val tokens = Lexer(widgetSrc).run()
        var foundImport: Decl.Import? = null
        var foundEntry: Decl.ImportEntry? = null
        for (d in ast.body.decls) {
            if (d is Decl.Import) {
                val entry = d.entries.firstOrNull { it.localName == componentName }
                if (entry != null) {
                    foundImport = d
                    foundEntry = entry
                    break
                }
            }
        }
        if (foundImport == null || foundEntry == null) {
            return LocalCopyPlan(componentName, "", emptyList(), null, listOf("'$componentName' is not an imported component"))
        }
        val mod = resolver.resolve(foundImport.from)
            ?: return LocalCopyPlan(componentName, foundImport.from, emptyList(), null, listOf("can't find module '${foundImport.from}'"))
        val modAst = Parser.parseModule(mod.text)
        val modTokens = Lexer(mod.text).run()
        val modComponents = modAst.body.decls.filterIsInstance<Decl.Component>().associateBy { it.name }
        val modFunctions = modAst.body.decls.filterIsInstance<Decl.Fn>().associateBy { it.name }
        val targetDecl = modComponents[foundEntry.name]
        val targetFn = modFunctions[foundEntry.name]
        if (targetDecl == null && targetFn == null) {
            return LocalCopyPlan(componentName, foundImport.from, emptyList(), null, listOf("module '${foundImport.from}' has no component or function '${foundEntry.name}'"))
        }

        val helpers = linkedSetOf<String>()
        val fnHelpers = linkedSetOf<String>()
        if (targetDecl != null) {
            val queue = ArrayDeque<String>()
            collectUsedComponents(targetDecl.body, modComponents.keys, queue)
            while (queue.isNotEmpty()) {
                val h = queue.removeFirst()
                if (h == foundEntry.name || !helpers.add(h)) continue
                modComponents[h]?.let { comp ->
                    val nested = linkedSetOf<String>()
                    collectUsedComponents(comp.body, modComponents.keys, nested)
                    queue.addAll(nested)
                }
            }
            val fnQueue = ArrayDeque<String>()
            targetDecl.params.forEach { it.default?.let { e -> collectUsedFunctionsInExpr(e, modFunctions.keys, fnQueue) } }
            collectUsedFunctionsInBody(targetDecl.body, modFunctions.keys, fnQueue)
            for (h in helpers) {
                modComponents[h]?.let { comp ->
                    comp.params.forEach { it.default?.let { e -> collectUsedFunctionsInExpr(e, modFunctions.keys, fnQueue) } }
                    collectUsedFunctionsInBody(comp.body, modFunctions.keys, fnQueue)
                }
            }
            while (fnQueue.isNotEmpty()) {
                val f = fnQueue.removeFirst()
                if (!fnHelpers.add(f)) continue
                modFunctions[f]?.let { fn ->
                    val nested = linkedSetOf<String>()
                    collectUsedFunctionsInExpr(fn.body, modFunctions.keys, nested)
                    fnQueue.addAll(nested)
                }
            }
        } else {
            val fnQueue = ArrayDeque<String>()
            collectUsedFunctionsInExpr(targetFn!!.body, modFunctions.keys, fnQueue)
            while (fnQueue.isNotEmpty()) {
                val f = fnQueue.removeFirst()
                if (f == foundEntry.name || !fnHelpers.add(f)) continue
                modFunctions[f]?.let { fn ->
                    val nested = linkedSetOf<String>()
                    collectUsedFunctionsInExpr(fn.body, modFunctions.keys, nested)
                    fnQueue.addAll(nested)
                }
            }
        }

        val localNames = ast.body.decls.filterIsInstance<Decl.Component>().map { it.name }.toMutableSet()
        val helperRenames = HashMap<String, String>()
        for (h in helpers) {
            var candidate = h
            var n = 2
            while (candidate in localNames || candidate in KINDS || candidate == componentName) {
                candidate = "${h}$n"
                n++
            }
            if (candidate != h) helperRenames[h] = candidate
            localNames += candidate
        }
        val localFnNames =
            ast.body.decls
                .filter { it is Decl.Fn || it is Decl.Let || it is Decl.State || it is Decl.Source || it is Decl.Asset || it is Decl.Strings || it is Decl.InputPort || it is Decl.OutputPort }
                .map { it.name }
                .toMutableSet()
        for (f in fnHelpers) {
            var candidate = f
            var n = 2
            while (candidate in localFnNames || candidate in Builtins.all || candidate in Builtins.actions || candidate == componentName) {
                candidate = "${f}$n"
                n++
            }
            if (candidate != f) helperRenames[f] = candidate
            localFnNames += candidate
        }
        val renames = HashMap(helperRenames)
        if (foundEntry.alias != null) renames[foundEntry.name] = foundEntry.alias

        val inlined = StringBuilder()
        val indent = indentAt(widgetSrc, foundImport.pos)
        for (f in fnHelpers) {
            val fn = modFunctions[f] ?: continue
            val raw = mod.text.substring(fn.pos, fn.endPos).trim()
            val rewritten = renameComponents(stripExport(raw), renames)
            inlined.append(indentBlock(rewritten, indent)).append("\n\n")
        }
        for (h in helpers) {
            val comp = modComponents[h] ?: continue
            val span = spanOfDecl(mod.text, modTokens, comp.pos)
            val raw = mod.text.substring(span.start, span.end).trim()
            val rewritten = renameComponents(stripExport(raw), renames)
            inlined.append(indentBlock(rewritten, indent)).append("\n\n")
        }
        if (targetDecl != null) {
            val targetSpan = spanOfDecl(mod.text, modTokens, targetDecl.pos)
            val targetRaw = mod.text.substring(targetSpan.start, targetSpan.end).trim()
            val targetRewritten = renameComponents(stripExport(targetRaw), renames)
            inlined.append(indentBlock(targetRewritten, indent)).append('\n')
        } else {
            val targetRaw = mod.text.substring(targetFn!!.pos, targetFn.endPos).trim()
            val targetRewritten = renameComponents(stripExport(targetRaw), renames)
            inlined.append(indentBlock(targetRewritten, indent)).append('\n')
        }

        val importSpan = spanOfImport(widgetSrc, tokens, foundImport.pos)
        val replacementImport =
            if (foundImport.entries.size == 1) {
                ""
            } else {
                val kept = foundImport.entries.filter { it !== foundEntry }.joinToString(", ") { e -> if (e.alias != null) "${e.name} as ${e.alias}" else e.name }
                "import $kept from \"${foundImport.from}\"\n"
            }

        val lineStart = lineStart(widgetSrc, importSpan.start)
        val lineEnd = lineEndWithNewline(widgetSrc, importSpan.end)
        val nextWidgetSrc =
            buildString {
                append(widgetSrc, 0, lineStart)
                if (replacementImport.isNotEmpty()) append(indent).append(replacementImport)
                append(inlined)
                append(widgetSrc, lineEnd, widgetSrc.length)
            }

        val compileError =
            try {
                Compiler.compile(nextWidgetSrc, modules = resolver)
                null
            } catch (e: CompileError) {
                Source(nextWidgetSrc).format(e)
            }
        if (compileError != null) {
            return LocalCopyPlan(componentName, foundImport.from, emptyList(), null, listOf(compileError))
        }
        return LocalCopyPlan(componentName, foundImport.from, (helpers + fnHelpers).map { helperRenames[it] ?: it }, nextWidgetSrc, emptyList())
    }

    private fun collectUsedFunctionsInBody(
        body: Body,
        candidates: Set<String>,
        out: MutableCollection<String>,
    ) {
        for (p in body.props) collectUsedFunctionsInExpr(p.value, candidates, out)
        for (a in body.animations) collectUsedFunctionsInExpr(a.value, candidates, out)
        for (h in body.handlers) collectUsedFunctionsInStmts(h.stmts, candidates, out)
        for (item in body.items) {
            when (item) {
                is Item.Node -> collectUsedFunctionsInBody(item.body, candidates, out)
                is Item.If -> {
                    collectUsedFunctionsInExpr(item.cond, candidates, out)
                    collectUsedFunctionsInBody(item.then, candidates, out)
                    item.orElse?.let { collectUsedFunctionsInBody(it, candidates, out) }
                }
                is Item.For -> {
                    collectUsedFunctionsInExpr(item.list, candidates, out)
                    item.key?.let { collectUsedFunctionsInExpr(it, candidates, out) }
                    collectUsedFunctionsInBody(item.body, candidates, out)
                }
                is Item.Call -> {
                    item.call.args.forEach { collectUsedFunctionsInExpr(it, candidates, out) }
                    item.call.named.forEach { collectUsedFunctionsInExpr(it.second, candidates, out) }
                    item.body?.let { collectUsedFunctionsInBody(it, candidates, out) }
                }
                is Item.Let -> collectUsedFunctionsInExpr(item.value, candidates, out)
            }
        }
    }

    private fun collectUsedFunctionsInStmts(
        stmts: List<Stmt>,
        candidates: Set<String>,
        out: MutableCollection<String>,
    ) {
        for (s in stmts) {
            when (s) {
                is Stmt.Assign -> collectUsedFunctionsInExpr(s.value, candidates, out)
                is Stmt.Do -> collectUsedFunctionsInExpr(s.call, candidates, out)
                is Stmt.If -> {
                    collectUsedFunctionsInExpr(s.cond, candidates, out)
                    collectUsedFunctionsInStmts(s.then, candidates, out)
                    collectUsedFunctionsInStmts(s.orElse, candidates, out)
                }
                is Stmt.Let -> collectUsedFunctionsInExpr(s.value, candidates, out)
                is Stmt.Atomic -> collectUsedFunctionsInStmts(s.body, candidates, out)
            }
        }
    }

    private fun collectUsedFunctionsInExpr(
        e: Expr,
        candidates: Set<String>,
        out: MutableCollection<String>,
    ) {
        when (e) {
            is Expr.Lit, is Expr.Name -> {}
            is Expr.Interp -> e.parts.forEach { collectUsedFunctionsInExpr(it, candidates, out) }
            is Expr.ListLit -> e.items.forEach { collectUsedFunctionsInExpr(it, candidates, out) }
            is Expr.MapLit -> e.entries.forEach { collectUsedFunctionsInExpr(it.second, candidates, out) }
            is Expr.Unary -> collectUsedFunctionsInExpr(e.e, candidates, out)
            is Expr.Binary -> {
                collectUsedFunctionsInExpr(e.a, candidates, out)
                collectUsedFunctionsInExpr(e.b, candidates, out)
            }
            is Expr.Cond -> {
                collectUsedFunctionsInExpr(e.c, candidates, out)
                collectUsedFunctionsInExpr(e.a, candidates, out)
                collectUsedFunctionsInExpr(e.b, candidates, out)
            }
            is Expr.Member -> collectUsedFunctionsInExpr(e.e, candidates, out)
            is Expr.Index -> {
                collectUsedFunctionsInExpr(e.e, candidates, out)
                collectUsedFunctionsInExpr(e.index, candidates, out)
            }
            is Expr.Call -> {
                if (e.name in candidates) out += e.name
                e.args.forEach { collectUsedFunctionsInExpr(it, candidates, out) }
                e.named.forEach { collectUsedFunctionsInExpr(it.second, candidates, out) }
            }
            is Expr.Lambda -> collectUsedFunctionsInExpr(e.body, candidates, out)
        }
    }

    private fun collectUsedComponents(
        body: Body,
        candidates: Set<String>,
        out: MutableCollection<String>,
        skipComponents: Set<String> = emptySet(),
    ) {
        for (d in body.decls) {
            if (d is Decl.Component && d.name !in skipComponents) {
                collectUsedComponents(d.body, candidates, out, skipComponents)
            }
        }
        for (item in body.items) {
            when (item) {
                is Item.Node -> {
                    if (item.type in candidates) out += item.type
                    collectUsedComponents(item.body, candidates, out, skipComponents)
                }
                is Item.If -> {
                    collectUsedComponents(item.then, candidates, out, skipComponents)
                    item.orElse?.let { collectUsedComponents(it, candidates, out, skipComponents) }
                }
                is Item.For -> collectUsedComponents(item.body, candidates, out, skipComponents)
                is Item.Call -> item.body?.let { collectUsedComponents(it, candidates, out, skipComponents) }
                is Item.Let -> {}
            }
        }
    }

    private fun scanComponentOwnership(
        comp: Decl.Component,
        globals: Map<String, Pair<String, Boolean>>,
        captures: MutableMap<String, CaptureInfo>,
        actions: MutableSet<String>,
        forbiddenNodes: MutableSet<String>,
    ) {
        val params = comp.params.map { it.name }.toSet()
        val eventParams = params.filter { it.startsWith("on") && it.length > 2 && it[2].isUpperCase() }.toSet()
        val locals = params.toMutableSet()

        fun visitExpr(e: Expr, bound: Set<String>) {
            when (e) {
                is Expr.Lit -> {}
                is Expr.Name -> {
                    if (e.name !in bound) {
                        globals[e.name]?.let { (kind, secret) ->
                            val prev = captures[e.name]
                            captures[e.name] = CaptureInfo(e.name, kind, prev?.write == true, secret)
                        }
                    }
                }
                is Expr.Interp -> e.parts.forEach { visitExpr(it, bound) }
                is Expr.ListLit -> e.items.forEach { visitExpr(it, bound) }
                is Expr.MapLit -> e.entries.forEach { visitExpr(it.second, bound) }
                is Expr.Unary -> visitExpr(e.e, bound)
                is Expr.Binary -> {
                    visitExpr(e.a, bound)
                    visitExpr(e.b, bound)
                }
                is Expr.Cond -> {
                    visitExpr(e.c, bound)
                    visitExpr(e.a, bound)
                    visitExpr(e.b, bound)
                }
                is Expr.Member -> visitExpr(e.e, bound)
                is Expr.Index -> {
                    visitExpr(e.e, bound)
                    visitExpr(e.index, bound)
                }
                is Expr.Call -> {
                    e.args.forEach { visitExpr(it, bound) }
                    e.named.forEach { visitExpr(it.second, bound) }
                }
                is Expr.Lambda -> visitExpr(e.body, bound + e.params)
            }
        }

        fun visitStmts(stmts: List<Stmt>, bound: Set<String>) {
            var current = bound
            for (s in stmts) {
                when (s) {
                    is Stmt.Let -> {
                        visitExpr(s.value, current)
                        current = current + s.name
                    }
                    is Stmt.Assign -> {
                        visitExpr(s.value, current)
                        val info = globals[s.name]
                        captures[s.name] = CaptureInfo(s.name, info?.first ?: "state", write = true, secret = info?.second == true)
                    }
                    is Stmt.Do -> {
                        val call = s.call as? Expr.Call
                        if (call != null) {
                            if (call.name !in eventParams) actions += call.name
                            call.args.forEach { visitExpr(it, current) }
                            call.named.forEach { visitExpr(it.second, current) }
                        }
                    }
                    is Stmt.If -> {
                        visitExpr(s.cond, current)
                        visitStmts(s.then, current)
                        visitStmts(s.orElse, current)
                    }
                    is Stmt.Atomic -> visitStmts(s.body, current)
                }
            }
        }

        fun visitBody(b: Body, bound: Set<String>) {
            var current = bound
            for (p in b.props) visitExpr(p.value, current)
            for (a in b.animations) visitExpr(a.value, current)
            for (h in b.handlers) visitStmts(h.stmts, current + HANDLER_PARAMS[h.name].orEmpty())
            for (item in b.items) {
                when (item) {
                    is Item.Let -> {
                        visitExpr(item.value, current)
                        current = current + item.name
                    }
                    is Item.Node -> {
                        if (item.type == "Terminal" || item.type == "Browser") forbiddenNodes += item.type
                        visitBody(item.body, current)
                    }
                    is Item.If -> {
                        visitExpr(item.cond, current)
                        visitBody(item.then, current)
                        item.orElse?.let { visitBody(it, current) }
                    }
                    is Item.For -> {
                        visitExpr(item.list, current)
                        item.key?.let { visitExpr(it, current + item.name + listOfNotNull(item.index)) }
                        visitBody(item.body, current + item.name + listOfNotNull(item.index))
                    }
                    is Item.Call -> {
                        item.call.args.forEach { visitExpr(it, current) }
                        item.call.named.forEach { visitExpr(it.second, current) }
                        item.body?.let { visitBody(it, current) }
                    }
                }
            }
        }

        visitBody(comp.body, locals)
    }

    private data class Span(val start: Int, val end: Int)

    private fun spanOfDecl(
        src: String,
        tokens: List<Token>,
        startPos: Int,
    ): Span {
        val idx = tokens.indexOfFirst { it.pos == startPos }.coerceAtLeast(0)
        var i = idx
        var depth = 0
        var seenBrace = false
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.isP("{")) {
                depth++
                seenBrace = true
            } else if (tok.isP("}")) {
                depth--
                if (seenBrace && depth == 0) {
                    return Span(startPos, tok.pos + tok.text.length)
                }
            }
            i++
        }
        return Span(startPos, src.length)
    }

    private fun spanOfImport(
        src: String,
        tokens: List<Token>,
        startPos: Int,
    ): Span {
        val idx = tokens.indexOfFirst { it.pos == startPos }.coerceAtLeast(0)
        var i = idx
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.type == T.Str) {
                return Span(startPos, tok.pos + tok.text.length)
            }
            i++
        }
        return Span(startPos, src.length)
    }

    private fun stripExport(declSrc: String): String =
        if (declSrc.startsWith("export")) declSrc.removePrefix("export").trimStart() else declSrc

    private fun renameComponents(
        declSrc: String,
        renames: Map<String, String>,
    ): String {
        if (renames.isEmpty()) return declSrc
        val tokens = Lexer(declSrc).run()
        val out = StringBuilder()
        var at = 0
        for (tok in tokens) {
            if (tok.type == T.Eof) break
            out.append(declSrc, at, tok.pos)
            val mapped = if (tok.type == T.Ident) renames[tok.text] else null
            out.append(mapped ?: tok.text)
            at = tok.pos + tok.text.length
        }
        if (at < declSrc.length) out.append(declSrc, at, declSrc.length)
        return out.toString()
    }

    private fun ensureMeta(
        src: String,
        key: String,
        minLevel: Int,
    ): String {
        val ast = runCatching { Parser.parse(src) }.getOrNull() ?: return src
        val meta = ast.body.decls.filterIsInstance<Decl.Meta>().firstOrNull()
        val owlField = meta?.fields?.firstOrNull { it.name == key }
        val current = (owlField?.value as? Expr.Lit)?.value?.num()?.toInt()
        if (current != null && current >= minLevel) return src
        if (owlField != null) {
            val tokens = Lexer(src).run()
            val at = tokens.indexOfFirst { it.pos == owlField.pos }
            val numTok = tokens.drop(at).firstOrNull { it.type == T.Num } ?: return src
            return src.substring(0, numTok.pos) + minLevel + src.substring(numTok.pos + numTok.text.length)
        }
        if (meta != null) {
            val brace = src.indexOf('{', meta.pos)
            if (brace >= 0) {
                return src.substring(0, brace + 1) + " $key: $minLevel;" + src.substring(brace + 1)
            }
        }
        val firstBrace = src.indexOf('{')
        if (firstBrace < 0) return src
        val indent = "  "
        return src.substring(0, firstBrace + 1) + "\n${indent}meta { $key: $minLevel }" + src.substring(firstBrace + 1)
    }

    private fun lineStart(src: String, pos: Int): Int {
        val prevNl = src.lastIndexOf('\n', (pos - 1).coerceAtLeast(0))
        return if (prevNl < 0) 0 else prevNl + 1
    }

    private fun lineEndWithNewline(src: String, pos: Int): Int {
        var end = pos
        while (end < src.length && (src[end] == ' ' || src[end] == '\t' || src[end] == ';')) end++
        if (end < src.length && src[end] == '\r') end++
        if (end < src.length && src[end] == '\n') end++
        return end
    }

    private fun indentAt(src: String, pos: Int): String {
        val start = lineStart(src, pos)
        var i = start
        while (i < pos && (src[i] == ' ' || src[i] == '\t')) i++
        return src.substring(start, i)
    }

    private fun indentBlock(text: String, indent: String): String =
        text.lines().joinToString("\n") { line -> if (line.isBlank()) line else "$indent$line" }
}
