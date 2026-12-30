package dev.omalauncher.search

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.FileObserver
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AppUsage
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.DirectoryWatcher
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.storage.changes
import dev.omalauncher.system.assetText
import dev.omalauncher.system.openUrl
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SearchTargetStore(
    private val context: Context,
    private val style: StyleStore,
    apps: () -> List<AndroidApp>,
    private val usage: AppUsage,
) {
    private val dir = File(LauncherData.styleDir(context), SearchTargets.DIR)

    private val builtIn by lazy {
        SearchTargets.PreparedBuiltIn(SearchTargets.Source(SearchTargets.BUILT_IN_FILE, context.assetText(SearchTargets.BUILT_IN_FILE)))
    }

    var targets by mutableStateOf(emptyList<SearchTarget>())
        private set

    private val index = SearchTargetIndex(
        visibleApps = apps,
        primaryPackageOf = { app -> app.component.packageName.takeIf { app.profile == null } },
        appUsageKey = { "a:${it.key}" },
        targets = { targets },
        disabled = { off },
        score = usage::score,
    )

    fun managed(): List<Managed> = listOf(Managed.asset(context, SearchTargets.BUILT_IN_FILE, File(dir, SearchTargets.BUILT_IN), Policy.Owned))

    fun start(scope: CoroutineScope) {
        scope.launch {
            DirectoryWatcher.shared.changes(dir, FILE_CHANGES).onStart { emit(Unit) }.conflate().collect { reload() }
        }
    }

    @MainThread
    private suspend fun reload() {
        val loaded = withContext(Dispatchers.IO) { builtIn.load(sources()) }
        style.replaceProblems({ it.startsWith(SearchTargets.PROBLEM_PREFIX) }, loaded.problems)
        targets = loaded.targets
    }

    @WorkerThread
    private fun sources(): List<SearchTargets.Source> =
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "toml" && it.name != SearchTargets.BUILT_IN && !it.name.startsWith(".") }
            .sortedBy { it.name }
            .mapNotNull { file -> runCatching { file.readText() }.getOrNull()?.let { SearchTargets.Source("${SearchTargets.DIR}/${file.name}", it) } }

    fun appOf(target: SearchTarget): AndroidApp? = target.pkg?.let(::appOf)

    private fun appOf(pkg: String): AndroidApp? = index.primaryApps[pkg]

    fun installed(pkg: String): Boolean = appOf(pkg) != null

    private val off: List<String> get() = style.style[Style.SEARCH_APPS_OFF]

    fun find(text: String): SearchTargets.Found? {
        val apps by lazy { index.primaryApps }
        val disabled = off.toHashSet()
        return SearchTargets.find(text, targets) { it.id !in disabled && it.reachable(apps::containsKey) }
    }

    fun suggested(): Map<TargetKind, List<SearchTarget>> = index.suggested

    fun withLink(template: String): SearchTarget? {
        val url = template.trim()
        return targets.firstOrNull { it.pkg != null && it.url == url && installed(it.pkg) }
    }

    fun open(
        target: SearchTarget,
        query: String,
    ): Boolean {
        val opened = appIntents(target, query.trim()).any(::start) || target.webUrl(query)?.let(context::openUrl) == true
        if (opened) usage.record(targetUsageKey(target))
        return opened
    }

    private fun appIntents(
        target: SearchTarget,
        query: String,
    ): List<Intent> {
        val app = appOf(target)
        if (target.pkg != null && app == null) return emptyList()
        if (query.isEmpty()) return listOfNotNull(app?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it.component) })
        val url = target.url
        val intent =
            when {
                target.intent != null -> Intent(target.intent.action).setType(target.intent.type).putExtra(target.intent.extra, query)
                url != null && (target.pkg != null || !SearchUrls.isTemplate(url)) -> Intent(Intent.ACTION_VIEW, SearchTargets.fill(url, query).toUri())
                else -> return emptyList()
            }
        return listOf(intent.setPackage(target.pkg))
    }

    private fun start(intent: Intent): Boolean =
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }

    @WorkerThread
    fun save(
        name: String,
        url: String,
        pkg: String?,
        code: String?,
        replaces: SearchTarget? = null,
    ) {
        val id = replaces?.id ?: SearchTargets.idOf(name, targets.mapTo(HashSet()) { it.id })
        val edited = linkedMapOf<String, Any>("id" to id, "name" to name.trim(), "url" to url.trim(), "suggest" to true)
        pkg?.let { edited["package"] = it }
        code?.trim()?.removePrefix("!")?.lowercase()?.takeIf { it.isNotEmpty() }?.let { edited["codes"] = listOf(it) }
        rewrite(replaces?.file ?: "${SearchTargets.DIR}/$id.toml", id) { old -> old.orEmpty() - EDITED + edited }
    }

    @WorkerThread
    fun remove(target: SearchTarget) = rewrite(target.file, target.id) { null }

    private fun rewrite(
        name: String,
        id: String,
        change: (Map<String, Any>?) -> Map<String, Any>?,
    ) {
        val file = File(dir, name.removePrefix(SearchTargets.PROBLEM_PREFIX))
        val old = runCatching { file.readText() }.getOrNull()?.let { SearchTargets.read(SearchTargets.Source(name, it), ArrayList()) }.orEmpty()
        val changed = change(old.firstOrNull { it["id"] == id })
        val kept = if (old.any { it["id"] == id }) old.mapNotNull { if (it["id"] == id) changed else it } else old + listOfNotNull(changed)
        dir.mkdirs()
        if (kept.isEmpty()) file.delete() else AtomicFiles.write(file, SearchTargets.encode(kept).toByteArray())
    }

    companion object {
        private val EDITED = setOf("intent", "package", "codes")
        private const val FILE_CHANGES = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE

    }
}
