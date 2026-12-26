package dev.omalauncher.system

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.Executor

enum class UiDestination {
    HOME,
    DRAWER,
    WIDGET_SCREEN,
    QUICK_VIEW,
    PULLED_PANEL,
    WIDGET_USAGE,
    WIDGET_CONNECTIONS,
    ;

    val usesWidget: Boolean
        get() =
            this == WIDGET_SCREEN ||
                this == QUICK_VIEW ||
                this == PULLED_PANEL ||
                this == WIDGET_USAGE ||
                this == WIDGET_CONNECTIONS
}

data class TextSelectionSnapshot(
    val start: Int,
    val end: Int,
) {
    fun clamp(length: Int): TextSelectionSnapshot {
        val max = length.coerceAtLeast(0)
        return TextSelectionSnapshot(start.coerceIn(0, max), end.coerceIn(0, max))
    }
}

data class ScrollAnchor(
    val key: String? = null,
    val index: Int = 0,
    val offset: Int = 0,
) {
    fun sanitized(): ScrollAnchor = copy(index = index.coerceAtLeast(0), offset = offset.coerceAtLeast(0))
}

data class UiSnapshot(
    val destination: UiDestination = UiDestination.HOME,
    val page: Int = 1,
    val widgetId: String? = null,
    val drawerQuery: String = "",
    val drawerSelection: TextSelectionSnapshot? = null,
    val scroll: ScrollAnchor? = null,
    val focusSurface: SurfaceKind? = null,
    val focusOwnerId: String? = null,
    val updatedAtMs: Long = 0L,
) {
    fun sanitized(): UiSnapshot {
        val safeWidgetId = widgetId?.takeIf { destination.usesWidget && it.isNotBlank() }
        val safeQuery = if (destination == UiDestination.DRAWER) drawerQuery else ""
        val safeSelection = if (destination == UiDestination.DRAWER) drawerSelection?.clamp(safeQuery.length) else null
        return copy(
            page = page.coerceAtLeast(1),
            widgetId = safeWidgetId,
            drawerQuery = safeQuery,
            drawerSelection = safeSelection,
            scroll = scroll?.sanitized(),
        )
    }
}

class UiSnapshotStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun save(snapshot: UiSnapshot) {
        val clean = snapshot.sanitized().copy(updatedAtMs = clock())
        val json =
            JSONObject()
                .put("destination", clean.destination.name)
                .put("page", clean.page)
                .put("updatedAtMs", clean.updatedAtMs)
        clean.widgetId?.let { json.put("widgetId", it) }
        if (clean.drawerQuery.isNotEmpty()) json.put("drawerQuery", clean.drawerQuery)
        clean.drawerSelection?.let { sel ->
            json.put("drawerSelection", JSONObject().put("start", sel.start).put("end", sel.end))
        }
        clean.scroll?.let { anchor ->
            val scrollJson =
                JSONObject()
                    .put("index", anchor.index)
                    .put("offset", anchor.offset)
            anchor.key?.let { scrollJson.put("key", it) }
            json.put("scroll", scrollJson)
        }
        clean.focusSurface?.let { json.put("focusSurface", it.name) }
        clean.focusOwnerId?.let { json.put("focusOwnerId", it) }
        Versioned.writeFile(file, VERSION, json)
    }

    fun load(): UiSnapshot? {
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val rawVersion =
            runCatching {
                val root = JSONTokener(text).nextValue() as? JSONObject ?: return null
                if (!root.has("v")) return null
                root.getInt("v")
            }.getOrNull() ?: return null
        if (rawVersion < 1 || rawVersion > VERSION) return null
        val data = Versioned.read(text, VERSION) as? JSONObject ?: return null
        val destName = data.optString("destination", "")
        val destination = UiDestination.entries.firstOrNull { it.name == destName } ?: return null
        val page = data.optInt("page", 1).coerceAtLeast(1)
        val widgetId = data.optString("widgetId", "").takeIf { it.isNotBlank() }
        val drawerQuery = data.optString("drawerQuery", "")
        val selection =
            data.optJSONObject("drawerSelection")?.let { sel ->
                TextSelectionSnapshot(sel.optInt("start", 0), sel.optInt("end", 0))
            }
        val scroll =
            data.optJSONObject("scroll")?.let { s ->
                ScrollAnchor(
                    key = s.optString("key", "").takeIf { it.isNotBlank() },
                    index = s.optInt("index", 0),
                    offset = s.optInt("offset", 0),
                )
            }
        val focusSurface =
            data.optString("focusSurface", "")
                .takeIf { it.isNotBlank() }
                ?.let { name -> SurfaceKind.entries.firstOrNull { it.name == name } }
        val focusOwnerId = data.optString("focusOwnerId", "").takeIf { it.isNotBlank() }
        val updatedAtMs = data.optLong("updatedAtMs", 0L)
        return UiSnapshot(
            destination = destination,
            page = page,
            widgetId = widgetId,
            drawerQuery = drawerQuery,
            drawerSelection = selection,
            scroll = scroll,
            focusSurface = focusSurface,
            focusOwnerId = focusOwnerId,
            updatedAtMs = updatedAtMs,
        ).sanitized()
    }

    fun clear() {
        if (file.exists()) runCatching { file.delete() }
    }

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "ui-state.json"
    }
}

