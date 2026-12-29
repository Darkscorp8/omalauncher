package dev.omalauncher.widgets.lang

enum class CompatibilityStatus {
    OK,
    UNSUPPORTED_LEVEL,
    MISSING_DEPENDENCY,
    PRE_EXISTING_FAILURE,
    REGRESSION,
    COMPILE_ERROR,
    SKIPPED_BUDGET,
}

class CompatibilityTarget private constructor(
    val name: String,
    private val rawBytes: ByteArray?,
    private val prepared: PreparedSourceBytes?,
    val prior: PriorCompatibility?,
) {
    constructor(name: String, bytes: ByteArray, prior: PriorCompatibility? = null) : this(name, bytes, null, prior)
    constructor(name: String, source: PreparedSourceBytes, prior: PriorCompatibility? = null) : this(name, null, source, prior)

    val bytes: ByteArray get() = rawBytes ?: checkNotNull(prepared).copyBytes()
    internal val size: Int get() = prepared?.size ?: checkNotNull(rawBytes).size
    internal val digest: String get() = prepared?.digest ?: sha256Hex(checkNotNull(rawBytes))
    internal val text: String get() = prepared?.utf8Text ?: checkNotNull(rawBytes).decodeToString()
}

class PriorCompatibility(
    val sourceSha256: String,
    val ok: Boolean,
    val compiler: String? = null,
    val dependencyDigests: Map<String, String> = emptyMap(),
)

class CompatibilityLimits(
    val maxFiles: Int = 256,
    val maxBytesPerFile: Int = 2 shl 20,
    val maxTotalBytes: Long = 16L shl 20,
    val timeoutMs: Long = 5_000L,
    val clock: () -> Long = System::nanoTime,
)

class CompatibilityEntry(
    val name: String,
    val kind: OwlKind,
    val status: CompatibilityStatus,
    val compilerLevel: Int,
    val sourceSha256: String,
    val dependencyDigests: Map<String, String>,
    val declaredLevel: Int?,
    val location: String?,
    val message: String?,
    val repair: String?,
    val warnings: List<String>,
    val elapsedMs: Long,
)

class CompatibilityReport(
    val compilerLevel: Int,
    val compilerIdentity: String,
    val entries: List<CompatibilityEntry>,
    val timedOut: Boolean,
    val truncated: Boolean,
    val elapsedMs: Long,
) {
    val ok: Boolean get() = !timedOut && !truncated && entries.all { it.status == CompatibilityStatus.OK }
    val failures: List<CompatibilityEntry> get() = entries.filter { it.status != CompatibilityStatus.OK }
}

class CompilerComparison(
    val unchangedOk: List<String>,
    val fixed: List<String>,
    val regressions: List<CompatibilityEntry>,
    val preExistingFailures: List<CompatibilityEntry>,
    val unsupported: List<CompatibilityEntry>,
)

object CompatibilityChecker {
    private val NEEDS_LAUNCHER_RE = Regex("""this widget needs (owl|mix) (\d+); the launcher supports up to \d+""")
    private val ADD_META_RE = Regex("""needs (owl|mix) (\d+): add meta \{ (?:owl|mix): \d+ \}""")
    private val MISSING_MODULE_RE = Regex("""can't find module '([^']+)' in components/""")
    private val MISSING_SYMBOL_RE = Regex("""module '([^']+)' has no component or function '([^']+)'""")
    private val META_OWL_RE = Regex("""\bowl\s*:\s*(\d+)""")

    fun check(
        targets: List<CompatibilityTarget>,
        modules: ModuleResolver? = null,
        language: String = phoneLanguage(),
        compilerIdentity: String = Compiler.IDENTITY,
        limits: CompatibilityLimits = CompatibilityLimits(),
        cache: CompileCache? = null,
        prepared: Map<String, Program> = emptyMap(),
        onCompiled: ((String, Program) -> Unit)? = null,
    ): CompatibilityReport {
        val startNs = limits.clock()
        val deadlineNs = startNs + limits.timeoutMs.coerceAtLeast(0L) * 1_000_000L
        val entries = ArrayList<CompatibilityEntry>(targets.size.coerceAtMost(limits.maxFiles))
        var totalBytes = 0L
        var timedOut = false
        var truncated = false

        for (target in targets) {
            if (entries.size >= limits.maxFiles) {
                truncated = true
                entries += skippedEntry(target, "compatibility check limit reached (${limits.maxFiles} files)", "Split or reduce installed widget count")
                continue
            }
            if (limits.clock() > deadlineNs) {
                timedOut = true
                entries += skippedEntry(target, "compatibility check timed out after ${limits.timeoutMs} ms", "Retry the check or inspect large widgets")
                continue
            }
            if (target.size > limits.maxBytesPerFile) {
                truncated = true
                entries += skippedEntry(target, "${target.name} exceeds ${limits.maxBytesPerFile} bytes", "Reduce file size before checking")
                continue
            }
            totalBytes += target.size
            if (totalBytes > limits.maxTotalBytes) {
                truncated = true
                entries += skippedEntry(target, "total checked source exceeds ${limits.maxTotalBytes} bytes", "Reduce total widget source size")
                continue
            }
            entries += checkOne(target, modules, language, limits.clock, cache, prepared[target.name], onCompiled)
        }

        val elapsedMs = ((limits.clock() - startNs).coerceAtLeast(0L)) / 1_000_000L
        return CompatibilityReport(
            compilerLevel = Compiler.LEVEL,
            compilerIdentity = compilerIdentity,
            entries = entries,
            timedOut = timedOut,
            truncated = truncated,
            elapsedMs = elapsedMs,
        )
    }

