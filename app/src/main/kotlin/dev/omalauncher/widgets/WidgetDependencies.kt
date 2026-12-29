package dev.omalauncher.widgets

import androidx.annotation.MainThread
import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.pacmanInstall
import dev.omalauncher.linux.runJob
import dev.omalauncher.system.WorkPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class WidgetDependencies(
    private val proot: Proot,
    private val runtime: Runtime,
    private val engine: WidgetEngine,
    private val services: WidgetServices,
    private val checks: WidgetChecks,
    private val scope: CoroutineScope,
) {
    private val autoInstall = HashSet<String>()
    private var linuxGeneration = 0L

    val missing = mutableStateMapOf<String, List<String>>()

    val installs = mutableStateMapOf<String, Install>()

    sealed interface Install {
        data object Running : Install

        data class Failed(
            val log: String,
        ) : Install
    }

    private data class Requirements(val packages: Set<String>, val programs: Set<String>, val packageRevision: Int)
    private data class ProbeSnapshot(val specs: List<WidgetSpec>, val packageRevision: Int)

    private val probes = DependencyProbeQueue<Requirements, ProbeSnapshot, DependencyCheck.Missing>(
        scope,
        probe = { requirements ->
            val result = services.shells.run(
                DependencyCheck.script(requirements.packages.sorted(), requirements.programs.sorted()),
                WorkPriority.NEARBY,
                20,
            )
            if (result.code != 0) null else DependencyCheck.parse(result.out)
        },
        accept = ::applyProbe,
    )

    fun recheck() {
        scope.launch {
            probes.invalidate()
            check(engine.specs.toList())
        }
    }

    @MainThread
    fun check(specs: List<WidgetSpec>) {
        if (!engine.linux) return
        val programs = specs.mapNotNull { it.program }
        val packages = programs.flatMapTo(HashSet()) { it.requires["pacman"].orEmpty() }
        val bins = programs.flatMapTo(HashSet()) { it.programs }
        if (packages.isEmpty() && bins.isEmpty()) {
            probes.invalidate()
            missing.clear()
            return
        }
        val revision = runtime.pacman.revision.intValue
        probes.submit(Requirements(packages, bins, revision), ProbeSnapshot(specs.toList(), revision))
    }

    private fun applyProbe(snapshot: ProbeSnapshot, found: DependencyCheck.Missing) {
        if (!engine.linux) return
        val specs = snapshot.specs
        if (snapshot.packageRevision != runtime.pacman.revision.intValue) {
            check(engine.specs.toList())
            return
        }
        val current = engine.specs.associateBy { it.file.name }
        if (current.size != specs.size || specs.any { spec ->
                current[spec.file.name]?.let { it.id == spec.id && it.stamp == spec.stamp && it.program === spec.program } != true
            }) return
        val liveNames = specs.filter { it.program != null }.mapTo(HashSet()) { it.file.name }
        missing.keys.toList().filter { it !in liveNames }.forEach(missing::remove)
        val missingPkgs = found.packages
        val missingBins = found.programs
        for (spec in specs) {
            val p = spec.program ?: continue
            val need = p.requires["pacman"].orEmpty().filter { it in missingPkgs }
            if (need.isEmpty()) missing.remove(spec.file.name) else missing[spec.file.name] = need
            if (need.isNotEmpty() && autoInstall.remove(spec.file.name)) install(spec)
            val undeclared = if (need.isEmpty()) p.programs.filter { it in missingBins } else emptyList()
            for (bin in undeclared) {
                if (warned.add("${spec.file.name}:${spec.stamp}:$bin")) {
                    checks.error(spec.file, "warning: runs `$bin`, which isn't installed; add its package to requires { pacman: [...] }", append = true)
                }
            }
        }
    }

    private val warned = HashSet<String>()

    /** A full sync, as the bootstrap does, so no partial upgrades. */
    fun install(spec: WidgetSpec) {
        val name = spec.file.name
        val packages = missing[name].orEmpty()
        if (packages.isEmpty() || installs[name] == Install.Running) return
        installs[name] = Install.Running
        val generation = linuxGeneration
        scope.launch {
            val (ok, tail) = runtime.pacman.lock.withLock { withContext(Dispatchers.IO) { proot.runJob(pacmanInstall(packages), GuestOwner.WidgetAction(spec.id)) } }
            if (generation != linuxGeneration || !engine.linux) return@launch
            if (ok) installs.remove(name) else installs[name] = Install.Failed(tail.toString())
            probes.invalidate()
            check(engine.specs.toList())
        }
    }

    fun forget(fileName: String) {
        autoInstall -= fileName
    }

    fun installWhenLoaded(fileName: String) {
        autoInstall += fileName
    }

    @MainThread
    fun clear() {
        linuxGeneration++
        probes.invalidate()
        missing.clear()
        installs.clear()
    }
}