class UiSnapshotWriter(
    private val store: UiSnapshotStore,
    private val executor: Executor,
    private val onFailure: (Exception) -> Unit,
) {
    private var latest: UiSnapshot? = null
    private var submitted = false
    private var writing = false

    @Synchronized
    fun load(): UiSnapshot? = if (submitted) latest else store.load()

    fun save(snapshot: UiSnapshot) = submit(snapshot.sanitized().copy(updatedAtMs = 0))

    fun clear() = submit(null)

    @Synchronized
    private fun submit(snapshot: UiSnapshot?) {
        if (submitted && latest == snapshot) return
        latest = snapshot
        submitted = true
        if (writing) return
        writing = true
        executor.execute(::drain)
    }

    private fun drain() {
        while (true) {
            val next = synchronized(this) { latest }
            val failure = try {
                if (next == null) store.clear() else store.save(next)
                null
            } catch (e: Exception) {
                e
            }
            val done = synchronized(this) {
                if (next == latest) {
                    writing = false
                    if (failure != null) submitted = false
                    true
                } else false
            }
            if (failure != null) onFailure(failure)
            if (done) return
        }
    }
}

class InMemoryDrafts(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    data class PromptDraft(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val savedAtMs: Long,
    )

    data class EditorDraft(
        val path: String,
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
        val scrollValue: Int,
        val savedText: String,
        val savedAtMs: Long,
    )

    private var promptDraft: PromptDraft? = null
    private val editorDrafts = HashMap<String, EditorDraft>()

    fun savePromptDraft(
        text: String,
        selectionStart: Int = text.length,
        selectionEnd: Int = text.length,
    ) {
        if (text.isEmpty()) {
            promptDraft = null
            return
        }
        val clampedStart = selectionStart.coerceIn(0, text.length)
        val clampedEnd = selectionEnd.coerceIn(0, text.length)
        promptDraft = PromptDraft(text, clampedStart, clampedEnd, clock())
    }

    fun peekPromptDraft(): PromptDraft? {
        val current = promptDraft ?: return null
        if (isExpired(current.savedAtMs)) {
            promptDraft = null
            return null
        }
        return current
    }

    fun clearPromptDraft() {
        promptDraft = null
    }

    fun saveEditorDraft(
        path: String,
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        scrollValue: Int,
        savedText: String,
    ) {
        editorDrafts[path] =
            EditorDraft(
                path = path,
                text = text,
                selectionStart = selectionStart.coerceIn(0, text.length),
                selectionEnd = selectionEnd.coerceIn(0, text.length),
                scrollValue = scrollValue.coerceAtLeast(0),
                savedText = savedText,
                savedAtMs = clock(),
            )
    }

    fun takeEditorDraft(path: String): EditorDraft? {
        val draft = editorDrafts.remove(path) ?: return null
        if (isExpired(draft.savedAtMs)) return null
        return draft
    }

    fun clearEditorDraft(path: String) {
        editorDrafts.remove(path)
    }

    fun clearAll() {
        promptDraft = null
        editorDrafts.clear()
    }

    private fun isExpired(savedAtMs: Long): Boolean = clock() - savedAtMs > ttlMs

    companion object {
        const val DEFAULT_TTL_MS = 30 * 60 * 1000L
    }
}

data class WidgetTarget(
    val id: String,
    val fileName: String,
    val hasScreen: Boolean = false,
    val canQuickView: Boolean = false,
    val isPanel: Boolean = false,
    val page: Int? = null,
)