    fun compare(
        baseline: CompatibilityReport,
        candidate: CompatibilityReport,
    ): CompilerComparison {
        val baseByName = baseline.entries.associateBy { it.name }
        val unchangedOk = ArrayList<String>()
        val fixed = ArrayList<String>()
        val regressions = ArrayList<CompatibilityEntry>()
        val preExisting = ArrayList<CompatibilityEntry>()
        val unsupported = ArrayList<CompatibilityEntry>()

        for (entry in candidate.entries) {
            val prev = baseByName[entry.name]
            when {
                entry.status == CompatibilityStatus.OK -> {
                    if (prev == null || prev.status == CompatibilityStatus.OK) unchangedOk += entry.name else fixed += entry.name
                }
                entry.status == CompatibilityStatus.UNSUPPORTED_LEVEL -> unsupported += entry
                prev != null && prev.status == CompatibilityStatus.OK -> regressions += entry
                else -> preExisting += entry
            }
        }
        return CompilerComparison(unchangedOk, fixed, regressions, preExisting, unsupported)
    }

    private fun checkOne(
        target: CompatibilityTarget,
        modules: ModuleResolver?,
        language: String,
        clock: () -> Long,
        cache: CompileCache? = null,
        prepared: Program? = null,
        onCompiled: ((String, Program) -> Unit)? = null,
    ): CompatibilityEntry {
        val startNs = clock()
        val sourceSha = target.digest
        if (prepared != null && prepared.rootSourceSha256 == sourceSha && prepared.compilationLanguage == language &&
            prepared.compilationCompiler == Compiler.IDENTITY &&
            runCatching {
                prepared.dependencies.all { (name, digest) -> modules?.resolve(name)?.digest == digest }
            }.onFailure { it.rethrowCompileCancellation() }.getOrDefault(false)
        ) {
            return success(target, sourceSha, prepared, startNs, clock)
        }
        val text = target.text
        val kind = OwlKind.of(text)
        val declaredLevel = parseDeclaredLevel(text)
        val recordedDeps = LinkedHashMap<String, String>()
        val recordingResolver =
            modules?.let { base ->
                ModuleResolver { name ->
                    base.resolve(name)?.also { resolved -> recordedDeps[resolved.name] = resolved.digest }
                }
            }

        return try {
            val program = Compiler.compile(text, language, recordingResolver, cache)
            onCompiled?.invoke(target.name, program)
            success(target, sourceSha, program, startNs, clock)
        } catch (e: CompileError) {
            val elapsedMs = ((clock() - startNs).coerceAtLeast(0L)) / 1_000_000L
            val loc = locationOf(target.name, text, e)
            val formatted = Source(text).format(e)
            val (status, repair) = classify(e, target.prior, sourceSha, recordedDeps)
            CompatibilityEntry(
                name = target.name,
                kind = kind,
                status = status,
                compilerLevel = Compiler.LEVEL,
                sourceSha256 = sourceSha,
                dependencyDigests = recordedDeps,
                declaredLevel = declaredLevel,
                location = loc,
                message = formatted,
                repair = repair,
                warnings = emptyList(),
                elapsedMs = elapsedMs,
            )
        } catch (e: RuntimeException) {
            e.rethrowCompileCancellation()
            val elapsedMs = ((clock() - startNs).coerceAtLeast(0L)) / 1_000_000L
            val sameInputs = sameInputs(target.prior, sourceSha, recordedDeps)
            val status =
                when {
                    sameInputs && target.prior?.ok == true -> CompatibilityStatus.REGRESSION
                    sameInputs && target.prior?.ok == false -> CompatibilityStatus.PRE_EXISTING_FAILURE
                    else -> CompatibilityStatus.COMPILE_ERROR
                }
            CompatibilityEntry(
                name = target.name,
                kind = kind,
                status = status,
                compilerLevel = Compiler.LEVEL,
                sourceSha256 = sourceSha,
                dependencyDigests = recordedDeps,
                declaredLevel = declaredLevel,
                location = target.name,
                message = e.message ?: e.toString(),
                repair = "Edit ${target.name} or restore a working revision",
                warnings = emptyList(),
                elapsedMs = elapsedMs,
            )
        }
    }

