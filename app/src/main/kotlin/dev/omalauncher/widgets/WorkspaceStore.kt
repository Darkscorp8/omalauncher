package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.ConfigTransaction
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class Workspace(
    val id: String,
    val name: String,
    val activePage: Int = 1,
    val launchItems: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
)

enum class WorkspaceRuleKind(
    val wire: String,
) {
    EXTERNAL_DISPLAY("display"),
    AUDIO_DEVICE("device"),
    ;

    companion object {
        fun of(wire: String): WorkspaceRuleKind? = entries.firstOrNull { it.wire == wire }
    }
}

data class WorkspaceRule(
    val id: String,
    val workspaceId: String,
    val kind: WorkspaceRuleKind,
    val target: String = "",
    val enabled: Boolean = true,
)

data class WorkspacePreview(
    val id: String,
    val name: String,
    val pages: Int,
    val widgets: List<String>,
    val apps: List<String>,
    val androidWidgetCount: Int,
    val stackCount: Int,
    val screens: Set<Screen>,
    val problems: List<String>,
)

data class WorkspaceTemplate(
    val id: String,
    val name: String,
)

data class DeletedWorkspace(
    val workspace: Workspace,
    val layoutText: String?,
    val wasActive: Boolean,
)

sealed interface WorkspaceSwitchResult {
    data class Success(
        val workspace: Workspace,
        val activePage: Int,
    ) : WorkspaceSwitchResult

    data class AlreadyActive(
        val workspace: Workspace,
    ) : WorkspaceSwitchResult

    data class Failed(
        val reasons: List<String>,
    ) : WorkspaceSwitchResult
}

sealed interface AutoSwitchDecision {
    data object None : AutoSwitchDecision

    data class SwitchTo(
        val workspaceId: String,
        val reason: String,
        val isRestore: Boolean,
    ) : AutoSwitchDecision
}

