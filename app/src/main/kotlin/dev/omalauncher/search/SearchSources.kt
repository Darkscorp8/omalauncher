package dev.omalauncher.search

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import androidx.core.net.toUri
import dev.omalauncher.R
import dev.omalauncher.SettingsPage
import dev.omalauncher.linux.Pacman
import dev.omalauncher.system.ContactPerson
import dev.omalauncher.system.Contacts
import dev.omalauncher.system.copyText
import dev.omalauncher.system.hasPermission
import dev.omalauncher.system.openUrl
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.lang.SearchCatalog
import dev.omalauncher.widgets.lang.firstRankedMatch
import dev.omalauncher.widgets.lang.isExactMatch
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import dev.omalauncher.widgets.lang.PreparedMatchQuery
import dev.omalauncher.widgets.runtime.SystemPanels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface AppWindows {
    val appWindows: List<XdgToplevel>
    val openAppWindow: (handle: String) -> Unit

    fun handleOf(window: XdgToplevel): String?
}

class WindowSearchSource(
    private val wm: AppWindows,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_windows

    override suspend fun query(text: String): List<SearchHit> {
        val matcher = PreparedMatchQuery(text)
        val windows = wm.appWindows.toList()
        return windows
            .mapNotNull { w ->
                val handle = wm.handleOf(w) ?: return@mapNotNull null
                val title = w.title.ifBlank { w.appId }
                val score = maxOf(matcher.score(title), matcher.score(w.appId))
                if (score <= 0) return@mapNotNull null
                SearchHit(
                    id = "$ID:$handle",
                    sourceId = id,
                    title = title,
                    subtitle = if (w.title.isNotBlank() && w.appId.isNotBlank() && w.title != w.appId) w.appId else "",
                    score = score,
                    exact = isExactMatch(score),
                    onOpen = { wm.openAppWindow(handle) },
                )
            }.sortedByDescending { it.score }
            .take(MAX_HITS)
    }

    companion object {
        const val ID = "windows"
        private const val MAX_HITS = 8
    }
}

class SettingsSearchSource(
    private val context: Context,
    private val panels: SystemPanels,
    private val openPage: (SettingsPage) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_settings

    override suspend fun query(text: String): List<SearchHit> {
        val matcher = PreparedMatchQuery(text)
        return (launcherPages(matcher) + systemPages(matcher)).sortedByDescending { it.score }.take(MAX_HITS)
    }

    private fun launcherPages(matcher: PreparedMatchQuery): List<SearchHit> =
        LauncherPages.ALL.mapNotNull { page ->
            val title = context.getString(page.label)
            val score = maxOf(matcher.score(title), matcher.score(page.word))
            if (score <= 0) return@mapNotNull null
            SearchHit(
                id = "$ID:page:${page.word}",
                sourceId = id,
                title = title,
                subtitle = context.getString(R.string.app_name),
                score = score,
                exact = isExactMatch(score),
                onOpen = { openPage(page.page) },
            )
        }

    private fun systemPages(matcher: PreparedMatchQuery): List<SearchHit> =
        SystemPanels.PAGES.keys
            .mapNotNull { page ->
                val score = matcher.score(page)
                if (score <= 0) return@mapNotNull null
                SearchHit(
                    id = "$ID:$page",
                    sourceId = id,
                    title = page,
                    score = score,
                    exact = isExactMatch(score),
                    onOpen = { panels.open(page) },
                )
            }

    companion object {
        const val ID = "settings"
        private const val MAX_HITS = 6
    }
}

internal class CalculatorSearchSource(
    private val context: Context,
    private val calc: () -> LocalCalc,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_calculator

    override suspend fun query(text: String): List<SearchHit> {
        val result = calc().evaluate(text) ?: return emptyList()
        return listOf(
            SearchHit(
                id = "$ID:result",
                sourceId = id,
                title = result.text,
                subtitle = text.trim(),
                score = 600,
                exact = true,
                onOpen = { context.copyText("calc", result.text) },
            ),
        )
    }

    companion object {
        const val ID = "calculator"
    }
}

