package dev.omalauncher.widgets

import dev.omalauncher.backup.BackupSections
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import dev.omalauncher.widgets.lang.CompatibilityChecker
import dev.omalauncher.widgets.lang.CompatibilityEntry
import dev.omalauncher.widgets.lang.CompatibilityLimits
import dev.omalauncher.widgets.lang.CompatibilityReport
import dev.omalauncher.widgets.lang.CompatibilityStatus
import dev.omalauncher.widgets.lang.CompatibilityTarget
import dev.omalauncher.widgets.lang.CompileCache
import dev.omalauncher.widgets.lang.FileModuleResolver
import dev.omalauncher.widgets.lang.LauncherModules
import dev.omalauncher.widgets.lang.ModuleResolver
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.PriorCompatibility
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.ResolvedModule
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class CompatibilityStore(
    private val file: File,
) {
    private data class CachedPrior(val text: String, val values: Map<String, PriorCompatibility>)

    private var cachedPrior: CachedPrior? = null

    @Synchronized
    fun priorOutcomes(): Map<String, PriorCompatibility> = prior(read())

    @Synchronized
    internal fun priorOutcome(name: String): PriorCompatibility? {
        val text = readText()
        cachedPrior?.takeIf { text == it.text }?.let { return it.values[name]?.copyForLookup() }
        cachedPrior = null
        val report = parse(text) ?: return null
        val values = prior(report)
        if (text != null && text.length <= MAX_CACHED_PRIOR_CHARS) cachedPrior = CachedPrior(text, values)
        return values[name]?.copyForLookup()
    }

    private fun PriorCompatibility.copyForLookup() =
        PriorCompatibility(sourceSha256, ok, compiler, dependencyDigests.toMap())

    private fun prior(report: CompatibilityReport?): Map<String, PriorCompatibility> =
        report?.entries?.associate { entry ->
            entry.name to
                PriorCompatibility(
                    sourceSha256 = entry.sourceSha256,
                    ok = entry.status == CompatibilityStatus.OK,
                    compiler = "owl ${entry.compilerLevel}",
                    dependencyDigests = entry.dependencyDigests,
                )
        }.orEmpty()

    @Synchronized
    fun read(): CompatibilityReport? = parse(readText())

    private fun readText() = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()

    private fun parse(text: String?): CompatibilityReport? {
        val json = (runCatching { Versioned.read(text, VERSION) }.getOrNull() as? JSONObject) ?: return null
        val level = json.optInt("compilerLevel", 0)
        val identity = json.optString("compilerIdentity", "owl $level")
        val timedOut = json.optBoolean("timedOut", false)
        val truncated = json.optBoolean("truncated", false)
        val elapsedMs = json.optLong("elapsedMs", 0L)
        val arr = json.optJSONArray("entries") ?: JSONArray()
        val entries =
            (0 until arr.length()).mapNotNull { i ->
                runCatching { arr.optJSONObject(i)?.let(::parseEntry) }.getOrNull()
            }
        return CompatibilityReport(level, identity, entries, timedOut, truncated, elapsedMs)
    }

    @Synchronized
    fun record(report: CompatibilityReport) {
        cachedPrior = null
        val entries = JSONArray()
        for (e in report.entries) {
            val deps = JSONObject()
            for ((k, v) in e.dependencyDigests) deps.put(k, v)
            entries.put(
                JSONObject()
                    .put("name", e.name)
                    .put("kind", e.kind.name)
                    .put("status", e.status.name)
                    .put("compilerLevel", e.compilerLevel)
                    .put("sourceSha256", e.sourceSha256)
                    .put("dependencies", deps)
                    .put("declaredLevel", e.declaredLevel ?: JSONObject.NULL)
                    .put("location", e.location ?: JSONObject.NULL)
                    .put("message", e.message ?: JSONObject.NULL)
                    .put("repair", e.repair ?: JSONObject.NULL)
                    .put("elapsedMs", e.elapsedMs),
            )
        }
        val json =
            JSONObject()
                .put("compilerLevel", report.compilerLevel)
                .put("compilerIdentity", report.compilerIdentity)
                .put("timedOut", report.timedOut)
                .put("truncated", report.truncated)
                .put("elapsedMs", report.elapsedMs)
                .put("entries", entries)
        Versioned.writeFile(file, VERSION, json)
    }

    fun checkDirectory(
        widgetsDir: File,
        componentsDir: File,
        language: String,
        compilerIdentity: String,
        limits: CompatibilityLimits = CompatibilityLimits(),
        sources: SourceReads = SourceReads(),
        resolver: ModuleResolver = LauncherModules.inPreparedFolder(componentsDir) { sources.source(it).prepared },
        prepared: Map<String, Program> = emptyMap(),
        cache: CompileCache? = null,
        onCompiled: ((String, Program) -> Unit)? = null,
    ): CompatibilityReport {
        val prior = priorOutcomes()
        val files = widgetsDir.listFiles { f -> WidgetEngine.isWidgetFile(f) }.orEmpty().sortedBy { it.name }
        val targets =
            files.mapNotNull { f ->
                sourceReadResult { CompatibilityTarget(f.name, sources.source(f).prepared, prior[f.name]) }.getOrNull()
            }
        val report = CompatibilityChecker.check(targets, resolver, language, compilerIdentity, limits, cache = cache, prepared = prepared, onCompiled = onCompiled)
        runCatching { record(report) }
        return report
    }

    private fun parseEntry(obj: JSONObject): CompatibilityEntry? {
        val name = obj.optString("name").ifEmpty { return null }
        val kind = runCatching { OwlKind.valueOf(obj.optString("kind")) }.getOrDefault(OwlKind.Widget)
        val status = runCatching { CompatibilityStatus.valueOf(obj.optString("status")) }.getOrDefault(CompatibilityStatus.COMPILE_ERROR)
        val deps =
            obj.optJSONObject("dependencies")?.let { d ->
                d.keys().asSequence().associateWith { k -> d.optString(k) }
            }.orEmpty()
        return CompatibilityEntry(
            name = name,
            kind = kind,
            status = status,
            compilerLevel = obj.optInt("compilerLevel", 0),
            sourceSha256 = obj.optString("sourceSha256"),
            dependencyDigests = deps,
            declaredLevel = if (obj.isNull("declaredLevel")) null else obj.optInt("declaredLevel"),
            location = if (obj.isNull("location")) null else obj.optString("location"),
            message = if (obj.isNull("message")) null else obj.optString("message"),
            repair = if (obj.isNull("repair")) null else obj.optString("repair"),
            warnings = emptyList(),
            elapsedMs = obj.optLong("elapsedMs", 0L),
        )
    }

    companion object {
        const val FILE_NAME = "widget-compatibility.json"
        const val VERSION = 1
        private const val MAX_CACHED_PRIOR_CHARS = 256 * 1024

        fun validateStaged(
            widgetsDir: File,
            componentsDir: File,
            staged: Map<File, ByteArray?>,
            language: String,
            limits: CompatibilityLimits = CompatibilityLimits(),
        ): List<String> {
            val compRoot = runCatching { componentsDir.canonicalFile }.getOrElse { componentsDir }
            val widgetRoot = runCatching { widgetsDir.canonicalFile }.getOrElse { widgetsDir }
            val stagedModules = HashMap<String, ByteArray?>()
            val stagedWidgets = HashMap<String, ByteArray?>()

            for ((file, bytes) in staged) {
                val canon = runCatching { file.canonicalFile }.getOrElse { file }
                val parent = canon.parentFile
                when {
                    canon.toPath().normalize().startsWith(compRoot.toPath().normalize()) -> {
                        val rel = canon.relativeTo(compRoot).invariantSeparatorsPath
                        val modName = rel.removeSuffix(".owl")
                        stagedModules[modName] = bytes
                        stagedModules[rel] = bytes
                    }
                    parent == widgetRoot && WidgetEngine.isWidgetFile(canon) -> {
                        stagedWidgets[canon.name] = bytes
                    }
                }
            }

            if (stagedWidgets.isEmpty() && stagedModules.isEmpty()) return emptyList()

            val baseResolver = FileModuleResolver(componentsDir)
            val stagedFiles =
                ModuleResolver { name ->
                    val key = if (name.endsWith(".owl")) name.removeSuffix(".owl") else name
                    if (stagedModules.containsKey(key) || stagedModules.containsKey(name)) {
                        val b = stagedModules[key] ?: stagedModules[name]
                        b?.let {
                            val rel = if (name.endsWith(".owl")) name else "$name.owl"
                            ResolvedModule(name, "components/$rel", it.decodeToString(), sha256Hex(it))
                        }
                    } else {
                        baseResolver.resolve(name)
                    }
                }

            val targets = ArrayList<CompatibilityTarget>()
            if (stagedModules.isNotEmpty()) {
                val existing = widgetsDir.listFiles { f -> WidgetEngine.isWidgetFile(f) }.orEmpty().sortedBy { it.name }
                for (f in existing) {
                    if (stagedWidgets.containsKey(f.name)) continue
                    runCatching { f.readBytes() }.getOrNull()?.let { bytes ->
                        targets += CompatibilityTarget(f.name, bytes)
                    }
                }
            }
            for ((name, bytes) in stagedWidgets.entries.sortedBy { it.key }) {
                if (bytes != null) targets += CompatibilityTarget(name, bytes)
            }
            if (targets.isEmpty()) return emptyList()

            val report = CompatibilityChecker.check(targets, LauncherModules(stagedFiles), language, limits = limits)
            val problems = ArrayList<String>()
            if (report.timedOut) problems += "compatibility check timed out after ${limits.timeoutMs} ms"
            if (report.truncated) problems += "compatibility check exceeded resource limits"
            for (failure in report.failures) {
                if (failure.status == CompatibilityStatus.SKIPPED_BUDGET) continue
                val detail = failure.repair ?: failure.message ?: failure.status.name
                val loc = failure.location ?: failure.name
                problems += "${failure.name} ($loc): $detail"
            }
            return problems
        }
    }
}