class WorkspaceStore(
    private val dir: File,
    private val layoutFile: File,
    private val transaction: ConfigTransaction,
    private val clock: () -> Long = System::currentTimeMillis,
    private val defaultName: String = DEFAULT_NAME,
) {
    private val lock = Any()
    private val indexFile = File(dir, INDEX_FILE)
    private val layoutsDir = File(dir, LAYOUTS_DIR)

    private var unknownTop: Map<String, Any> = emptyMap()
    private val items = LinkedHashMap<String, Workspace>()
    private val ruleItems = ArrayList<WorkspaceRule>()
    private var activeWorkspaceId: String = DEFAULT_ID
    private var lastDeleted: DeletedWorkspace? = null

    private var manualOverride = false
    private var previousBeforeAuto: String? = null
    private var activeRuleWorkspaceId: String? = null

    private val _workspaces = MutableStateFlow<List<Workspace>>(emptyList())
    val workspaces: StateFlow<List<Workspace>> = _workspaces.asStateFlow()

    private val _activeId = MutableStateFlow(DEFAULT_ID)
    val activeId: StateFlow<String> = _activeId.asStateFlow()

    private val _rules = MutableStateFlow<List<WorkspaceRule>>(emptyList())
    val rules: StateFlow<List<WorkspaceRule>> = _rules.asStateFlow()

    private val _canUndoDelete = MutableStateFlow(false)
    val canUndoDelete: StateFlow<Boolean> = _canUndoDelete.asStateFlow()

    private val _manualOverrideActive = MutableStateFlow(false)
    val manualOverrideActive: StateFlow<Boolean> = _manualOverrideActive.asStateFlow()

    init {
        loadOrAdopt()
    }

    fun list(): List<Workspace> = synchronized(lock) { items.values.toList() }

    fun active(): Workspace = synchronized(lock) { items[activeWorkspaceId] ?: items.values.first() }

    fun find(idOrName: String): Workspace? {
        val needle = idOrName.trim()
        if (needle.isEmpty()) return null
        return synchronized(lock) {
            items[needle] ?: items.values.firstOrNull { it.name.equals(needle, ignoreCase = true) }
        }
    }

    fun hasUndoDelete(): Boolean = synchronized(lock) { lastDeleted != null }

    fun isManualOverride(): Boolean = synchronized(lock) { manualOverride }

    fun clearManualOverride() {
        synchronized(lock) {
            manualOverride = false
            _manualOverrideActive.value = false
        }
    }

    fun layoutFileFor(id: String): File = File(layoutsDir, "$id.toml")

    fun createFromCurrent(
        name: String,
        currentLayoutText: String,
        activePage: Int = 1,
    ): Result<Workspace> {
        val clean = name.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("workspace name is required"))
        val validated = validateLayoutText(currentLayoutText)
        if (validated.isNotEmpty()) return Result.failure(IllegalArgumentException(validated.first()))
        synchronized(lock) {
            val id = uniqueId(clean)
            val now = clock()
            val ws = Workspace(id = id, name = clean, activePage = activePage, updatedAtMs = now)
            AtomicFiles.write(layoutFileFor(id), currentLayoutText.toByteArray())
            items[id] = ws
            saveIndexLocked()
            publishLocked()
            return Result.success(ws)
        }
    }

    fun createFromTemplate(
        templateId: String,
        name: String,
        currentLayoutText: String,
    ): Result<Workspace> {
        val clean = name.trim().ifEmpty { STARTER_TEMPLATES.firstOrNull { it.id == templateId }?.name ?: return Result.failure(IllegalArgumentException("unknown template")) }
        val baseTable = runCatching { Toml.parse(currentLayoutText) }.getOrDefault(emptyMap())
        val columns = (baseTable["columns"] as? Double)?.toInt()?.coerceIn(1, 20) ?: CLASSIC_COLUMNS
        val header =
            linkedMapOf<String, Any>(
                "version" to HomeFile.VERSION.toDouble(),
                "columns" to columns.toDouble(),
                "page" to listOf(linkedMapOf<String, Any>("tiles" to emptyList<Any>())),
            )
        val text = Toml.write(header, HomeFile.HEADER)
        return createFromCurrent(clean, text, activePage = 1)
    }

    fun clone(
        sourceId: String,
        name: String,
        currentLayoutText: String,
    ): Result<Workspace> {
        val clean = name.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("workspace name is required"))
        synchronized(lock) {
            val source = items[sourceId] ?: return Result.failure(IllegalArgumentException("workspace not found"))
            val text =
                if (sourceId == activeWorkspaceId) {
                    currentLayoutText
                } else {
                    readLayoutText(sourceId) ?: return Result.failure(IllegalStateException("source layout is missing"))
                }
            val id = uniqueId(clean)
            val now = clock()
            val ws = source.copy(id = id, name = clean, updatedAtMs = now)
            AtomicFiles.write(layoutFileFor(id), text.toByteArray())
            items[id] = ws
            saveIndexLocked()
            publishLocked()
            return Result.success(ws)
        }
    }

    fun rename(
        id: String,
        newName: String,
    ): Result<Workspace> {
        val clean = newName.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("workspace name is required"))
        synchronized(lock) {
            val current = items[id] ?: return Result.failure(IllegalArgumentException("workspace not found"))
            val updated = current.copy(name = clean, updatedAtMs = clock())
            items[id] = updated
            saveIndexLocked()
            publishLocked()
            return Result.success(updated)
        }
    }

    fun setLaunchItems(
        id: String,
        launchItems: List<String>,
    ): Result<Workspace> {
        synchronized(lock) {
            val current = items[id] ?: return Result.failure(IllegalArgumentException("workspace not found"))
            val updated = current.copy(launchItems = launchItems.map { it.trim() }.filter { it.isNotEmpty() }.distinct(), updatedAtMs = clock())
            items[id] = updated
            saveIndexLocked()
            publishLocked()
            return Result.success(updated)
        }
    }

    fun delete(
        id: String,
        currentLayoutText: String,
        currentActivePage: Int = 1,
        applyLayout: (String) -> Boolean = { true },
    ): Result<Workspace> {
        synchronized(lock) {
            if (items.size <= 1) return Result.failure(IllegalStateException("cannot delete the only workspace"))
            val target = items[id] ?: return Result.failure(IllegalArgumentException("workspace not found"))
            val wasActive = id == activeWorkspaceId
            val savedText =
                if (wasActive) {
                    currentLayoutText
                } else {
                    readLayoutText(id)
                }
            if (wasActive) {
                val fallback = items.values.first { it.id != id }
                val switched = switchLocked(fallback.id, currentLayoutText, currentActivePage, manual = false, applyLayout = applyLayout)
                if (switched is WorkspaceSwitchResult.Failed) {
                    return Result.failure(IllegalStateException(switched.reasons.joinToString("; ")))
                }
            }
            items.remove(id)
            ruleItems.removeAll { it.workspaceId == id }
            if (previousBeforeAuto == id) previousBeforeAuto = null
            if (activeRuleWorkspaceId == id) activeRuleWorkspaceId = null
            layoutFileFor(id).delete()
            lastDeleted = DeletedWorkspace(target, savedText, wasActive)
            saveIndexLocked()
            publishLocked()
            return Result.success(target)
        }
    }

    fun undoDelete(): Result<Workspace> {
        synchronized(lock) {
            val deleted = lastDeleted ?: return Result.failure(IllegalStateException("nothing to undo"))
            var restoredId = deleted.workspace.id
            if (restoredId in items) restoredId = uniqueId(deleted.workspace.name)
            val ws = deleted.workspace.copy(id = restoredId, updatedAtMs = clock())
            deleted.layoutText?.let { AtomicFiles.write(layoutFileFor(restoredId), it.toByteArray()) }
            items[restoredId] = ws
            lastDeleted = null
            saveIndexLocked()
            publishLocked()
            return Result.success(ws)
        }
    }

    fun preview(
        id: String,
        currentLayoutText: String,
        knownWidgets: Set<String> = emptySet(),
        knownApps: Set<String> = emptySet(),
    ): WorkspacePreview? {
        val ws: Workspace
        val text: String
        synchronized(lock) {
            ws = items[id] ?: return null
            text =
                if (id == activeWorkspaceId) {
                    currentLayoutText
                } else {
                    readLayoutText(id) ?: return WorkspacePreview(
                        id = ws.id,
                        name = ws.name,
                        pages = 0,
                        widgets = emptyList(),
                        apps = emptyList(),
                        androidWidgetCount = 0,
                        stackCount = 0,
                        screens = emptySet(),
                        problems = listOf("layout file is missing"),
                    )
                }
        }
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                return WorkspacePreview(ws.id, ws.name, 0, emptyList(), emptyList(), 0, 0, emptySet(), listOf(e.message ?: "invalid TOML"))
            }
        val decoded = HomeFile.decode(parsed, CLASSIC_COLUMNS)
        val widgets = ArrayList<String>()
        val apps = ArrayList<String>()
        var androidCount = 0
        var stackCount = 0
        fun collectTile(tile: Tile) {
            when (tile) {
                is WidgetTile -> widgets += tile.file
                is AppTile -> apps += tile.app
                is FolderTile -> apps += tile.apps
                is AndroidWidgetTile -> androidCount++
                is StackTile -> {
                    stackCount++
                    tile.tiles.forEach(::collectTile)
                }
            }
        }
        for (page in decoded.layout.pages) {
            when (page) {
                is FacePage -> widgets += page.file
                is TilePage -> page.tiles.forEach(::collectTile)
            }
        }
        val problems = ArrayList(decoded.problems)
        if (knownWidgets.isNotEmpty()) {
            for (w in widgets.distinct()) {
                if (w !in knownWidgets) problems += "missing widget: $w"
            }
        }
        if (knownApps.isNotEmpty()) {
            for (a in apps.distinct()) {
                if (a !in knownApps) problems += "unavailable app: $a"
            }
        }
        return WorkspacePreview(
            id = ws.id,
            name = ws.name,
            pages = decoded.layout.pages.size,
            widgets = widgets.distinct(),
            apps = apps.distinct(),
            androidWidgetCount = androidCount,
            stackCount = stackCount,
            screens = decoded.screens.keys + Screen.MAIN,
            problems = problems,
        )
    }

    fun switchTo(
        targetId: String,
        outgoingLayoutText: String,
        outgoingActivePage: Int,
        manual: Boolean = true,
        applyLayout: (String) -> Boolean,
    ): WorkspaceSwitchResult =
        synchronized(lock) {
            switchLocked(targetId, outgoingLayoutText, outgoingActivePage, manual, applyLayout)
        }

    private fun switchLocked(
        targetId: String,
        outgoingLayoutText: String,
        outgoingActivePage: Int,
        manual: Boolean,
        applyLayout: (String) -> Boolean,
    ): WorkspaceSwitchResult {
        val target = items[targetId] ?: return WorkspaceSwitchResult.Failed(listOf("workspace not found: $targetId"))
        if (targetId == activeWorkspaceId) {
            return WorkspaceSwitchResult.AlreadyActive(target)
        }
        val incomingFile = layoutFileFor(targetId)
        val incomingText =
            runCatching { incomingFile.takeIf { it.isFile }?.readText() }.getOrNull()
                ?: return WorkspaceSwitchResult.Failed(listOf("layout file for ${target.name} is missing"))
        val validation = validateLayoutText(incomingText)
        if (validation.isNotEmpty()) {
            return WorkspaceSwitchResult.Failed(validation)
        }
        val outgoingId = activeWorkspaceId
        val outgoingWorkspace = items[outgoingId]
        val updatedItems = LinkedHashMap(items)
        if (outgoingWorkspace != null) {
            updatedItems[outgoingId] = outgoingWorkspace.copy(activePage = outgoingActivePage, updatedAtMs = clock())
        }
        val nextIndexText = serializeIndex(updatedItems, ruleItems, targetId)
        val edits =
            listOf(
                ConfigTransaction.Edit(layoutFileFor(outgoingId), fileDigest(layoutFileFor(outgoingId)), outgoingLayoutText.toByteArray()),
                ConfigTransaction.Edit(layoutFile, fileDigest(layoutFile), incomingText.toByteArray()),
                ConfigTransaction.Edit(indexFile, fileDigest(indexFile), nextIndexText.toByteArray()),
            )
        val outcome = transaction.commit(edits) { emptyList() }
        if (outcome !is ConfigTransaction.Outcome.Committed) {
            val reasons =
                when (outcome) {
                    is ConfigTransaction.Outcome.Refused -> outcome.reasons
                    is ConfigTransaction.Outcome.Reverted -> outcome.reasons
                    is ConfigTransaction.Outcome.Committed -> emptyList()
                }
            return WorkspaceSwitchResult.Failed(reasons)
        }
        if (!applyLayout(incomingText)) {
            return WorkspaceSwitchResult.Failed(listOf("failed to apply layout for ${target.name}"))
        }
        items.clear()
        items.putAll(updatedItems)
        activeWorkspaceId = targetId
        if (manual && activeRuleWorkspaceId != null) {
            manualOverride = true
        }
        publishLocked()
        return WorkspaceSwitchResult.Success(target, target.activePage)
    }

    fun allInactiveAndroidWidgetIds(): Set<String> =
        synchronized(lock) {
            val ids = HashSet<String>()
            for ((id, _) in items) {
                if (id == activeWorkspaceId) continue
                val text = readLayoutText(id) ?: continue
                val parsed = runCatching { Toml.parse(text) }.getOrNull() ?: continue
                val decoded = HomeFile.decode(parsed, CLASSIC_COLUMNS)
                for (page in decoded.layout.pages) {
                    if (page is TilePage) {
                        for (tile in page.tiles) collectAndroidWidgetIds(tile, ids)
                    }
                }
            }
            ids
        }

    fun addRule(
        workspaceId: String,
        kind: WorkspaceRuleKind,
        target: String = "",
    ): Result<WorkspaceRule> {
        synchronized(lock) {
            if (workspaceId !in items) return Result.failure(IllegalArgumentException("workspace not found"))
            val cleanTarget = target.trim()
            val rule =
                WorkspaceRule(
                    id = "rule-${clock().toString(36)}-${ruleItems.size + 1}",
                    workspaceId = workspaceId,
                    kind = kind,
                    target = cleanTarget,
                    enabled = true,
                )
            ruleItems += rule
            saveIndexLocked()
            publishLocked()
            return Result.success(rule)
        }
    }

    fun setRuleEnabled(
        ruleId: String,
        enabled: Boolean,
    ) {
        synchronized(lock) {
            val idx = ruleItems.indexOfFirst { it.id == ruleId }
            if (idx < 0) return
            ruleItems[idx] = ruleItems[idx].copy(enabled = enabled)
            saveIndexLocked()
            publishLocked()
        }
    }

    fun removeRule(ruleId: String) {
        synchronized(lock) {
            if (ruleItems.removeAll { it.id == ruleId }) {
                saveIndexLocked()
                publishLocked()
            }
        }
    }

    fun previewRuleMatch(
        connectedExternalDisplays: List<String>,
        connectedAudioDevices: List<String>,
    ): WorkspaceRule? =
        synchronized(lock) {
            matchingRuleLocked(connectedExternalDisplays, connectedAudioDevices)
        }

    fun evaluateHardwareChange(
        connectedExternalDisplays: List<String>,
        connectedAudioDevices: List<String>,
    ): AutoSwitchDecision =
        synchronized(lock) {
            val match = matchingRuleLocked(connectedExternalDisplays, connectedAudioDevices)
            if (match == null) {
                val restoreTo = previousBeforeAuto
                val wasAuto = activeRuleWorkspaceId != null
                activeRuleWorkspaceId = null
                previousBeforeAuto = null
                if (manualOverride) {
                    manualOverride = false
                    _manualOverrideActive.value = false
                    return AutoSwitchDecision.None
                }
                if (wasAuto && restoreTo != null && restoreTo in items && restoreTo != activeWorkspaceId) {
                    return AutoSwitchDecision.SwitchTo(restoreTo, "hardware detached", isRestore = true)
                }
                return AutoSwitchDecision.None
            }
            if (manualOverride) return AutoSwitchDecision.None
            if (activeRuleWorkspaceId == null && previousBeforeAuto == null) {
                previousBeforeAuto = activeWorkspaceId
            }
            activeRuleWorkspaceId = match.workspaceId
            if (match.workspaceId == activeWorkspaceId) return AutoSwitchDecision.None
            return AutoSwitchDecision.SwitchTo(match.workspaceId, ruleDescription(match), isRestore = false)
        }

    private fun matchingRuleLocked(
        connectedExternalDisplays: List<String>,
        connectedAudioDevices: List<String>,
    ): WorkspaceRule? {
        for (rule in ruleItems) {
            if (!rule.enabled || rule.workspaceId !in items) continue
            val matched =
                when (rule.kind) {
                    WorkspaceRuleKind.EXTERNAL_DISPLAY ->
                        connectedExternalDisplays.isNotEmpty() &&
                            (rule.target.isEmpty() || connectedExternalDisplays.any { it.contains(rule.target, ignoreCase = true) })
                    WorkspaceRuleKind.AUDIO_DEVICE ->
                        connectedAudioDevices.isNotEmpty() &&
                            (rule.target.isEmpty() || connectedAudioDevices.any { it.contains(rule.target, ignoreCase = true) })
                }
            if (matched) return rule
        }
        return null
    }

    private fun ruleDescription(rule: WorkspaceRule): String =
        when (rule.kind) {
            WorkspaceRuleKind.EXTERNAL_DISPLAY -> if (rule.target.isEmpty()) "external display connected" else "display ${rule.target} connected"
            WorkspaceRuleKind.AUDIO_DEVICE -> if (rule.target.isEmpty()) "audio device connected" else "device ${rule.target} connected"
        }

    private fun collectAndroidWidgetIds(
        tile: Tile,
        out: MutableSet<String>,
    ) {
        when (tile) {
            is AndroidWidgetTile -> out += tile.id
            is StackTile -> tile.tiles.forEach { collectAndroidWidgetIds(it, out) }
            else -> {}
        }
    }

    private fun validateLayoutText(text: String): List<String> {
        if (text.isBlank()) return listOf("layout is empty")
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                return listOf(e.message ?: "invalid TOML")
            }
        if ("page" !in parsed) return listOf("layout has no [[page]]")
        return emptyList()
    }

    private fun loadOrAdopt() {
        if (!indexFile.isFile) {
            val initial = Workspace(id = DEFAULT_ID, name = defaultName, activePage = 1, updatedAtMs = clock())
            items[DEFAULT_ID] = initial
            activeWorkspaceId = DEFAULT_ID
            saveIndexLocked()
            publishLocked()
            return
        }
        val text = runCatching { indexFile.readText() }.getOrNull().orEmpty()
        val parsed = runCatching { Toml.parse(text) }.getOrNull()
        if (parsed == null) {
            val fallback = Workspace(id = DEFAULT_ID, name = defaultName, activePage = 1, updatedAtMs = clock())
            items[DEFAULT_ID] = fallback
            activeWorkspaceId = DEFAULT_ID
            publishLocked()
            return
        }
        unknownTop = parsed.filterKeys { it !in KNOWN_TOP_KEYS }
        val rawList = parsed[KEY_WORKSPACE] as? List<*>
        rawList?.forEach { entry ->
            val map = entry as? Map<*, *> ?: return@forEach
            val id = (map["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val name = (map["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: id
            val page = (map["active_page"] as? Double)?.toInt() ?: 1
            val launch = (map["launch_items"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
            val updated = (map["updated_at"] as? Double)?.toLong() ?: 0L
            items[id] = Workspace(id, name, page, launch, updated)
        }
        if (items.isEmpty()) {
            items[DEFAULT_ID] = Workspace(id = DEFAULT_ID, name = defaultName, activePage = 1, updatedAtMs = clock())
        }
        val wantedActive = (parsed[KEY_ACTIVE] as? String)?.trim()
        activeWorkspaceId = wantedActive?.takeIf { it in items } ?: items.keys.first()
        val rawRules = parsed[KEY_RULE] as? List<*>
        rawRules?.forEach { entry ->
            val map = entry as? Map<*, *> ?: return@forEach
            val id = (map["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val wsId = (map["workspace"] as? String)?.trim()?.takeIf { it in items } ?: return@forEach
            val kind = (map["kind"] as? String)?.let(WorkspaceRuleKind::of) ?: return@forEach
            val target = (map["target"] as? String)?.trim().orEmpty()
            val enabled = (map["enabled"] as? Boolean) ?: true
            ruleItems += WorkspaceRule(id, wsId, kind, target, enabled)
        }
        publishLocked()
    }

    private fun readLayoutText(id: String): String? =
        runCatching { layoutFileFor(id).takeIf { it.isFile }?.readText() }.getOrNull()

    private fun fileDigest(file: File): String? =
        if (file.isFile) sha256Hex(file.readBytes()) else null

    private fun uniqueId(name: String): String {
        val base =
            name
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .ifEmpty { "workspace" }
                .take(32)
        var candidate = base
        var n = 2
        while (candidate in items) {
            candidate = "${base.take(28)}-$n"
            n++
        }
        return candidate
    }

    private fun saveIndexLocked() {
        val text = serializeIndex(items, ruleItems, activeWorkspaceId)
        AtomicFiles.write(indexFile, text.toByteArray())
    }

    private fun serializeIndex(
        workspaces: Map<String, Workspace>,
        rules: List<WorkspaceRule>,
        active: String,
    ): String {
        val out = LinkedHashMap<String, Any>()
        out[KEY_VERSION] = VERSION.toDouble()
        out[KEY_ACTIVE] = active
        for ((k, v) in unknownTop) out[k] = v
        out[KEY_WORKSPACE] =
            workspaces.values.map { ws ->
                linkedMapOf<String, Any>(
                    "id" to ws.id,
                    "name" to ws.name,
                    "active_page" to ws.activePage.toDouble(),
                    "updated_at" to ws.updatedAtMs.toDouble(),
                ).apply {
                    if (ws.launchItems.isNotEmpty()) put("launch_items", ws.launchItems)
                }
            }
        if (rules.isNotEmpty()) {
            out[KEY_RULE] =
                rules.map { r ->
                    linkedMapOf<String, Any>(
                        "id" to r.id,
                        "workspace" to r.workspaceId,
                        "kind" to r.kind.wire,
                        "target" to r.target,
                        "enabled" to r.enabled,
                    )
                }
        }
        return Toml.write(out)
    }

    private fun publishLocked() {
        _workspaces.value = items.values.toList()
        _activeId.value = activeWorkspaceId
        _rules.value = ruleItems.toList()
        _canUndoDelete.value = lastDeleted != null
        _manualOverrideActive.value = manualOverride
    }

    companion object {
        const val VERSION = 1
        const val DEFAULT_ID = "default"
        const val DEFAULT_NAME = "Default"
        private const val INDEX_FILE = "workspaces.toml"
        private const val LAYOUTS_DIR = "layouts"
        private const val KEY_VERSION = "version"
        private const val KEY_ACTIVE = "active"
        private const val KEY_WORKSPACE = "workspace"
        private const val KEY_RULE = "rule"
        private val KNOWN_TOP_KEYS = setOf(KEY_VERSION, KEY_ACTIVE, KEY_WORKSPACE, KEY_RULE)

        val STARTER_TEMPLATES =
            listOf(
                WorkspaceTemplate("everyday", "Everyday"),
                WorkspaceTemplate("development", "Development"),
                WorkspaceTemplate("car", "Car"),
                WorkspaceTemplate("external", "External display"),
                WorkspaceTemplate("minimal", "Minimal"),
            )
    }
}
