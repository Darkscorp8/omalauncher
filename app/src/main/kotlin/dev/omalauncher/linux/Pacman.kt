package dev.omalauncher.linux

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.R
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.search.packageSearchRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File

data class Package(
    val name: String,
    val version: String,
    val description: String,
    val repo: String?,
    val installed: Boolean,
)

/** The local database names a package's directory `name-pkgver-pkgrel`, where neither version part may contain a dash. */
internal fun packageName(dir: String) = dir.substringBeforeLast('-').substringBeforeLast('-')

class Pacman(
    private val context: Context,
    private val proot: Proot,
) {
    val lock = Mutex()

    val states = mutableStateMapOf<String, JobState>()

    val revision = mutableIntStateOf(0)

    private val localDb = File(proot.rootfs, "var/lib/pacman/local")

    suspend fun search(query: String): List<Package> =
        coroutineScope {
            val q = query.trim()
            val aur = async { Aur.search(q) }
            val repos = searchRepos(q)
            val names = repos.mapTo(HashSet()) { it.name }
            val local = localNames()
            val fromAur = aur.await().filter { it.name !in names }.map { it.copy(installed = it.name in local) }
            packageSearchRows(repos + fromAur, q, { it.name }, { it.description }, { it.repo == AUR }, MAX_RESULTS)
        }

    private suspend fun searchRepos(q: String): List<Package> {
        if (q.isEmpty()) return emptyList()
        val out = output("pacman -Ss -- ${shellQuote(q)}")
        val results = mutableListOf<Package>()
        val lines = out.lines()
        var i = 0
        while (i < lines.size) {
            val header = lines[i]
            // "extra/btop 1.3.2-1 (group) [installed]" followed by an indented description.
            if (header.isEmpty() || header[0].isWhitespace() || '/' !in header.substringBefore(' ')) {
                i++
                continue
            }
            val parts = header.split(' ')
            val description = lines.getOrNull(i + 1)?.takeIf { it.startsWith(" ") }?.trim().orEmpty()
            results +=
                Package(
                    name = parts[0].substringAfter('/'),
                    version = parts.getOrElse(1) { "" },
                    description = description,
                    repo = parts[0].substringBefore('/'),
                    installed = "[installed" in header,
                )
            i += 2
        }
        return results
    }

    private suspend fun localNames(): Set<String> =
        withContext(Dispatchers.IO) { localNamesNow() }

    @WorkerThread
    private fun localNamesNow(): Set<String> = localDb.list().orEmpty().mapTo(HashSet(), ::packageName)

    suspend fun withoutRemoved(packages: List<String>): List<String> = localNames().let { local -> packages.filter { it !in CorePackages.OPTIONAL || it in local } }

    suspend fun installed(): List<Package> = withContext(Dispatchers.IO) { installedIn(localDb) }

    @WorkerThread
    fun addedByUser(): List<String> = installedIn(localDb).map { it.name } - CorePackages.PROTECTED

    @WorkerThread
    fun notInstalled(names: Collection<String>): List<String> {
        val local = localNamesNow()
        return names.distinct().filter { it !in local }
    }

    suspend fun inRepos(names: Collection<String>): Set<String>? {
        if (names.isEmpty()) return emptySet()
        val patterns = names.joinToString(" ") { "-e ${shellQuote(it)}" }
        val lines = output("all=\$(pacman -Slq) && [ -n \"\$all\" ] && echo $LISTED && printf '%s\\n' \"\$all\" | grep -Fx $patterns || true").lines().map { it.trim() }
        return if (LISTED in lines) lines.toSet() - LISTED else null
    }

    suspend fun installAll(
        names: List<String>,
        publish: (JobState) -> Unit,
    ) = run(names.joinToString(" "), R.string.linux_job_installing, pacmanInstall(names), publish)

    suspend fun installFromAur(name: String) = run(name, R.string.linux_job_building, "/usr/local/lib/aur/install.sh ${shellQuote(name)}")

    suspend fun install(pkg: Package) =
        if (pkg.repo == AUR) {
            installFromAur(pkg.name)
        } else {
            run(pkg.name, R.string.linux_job_installing, pacmanInstall(listOf(pkg.name)))
        }

    fun managed(): List<Managed> {
        val dir = File(proot.rootfs, "usr/local/lib/aur")
        return listOf(
            "install.sh" to File(dir, "install.sh"),
            "fakeroot" to File(dir, "bin/fakeroot"),
            "yay" to File(proot.rootfs, "usr/local/bin/yay"),
        ).map { (asset, target) ->
            Managed.asset(context, "aur/$asset", target, Policy.Owned, executable = true)
        }
    }

    suspend fun remove(name: String) = run(name, R.string.linux_job_removing, "pacman -Rns --noconfirm ${shellQuote(name)}")

    internal suspend fun <T> withRemovalLock(name: String?, action: suspend (Any) -> T): T {
        val owner = Any()
        val waiting = JobState.Working(R.string.linux_job_waiting, emptyList())
        if (name != null) states[name] = waiting
        return try {
            lock.withLock(owner) { action(owner) }
        } finally {
            if (name != null && states[name] === waiting) states.remove(name)
        }
    }

    internal suspend fun removeLocked(name: String, owner: Any): Boolean {
        check(lock.holdsLock(owner))
        return run(name, R.string.linux_job_removing, "pacman -Rns --noconfirm ${shellQuote(name)}", jobLock = null)
    }

    private val shell = GuestShell(proot, GuestOwner.System(Subsystem.PACKAGES))

    private suspend fun output(script: String): String =
        runCatching { shell.run(script, timeoutSeconds = 30).out }.getOrElse {
            Log.w(TAG, "pacman query failed", it)
            ""
        }

    private suspend fun run(
        name: String,
        @StringRes action: Int,
        script: String,
        publish: (JobState) -> Unit = { if (it == JobState.Idle) states.remove(name) else states[name] = it },
        jobLock: Mutex? = lock,
    ): Boolean {
        val (ok, _) = proot.trackedJob(action, script, GuestOwner.System(Subsystem.PACKAGES), jobLock, publish)
        Log.i(TAG, "${context.getString(action)} $name: ${if (ok) "ok" else "failed"}")
        revision.intValue++
        return ok
    }

    companion object {
        private const val TAG = "pacman"
        private const val LISTED = "=listed="

        private const val MAX_RESULTS = 100

        internal fun installedIn(localDb: File): List<Package> =
            localDb
                .listFiles()
                .orEmpty()
                .mapNotNull { dir -> runCatching { File(dir, "desc").bufferedReader().use(::parseDesc) }.getOrNull() }
                .sortedByDescending { it["INSTALLDATE"]?.toLongOrNull() ?: 0 }
                .distinctBy { it["NAME"] }
                .mapNotNull { fields ->
                    // %REASON% 1 = installed as a dependency; explicit packages have no entry.
                    if (fields["REASON"] == "1") return@mapNotNull null
                    val name = fields["NAME"] ?: return@mapNotNull null
                    Package(name, fields["VERSION"].orEmpty(), fields["DESC"].orEmpty(), null, installed = true)
                }.sortedBy { it.name }

        /** A local db `desc` file: `%KEY%` lines, each followed by its value (first line kept). */
        internal fun parseDesc(reader: BufferedReader): Map<String, String> {
            val fields = HashMap<String, String>()
            var pending: String? = null
            while (true) {
                val line = reader.readLine()
                if (line == null) {
                    pending?.let { fields[it] = "" }
                    return fields
                }
                pending?.let { fields[it] = line }
                pending =
                    if (line.length > 2 && line.startsWith('%') && line.endsWith('%')) {
                        when (val key = line.trim('%')) {
                            "NAME", "VERSION", "DESC", "INSTALLDATE", "REASON" -> key
                            else -> null
                        }
                    } else {
                        null
                    }
            }
        }

        /**
         * Deletes the local database entries a killed pacman left without a `desc` (#273), and returns their names.
         * pacman writes `desc` only after unpacking a package (an upgrade drops the old version's entry before), so
         * an app killed meanwhile (an update, Android, a force stop) left the folder with just `mtree`, and every later
         * transaction failed with "invalid or corrupted package". The package then counts as not installed; installing
         * it again needs `--overwrite '*'` for the files already there. Only while no pacman runs.
         */
        fun dropUnfinished(localDb: File): List<String> =
            localDb
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && !File(it, "desc").exists() && runCatching { LauncherData.deleteTree(it) }.isSuccess }
                .map { it.name }
                .sorted()
    }
}