class ContactsSearchSource(
    private val context: Context,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_contacts
    override val scope = SearchScope.CONTACTS

    private val mutex = Mutex()

    @Volatile
    private var cached: SearchCatalog<ContactPerson>? = null

    @Volatile
    private var loadedAtMs = 0L

    override fun available(): Boolean = context.hasPermission(Manifest.permission.READ_CONTACTS)

    override suspend fun query(text: String): List<SearchHit> {
        if (!available()) return emptyList()
        val ctx = coroutineContext
        return people().bestMatches(text, MAX_HITS) {
            ctx.ensureActive()
            it.numbers.isNotEmpty()
        }.map { (p, score) ->
            val primary = p.numbers.first()
            SearchHit(
                id = "$ID:${p.id}",
                sourceId = id,
                title = p.name,
                subtitle = primary,
                score = score,
                exact = false,
                scope = SearchScope.CONTACTS,
                onOpen = {
                    val dial = Contacts.dialable(primary)
                    if (dial.isNotEmpty()) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_DIAL, "tel:$dial".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                },
            )
        }
    }

    private suspend fun people(): SearchCatalog<ContactPerson> =
        mutex.withLock {
            if (System.currentTimeMillis() - loadedAtMs < CACHE_TTL_MS) cached?.let { return it }
            val list = withContext(Dispatchers.IO) { runCatching { Contacts.readPeople(context) }.getOrDefault(emptyList()) }
            val ctx = coroutineContext
            val catalog = SearchCatalog(list, name = { ctx.ensureActive(); it.name })
            cached = catalog.takeIf { list.isNotEmpty() }
            loadedAtMs = System.currentTimeMillis()
            catalog
        }

    companion object {
        const val ID = "contacts"
        private const val CACHE_TTL_MS = 60_000L
        private const val MAX_HITS = 8
    }
}

class FilesSearchSource(
    private val context: Context,
    private val index: FileSearchIndex,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_files
    override val scope = SearchScope.FILES

    override suspend fun query(text: String): List<SearchHit> =
        index.matches(text, MAX_HITS).map { (entry, score) ->
            SearchHit(
                id = "$ID:${entry.docId}",
                sourceId = id,
                title = entry.name,
                subtitle = entry.path,
                score = score,
                exact = false,
                scope = SearchScope.FILES,
                onOpen = {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(entry.tree.toUri(), entry.docId)
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, uri).addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            ),
                        )
                    }
                },
            )
        }

    companion object {
        const val ID = "files"
        private const val MAX_HITS = 8
    }
}

class PackagesSearchSource(
    private val pacman: Pacman,
    private val linuxInstalled: () -> Boolean,
    private val onInstall: (String) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_packages
    override val deferred = true

    override fun available(): Boolean = linuxInstalled()

    override suspend fun query(text: String): List<SearchHit> {
        if (!available() || text.trim().length < 2) return emptyList()
        val matcher = PreparedMatchQuery(text)
        return runCatching { pacman.search(text) }
            .getOrDefault(emptyList())
            .take(MAX_HITS)
            .map { pkg ->
                SearchHit(
                    id = "$ID:${pkg.repo}/${pkg.name}",
                    sourceId = id,
                    title = pkg.name,
                    subtitle = pkg.description.ifBlank { pkg.repo.orEmpty() },
                    score = matcher.score(pkg.name),
                    exact = false,
                    onOpen = { onInstall(pkg.name) },
                )
            }
    }

    companion object {
        const val ID = "packages"
        private const val MAX_HITS = 8
    }
}

class TargetSearchSource(
    private val targets: SearchTargetStore,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_apps

    override suspend fun query(text: String): List<SearchHit> {
        val found = targets.find(text) ?: return emptyList()
        return listOf(
            SearchHit(
                id = "$ID:${found.target.id}",
                sourceId = id,
                title = found.query.ifEmpty { found.target.name },
                subtitle = found.target.name,
                score = 600,
                exact = true,
                onOpen = { targets.open(found.target, found.query) },
            ),
        )
    }

    companion object {
        const val ID = "targets"
    }
}