    private fun success(
        target: CompatibilityTarget,
        sourceSha: String,
        program: Program,
        startNs: Long,
        clock: () -> Long,
    ): CompatibilityEntry =
        CompatibilityEntry(
            name = target.name,
            kind = program.kind,
            status = CompatibilityStatus.OK,
            compilerLevel = Compiler.LEVEL,
            sourceSha256 = sourceSha,
            dependencyDigests = program.dependencies,
            declaredLevel = program.level,
            location = null,
            message = null,
            repair = null,
            warnings = program.warnings,
            elapsedMs = (clock() - startNs).coerceAtLeast(0L) / 1_000_000L,
        )

    private fun skippedEntry(
        target: CompatibilityTarget,
        message: String,
        repair: String,
    ): CompatibilityEntry {
        val text = target.text
        return CompatibilityEntry(
            name = target.name,
            kind = OwlKind.of(text),
            status = CompatibilityStatus.SKIPPED_BUDGET,
            compilerLevel = Compiler.LEVEL,
            sourceSha256 = target.digest,
            dependencyDigests = emptyMap(),
            declaredLevel = parseDeclaredLevel(text),
            location = target.name,
            message = message,
            repair = repair,
            warnings = emptyList(),
            elapsedMs = 0L,
        )
    }

    private fun classify(
        e: CompileError,
        prior: PriorCompatibility?,
        sourceSha: String,
        deps: Map<String, String>,
    ): Pair<CompatibilityStatus, String> {
        val msg = e.message.orEmpty()
        NEEDS_LAUNCHER_RE.find(msg)?.let { m ->
            return CompatibilityStatus.UNSUPPORTED_LEVEL to "Update the launcher to support ${m.groupValues[1]} ${m.groupValues[2]}"
        }
        ADD_META_RE.find(msg)?.let { m ->
            return CompatibilityStatus.UNSUPPORTED_LEVEL to "Declare meta { ${m.groupValues[1]}: ${m.groupValues[2]} } if compatible, or update the widget"
        }
        MISSING_MODULE_RE.find(msg)?.let { m ->
            val mod = m.groupValues[1]
            return CompatibilityStatus.MISSING_DEPENDENCY to "Add or restore module '$mod' in components/"
        }
        MISSING_SYMBOL_RE.find(msg)?.let { m ->
            val mod = m.groupValues[1]
            val sym = m.groupValues[2]
            return CompatibilityStatus.MISSING_DEPENDENCY to "Export '$sym' from module '$mod' in components/ or update the import"
        }
        if (msg == "imports aren't available here") {
            return CompatibilityStatus.MISSING_DEPENDENCY to "Provide a components/ module resolver or inline the imported component"
        }
        val sameInputs = sameInputs(prior, sourceSha, deps)
        if (sameInputs && prior?.ok == true) {
            return CompatibilityStatus.REGRESSION to "Restore a working revision or update the widget for ${Compiler.IDENTITY}"
        }
        if (sameInputs && prior?.ok == false) {
            return CompatibilityStatus.PRE_EXISTING_FAILURE to "Fix the existing syntax or type error, or restore a working revision"
        }
        return CompatibilityStatus.COMPILE_ERROR to "Fix the compile error or restore a working revision"
    }

    private fun sameInputs(
        prior: PriorCompatibility?,
        sourceSha: String,
        deps: Map<String, String>,
    ): Boolean {
        if (prior == null || prior.sourceSha256 != sourceSha) return false
        return prior.dependencyDigests == deps
    }

    private fun locationOf(
        targetName: String,
        rootText: String,
        e: CompileError,
    ): String {
        val effectiveText = e.sourceText ?: rootText
        val (line, col) = Source(effectiveText).lineCol(e.pos)
        val file = e.file ?: targetName
        return "$file:$line:$col"
    }

    private fun parseDeclaredLevel(text: String): Int? =
        META_OWL_RE.find(text)?.groupValues?.get(1)?.toIntOrNull()
}
