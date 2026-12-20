package dev.omalauncher.widgets

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class RestoreItemKind(
    val wire: String,
) {
    PROJECT("project"),
    APP("app"),
    DIRECTORY("directory"),
    EDITOR_FILE("editor_file"),
    ;

    companion object {
        fun of(wire: String): RestoreItemKind? = entries.firstOrNull { it.wire == wire }
    }
}

data class RestoreCandidate(
    val id: String,
    val kind: RestoreItemKind,
    val label: String,
    val workspaceId: String,
    val projectId: String? = null,
    val workdir: String? = null,
    val agentBin: String? = null,
    val linuxDesktopId: String? = null,
    val guestPaths: List<String> = emptyList(),
    val path: String? = null,
    val recordedAtMs: Long = 0L,
)

data class ResolvedRestoreItem(
    val candidate: RestoreCandidate,
    val available: Boolean,
    val alreadyOpen: Boolean = false,
    val unavailableReason: String? = null,
)

class WorkspaceSessionStore(
    private val file: File,
    private val bootToken: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val items = LinkedHashMap<String, RestoreCandidate>()
    private var lastBootToken: String? = null
    private var dismissedInCurrentBoot = false

    init {
        loadLocked()
    }

    fun candidates(workspaceId: String? = null): List<RestoreCandidate> =
        synchronized(lock) {
            val all = items.values.toList()
            if (workspaceId == null) all else all.filter { it.workspaceId == workspaceId }
        }

    fun hasPendingAfterRestart(): Boolean =
        synchronized(lock) {
            !dismissedInCurrentBoot &&
                lastBootToken != null &&
                lastBootToken != bootToken &&
                items.isNotEmpty()
        }

    fun markHandledForSession() {
        synchronized(lock) {
            dismissedInCurrentBoot = true
            lastBootToken = bootToken
            saveLocked()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            items.clear()
            dismissedInCurrentBoot = true
            lastBootToken = bootToken
            saveLocked()
        }
    }

    fun recordProject(
        workspaceId: String,
        projectId: String,
        name: String,
        workdir: String,
        agentBin: String?,
    ) {
        record(
            RestoreCandidate(
                id = "project:$workspaceId:$projectId",
                kind = RestoreItemKind.PROJECT,
                label = name,
                workspaceId = workspaceId,
                projectId = projectId,
                workdir = workdir,
                agentBin = agentBin,
                recordedAtMs = clock(),
            ),
        )
    }

    fun recordLinuxApp(
        workspaceId: String,
        desktopId: String,
        label: String,
        guestPaths: List<String> = emptyList(),
    ) {
        val suffix = if (guestPaths.isEmpty()) "" else ":" + guestPaths.joinToString("|")
        record(
            RestoreCandidate(
                id = "linux:$workspaceId:$desktopId$suffix",
                kind = RestoreItemKind.APP,
                label = label,
                workspaceId = workspaceId,
                linuxDesktopId = desktopId,
                guestPaths = guestPaths,
                recordedAtMs = clock(),
            ),
        )
    }

    fun recordDirectory(
        workspaceId: String,
        path: String,
        label: String = path,
    ) {
        record(
            RestoreCandidate(
                id = "dir:$workspaceId:$path",
                kind = RestoreItemKind.DIRECTORY,
                label = label,
                workspaceId = workspaceId,
                path = path,
                recordedAtMs = clock(),
            ),
        )
    }

    fun recordEditorFile(
        workspaceId: String,
        path: String,
        label: String = path.substringAfterLast('/'),
    ) {
        record(
            RestoreCandidate(
                id = "edit:$workspaceId:$path",
                kind = RestoreItemKind.EDITOR_FILE,
                label = label,
                workspaceId = workspaceId,
                path = path,
                recordedAtMs = clock(),
            ),
        )
    }

    private fun record(candidate: RestoreCandidate) {
        synchronized(lock) {
            items.remove(candidate.id)
            items[candidate.id] = candidate
            while (items.size > MAX_CANDIDATES) {
                val oldest = items.keys.firstOrNull() ?: break
                items.remove(oldest)
            }
            lastBootToken = bootToken
            saveLocked()
        }
    }

    fun resolveAll(
        workspaceId: String? = null,
        validateProject: (projectId: String) -> Pair<Boolean, String?>,
        checkLinuxApp: (desktopId: String, guestPaths: List<String>) -> Triple<Boolean, Boolean, String?>,
        checkPathExists: (String) -> Boolean,
    ): List<ResolvedRestoreItem> {
        val list = candidates(workspaceId)
        return list.map { c ->
            when (c.kind) {
                RestoreItemKind.PROJECT -> {
                    val pid = c.projectId
                    if (pid == null) {
                        ResolvedRestoreItem(c, available = false, unavailableReason = "missing project")
                    } else {
                        val (ok, reason) = validateProject(pid)
                        ResolvedRestoreItem(c, available = ok, unavailableReason = reason)
                    }
                }
                RestoreItemKind.APP -> {
                    val desktopId = c.linuxDesktopId
                    if (desktopId == null) {
                        ResolvedRestoreItem(c, available = false, unavailableReason = "unknown destination")
                    } else {
                        val (ok, open, reason) = checkLinuxApp(desktopId, c.guestPaths)
                        ResolvedRestoreItem(c, available = ok, alreadyOpen = open, unavailableReason = reason)
                    }
                }
                RestoreItemKind.DIRECTORY, RestoreItemKind.EDITOR_FILE -> {
                    val path = c.path
                    val ok = path != null && checkPathExists(path)
                    ResolvedRestoreItem(c, available = ok, unavailableReason = if (ok) null else "path unavailable")
                }
            }
        }
    }

    private fun loadLocked() {
        val json =
            Versioned.read(file.takeIf { it.exists() }?.readText(), VERSION) { from, data ->
                when (from) {
                    1 -> data
                    2 -> withoutAndroidApps(data as JSONObject)
                    else -> error("no migration from v$from")
                }
            } as? JSONObject ?: return
        lastBootToken = json.optString(KEY_BOOT).trim().ifEmpty { null }
        items.clear()
        json.optJSONArray(KEY_ITEMS)?.mapObjects { obj ->
            val id = obj.optString("id").trim().takeIf { it.isNotEmpty() } ?: return@mapObjects null
            val kind = RestoreItemKind.of(obj.optString("kind")) ?: return@mapObjects null
            val label = obj.optString("label").trim().takeIf { it.isNotEmpty() } ?: return@mapObjects null
            val wsId = obj.optString("workspaceId").trim().takeIf { it.isNotEmpty() } ?: return@mapObjects null
            val paths = ArrayList<String>()
            obj.optJSONArray("guestPaths")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotEmpty() }?.let { paths += it }
                }
            }
            RestoreCandidate(
                id = id,
                kind = kind,
                label = label,
                workspaceId = wsId,
                projectId = obj.optString("projectId").ifEmpty { null },
                workdir = obj.optString("workdir").ifEmpty { null },
                agentBin = obj.optString("agentBin").ifEmpty { null },
                linuxDesktopId = obj.optString("linuxDesktopId").ifEmpty { null },
                guestPaths = paths,
                path = obj.optString("path").ifEmpty { null },
                recordedAtMs = obj.optLong("recordedAtMs"),
            )
        }?.forEach { items[it.id] = it }
    }

    private fun saveLocked() {
        val arr = JSONArray()
        for (c in items.values) {
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("kind", c.kind.wire)
                    .put("label", c.label)
                    .put("workspaceId", c.workspaceId)
                    .apply {
                        c.projectId?.let { put("projectId", it) }
                        c.workdir?.let { put("workdir", it) }
                        c.agentBin?.let { put("agentBin", it) }
                        c.linuxDesktopId?.let { put("linuxDesktopId", it) }
                        if (c.guestPaths.isNotEmpty()) put("guestPaths", JSONArray(c.guestPaths))
                        c.path?.let { put("path", it) }
                    }
                    .put("recordedAtMs", c.recordedAtMs),
            )
        }
        val root =
            JSONObject()
                .apply { lastBootToken?.let { put(KEY_BOOT, it) } }
                .put(KEY_ITEMS, arr)
        Versioned.writeFile(file, VERSION, root)
    }

    companion object {
        const val FILE_NAME = "session-restore.json"
        private const val VERSION = 3
        private const val MAX_CANDIDATES = 24
        private const val KEY_BOOT = "bootToken"
        private const val KEY_ITEMS = "items"

        private fun withoutAndroidApps(data: JSONObject): JSONObject {
            val items = data.optJSONArray(KEY_ITEMS) ?: return data
            val kept = JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (!item.has("androidComponent")) kept.put(item)
            }
            return data.put(KEY_ITEMS, kept)
        }
    }
}