class WebSearchSource(
    private val context: Context,
    private val webTemplate: () -> String,
    private val onSearch: (String) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_web

    override suspend fun query(text: String): List<SearchHit> {
        val out = ArrayList<SearchHit>(2)
        SearchUrls.detectUrl(text)?.let { url ->
            out += SearchHit(
                id = "$ID:url",
                sourceId = id,
                title = url,
                subtitle = text.trim(),
                score = 600,
                exact = true,
                onOpen = { context.openUrl(url) },
            )
        }
        val template = webTemplate()
        if (SearchUrls.buildWebSearchUrl(template, text) != null) {
            out += SearchHit(
                id = "$ID:query",
                sourceId = id,
                title = text.trim(),
                subtitle = template,
                score = 100,
                exact = false,
                onOpen = { onSearch(text) },
            )
        }
        return out
    }

    companion object {
        const val ID = "web"
    }
}

internal class ActionCatalog<T>(private val name: (T) -> String, private val alias: (T) -> String?) {
    private var cached: Pair<List<T>, SearchCatalog<T>>? = null

    @Synchronized
    fun forItems(items: List<T>): SearchCatalog<T> {
        cached?.takeIf { it.first == items }?.let { return it.second }
        val catalog = SearchCatalog(items, name) { listOfNotNull(alias(it)) }
        cached = items to catalog
        return catalog
    }
}

class AppActionsSearchSource(
    private val apps: () -> List<dev.omalauncher.apps.AndroidApp>,
    private val isPaused: (Long?) -> Boolean,
    private val canListShortcuts: () -> Boolean,
    private val loadOffered: (dev.omalauncher.apps.AndroidApp) -> List<dev.omalauncher.apps.OfferedShortcut>,
    private val openShortcut: (dev.omalauncher.apps.OfferedShortcut) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_actions

    private val catalog = ActionCatalog<dev.omalauncher.apps.AndroidApp>(
        name = { it.label },
        alias = { if (it.profile != null) "${it.label} ${if (it.clone) "clone" else "work"}" else null },
    )

    override fun available(): Boolean = canListShortcuts()

    override suspend fun query(text: String): List<SearchHit> {
        val q = text.trim()
        if (q.isEmpty() || !canListShortcuts()) return emptyList()
        val best = firstRankedMatch(catalog.forItems(apps().filterNot { isPaused(it.profile) }), q) ?: return emptyList()
        if (!dev.omalauncher.widgets.lang.isStrongMatch(best.second, q)) return emptyList()
        val app = best.first
        val offered = withContext(Dispatchers.IO) { runCatching { loadOffered(app) }.getOrDefault(emptyList()) }
        return offered.mapIndexed { index, s ->
            SearchHit(
                id = "$ID:${app.key}:${s.ref.id}",
                sourceId = id,
                title = s.label,
                subtitle = app.label,
                score = 400 - index,
                exact = false,
                onOpen = { openShortcut(s) },
            )
        }
    }

    companion object {
        const val ID = "actions"
    }
}

class WorkspaceSearchSource(
    private val listWorkspaces: () -> List<dev.omalauncher.widgets.Workspace>,
    private val activeId: () -> String,
    private val onSwitch: (String) -> Unit,
) : SearchSource {
    override val id = ID
    override val labelRes = R.string.search_source_workspaces

    override suspend fun query(text: String): List<SearchHit> {
        val matcher = PreparedMatchQuery(text)
        val current = activeId()
        return listWorkspaces()
            .mapNotNull { ws ->
                val score = maxOf(matcher.score(ws.name), matcher.score(ws.id))
                if (score <= 0) return@mapNotNull null
                SearchHit(
                    id = "$ID:${ws.id}",
                    sourceId = id,
                    title = ws.name,
                    subtitle = if (ws.id == current) "active" else ws.id,
                    score = score,
                    exact = isExactMatch(score),
                    onOpen = { onSwitch(ws.id) },
                )
            }.sortedByDescending { it.score }
            .take(MAX_HITS)
    }

    companion object {
        const val ID = "workspaces"
        private const val MAX_HITS = 6
    }
}