data class RestoreEnvironment(
    val pages: List<Int>,
    val homePage: Int,
    val widgets: List<WidgetTarget>,
    val canOpenDrawer: Boolean = true,
)

sealed interface RestoredDestination {
    val page: Int

    data class Home(
        override val page: Int,
    ) : RestoredDestination

    data class Drawer(
        override val page: Int,
        val query: String,
        val selection: TextSelectionSnapshot?,
        val scroll: ScrollAnchor?,
    ) : RestoredDestination

    data class WidgetScreen(
        override val page: Int,
        val fileName: String,
        val widgetId: String,
    ) : RestoredDestination

    data class QuickView(
        override val page: Int,
        val fileName: String,
        val widgetId: String,
    ) : RestoredDestination

    data class PulledPanel(
        override val page: Int,
        val fileName: String,
        val widgetId: String,
    ) : RestoredDestination

    data class WidgetUsage(
        override val page: Int,
        val fileName: String,
        val widgetId: String,
    ) : RestoredDestination

    data class Connections(
        override val page: Int,
        val fileName: String,
        val widgetId: String,
    ) : RestoredDestination
}

object UiRestorer {
    fun resolve(
        snapshot: UiSnapshot,
        env: RestoreEnvironment,
    ): RestoredDestination {
        val safeHome = env.homePage.takeIf { it in env.pages } ?: env.pages.firstOrNull() ?: 1
        val page = snapshot.page.takeIf { it in env.pages } ?: safeHome
        val widget = snapshot.widgetId?.let { id -> env.widgets.firstOrNull { it.id == id } }
        return when (snapshot.destination) {
            UiDestination.HOME -> RestoredDestination.Home(page)
            UiDestination.DRAWER ->
                if (env.canOpenDrawer) {
                    val query = snapshot.drawerQuery
                    val sel = snapshot.drawerSelection?.clamp(query.length)
                    RestoredDestination.Drawer(page, query, sel, snapshot.scroll?.sanitized())
                } else {
                    RestoredDestination.Home(page)
                }
            UiDestination.WIDGET_SCREEN ->
                if (widget != null && widget.hasScreen) {
                    RestoredDestination.WidgetScreen(page, widget.fileName, widget.id)
                } else {
                    RestoredDestination.Home(page)
                }
            UiDestination.QUICK_VIEW ->
                when {
                    widget != null && widget.canQuickView && widget.page == page ->
                        RestoredDestination.QuickView(page, widget.fileName, widget.id)
                    widget != null && widget.hasScreen ->
                        RestoredDestination.WidgetScreen(page, widget.fileName, widget.id)
                    else -> RestoredDestination.Home(page)
                }
            UiDestination.PULLED_PANEL ->
                if (widget != null && widget.isPanel) {
                    RestoredDestination.PulledPanel(page, widget.fileName, widget.id)
                } else {
                    RestoredDestination.Home(page)
                }
            UiDestination.WIDGET_USAGE ->
                if (widget != null) {
                    RestoredDestination.WidgetUsage(page, widget.fileName, widget.id)
                } else {
                    RestoredDestination.Home(page)
                }
            UiDestination.WIDGET_CONNECTIONS ->
                if (widget != null) {
                    RestoredDestination.Connections(page, widget.fileName, widget.id)
                } else {
                    RestoredDestination.Home(page)
                }
        }
    }

    fun canRestoreFocus(
        snapshot: UiSnapshot,
        resolved: RestoredDestination,
        focusRegistry: FocusRegistry,
        scopeId: Any,
    ): Boolean {
        val kind = snapshot.focusSurface ?: return false
        val scope = focusRegistry.existingScope(scopeId) ?: return false
        val target = scope.activeTarget ?: return false
        if (target.kind != kind || !target.isEligible()) return false
        return when (resolved) {
            is RestoredDestination.Home -> kind == SurfaceKind.HOME || kind == SurfaceKind.TEXT_FIELD
            is RestoredDestination.Drawer -> kind == SurfaceKind.DRAWER || kind == SurfaceKind.TEXT_FIELD
            is RestoredDestination.WidgetScreen,
            is RestoredDestination.QuickView,
            is RestoredDestination.PulledPanel,
            is RestoredDestination.WidgetUsage,
            is RestoredDestination.Connections -> kind == SurfaceKind.PANEL || kind == SurfaceKind.OVERLAY
        }
    }
}
