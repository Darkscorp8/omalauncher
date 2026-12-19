package dev.omalauncher.jobs

import dev.omalauncher.linux.Proot
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AgentProject(
    val id: String,
    val name: String,
    val workdir: String,
    val preferredAgent: String? = null,
    val sessionRefs: Map<String, String> = emptyMap(),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

enum class ProjectProblem {
    NAME_REQUIRED,
    FOLDER_INVALID,
    FOLDER_MISSING,
    NOT_FOUND,
}

class ProjectException(
    val problem: ProjectProblem,
    message: String,
) : IllegalArgumentException(message)

object ProjectPathValidator {
    fun normalizeGuestPath(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.code < 32 }) return null
        val expanded =
            when {
                trimmed == "~" -> Proot.GUEST_HOME
                trimmed.startsWith("~/") -> Proot.GUEST_HOME + trimmed.removePrefix("~")
                else -> trimmed
            }
        if (!expanded.startsWith("/")) return null
        val segments = expanded.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) return null
        return if (segments.isEmpty()) "/" else "/" + segments.joinToString("/")
    }

    fun validateGuestDir(
        raw: String,
        resolveGuestFile: (String) -> File?,
    ): Result<String> {
        val normalized =
            normalizeGuestPath(raw)
                ?: return Result.failure(ProjectException(ProjectProblem.FOLDER_INVALID, "invalid project directory"))
        val host = resolveGuestFile(normalized)
        if (host == null || !host.isDirectory) {
            return Result.failure(ProjectException(ProjectProblem.FOLDER_MISSING, "project directory does not exist: $normalized"))
        }
        return Result.success(normalized)
    }
}

class ProjectStore(
    private val file: File,
    private val resolveGuestFile: (String) -> File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val items = LinkedHashMap<String, AgentProject>()
    private var selectedId: String? = null

    private val _projects = MutableStateFlow<List<AgentProject>>(emptyList())
    val projects: StateFlow<List<AgentProject>> = _projects.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    init {
        loadLocked()
        publishLocked()
    }

    fun list(): List<AgentProject> = synchronized(lock) { items.values.toList() }

    fun find(id: String): AgentProject? = synchronized(lock) { items[id] }

    fun selected(): AgentProject? = synchronized(lock) { selectedId?.let { items[it] } }

    fun select(id: String?) {
        synchronized(lock) {
            selectedId = id?.takeIf { items.containsKey(it) }
            saveLocked()
            publishLocked()
        }
    }

    fun create(
        name: String,
        workdir: String,
        preferredAgent: String? = null,
        id: String? = null,
    ): Result<AgentProject> {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return Result.failure(ProjectException(ProjectProblem.NAME_REQUIRED, "project name is required"))
        val validDir = ProjectPathValidator.validateGuestDir(workdir, resolveGuestFile).getOrElse { return Result.failure(it) }
        val now = clock()
        synchronized(lock) {
            val baseId = id?.let { JobSpec.sanitizeId(it) } ?: JobSpec.sanitizeId(cleanName)
            var candidate = baseId
            var suffix = 2
            while (items.containsKey(candidate)) {
                candidate = "${baseId.take(JobSpec.MAX_ID_LENGTH - 4)}-$suffix"
                suffix++
            }
            val project =
                AgentProject(
                    id = candidate,
                    name = cleanName,
                    workdir = validDir,
                    preferredAgent = preferredAgent?.trim()?.ifEmpty { null },
                    createdAtMs = now,
                    updatedAtMs = now,
                )
            items[candidate] = project
            saveLocked()
            publishLocked()
            return Result.success(project)
        }
    }

    fun update(
        id: String,
        name: String? = null,
        workdir: String? = null,
        preferredAgent: String? = null,
        clearPreferredAgent: Boolean = false,
    ): Result<AgentProject> {
        val validatedDir =
            if (workdir != null) {
                ProjectPathValidator.validateGuestDir(workdir, resolveGuestFile).getOrElse { return Result.failure(it) }
            } else {
                null
            }
        synchronized(lock) {
            val current = items[id] ?: return Result.failure(ProjectException(ProjectProblem.NOT_FOUND, "project not found: $id"))
            val nextName = name?.trim()?.ifEmpty { null } ?: current.name
            val nextAgent =
                when {
                    clearPreferredAgent -> null
                    preferredAgent != null -> preferredAgent.trim().ifEmpty { null }
                    else -> current.preferredAgent
                }
            val updated =
                current.copy(
                    name = nextName,
                    workdir = validatedDir ?: current.workdir,
                    preferredAgent = nextAgent,
                    updatedAtMs = clock(),
                )
            items[id] = updated
            saveLocked()
            publishLocked()
            return Result.success(updated)
        }
    }

    fun delete(id: String): Boolean =
        synchronized(lock) {
            val removed = items.remove(id) != null
            if (removed) {
                if (selectedId == id) selectedId = null
                saveLocked()
                publishLocked()
            }
            removed
        }

    fun validateForLaunch(id: String): Result<AgentProject> {
        val project = find(id) ?: return Result.failure(ProjectException(ProjectProblem.NOT_FOUND, "project not found: $id"))
        val validDir =
            ProjectPathValidator.validateGuestDir(project.workdir, resolveGuestFile)
                .getOrElse { return Result.failure(it) }
        return Result.success(project.copy(workdir = validDir))
    }

    fun sessionFor(
        projectId: String,
        agentBin: String,
    ): String? = synchronized(lock) { items[projectId]?.sessionRefs?.get(agentBin) }

    fun setSession(
        projectId: String,
        agentBin: String,
        sessionId: String?,
    ) {
        synchronized(lock) {
            val current = items[projectId] ?: return
            val nextRefs = LinkedHashMap(current.sessionRefs)
            if (sessionId.isNullOrBlank()) {
                nextRefs.remove(agentBin)
            } else {
                nextRefs[agentBin] = sessionId
            }
            if (nextRefs == current.sessionRefs) return
            items[projectId] = current.copy(sessionRefs = nextRefs, updatedAtMs = clock())
            saveLocked()
            publishLocked()
        }
    }

    fun resolveAgentFor(
        projectId: String?,
        explicitAgent: String?,
        defaultAgent: String,
    ): String {
        val explicit = explicitAgent?.trim()?.takeIf { it.isNotEmpty() && it != JobSpec.DEFAULT_AGENT }
        if (explicit != null) return explicit
        val projectAgent = projectId?.let { find(it)?.preferredAgent }
        return projectAgent ?: defaultAgent.ifEmpty { "claude" }
    }

    private fun publishLocked() {
        _projects.value = items.values.toList()
        _selectedProjectId.value = selectedId
    }

    private fun loadLocked() {
        val json = Versioned.readFile(file, VERSION) ?: return
        items.clear()
        json.optJSONArray("projects")?.mapObjects { obj ->
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            val workdir = ProjectPathValidator.normalizeGuestPath(obj.optString("workdir")) ?: return@mapObjects null
            if (!JobSpec.isValidId(id) || name.isEmpty()) return@mapObjects null
            val preferred = obj.optString("preferredAgent").trim().ifEmpty { null }
            val refsObj = obj.optJSONObject("sessionRefs")
            val refs =
                if (refsObj != null) {
                    buildMap {
                        for (k in refsObj.keys()) {
                            val v = refsObj.optString(k).trim()
                            if (v.isNotEmpty()) put(k, v)
                        }
                    }
                } else {
                    emptyMap()
                }
            AgentProject(
                id = id,
                name = name,
                workdir = workdir,
                preferredAgent = preferred,
                sessionRefs = refs,
                createdAtMs = obj.optLong("createdAtMs"),
                updatedAtMs = obj.optLong("updatedAtMs"),
            )
        }?.forEach { items[it.id] = it }
        selectedId = json.optString("selectedId").trim().takeIf { it.isNotEmpty() && items.containsKey(it) }
    }

    private fun saveLocked() {
        val arr = JSONArray()
        for (p in items.values) {
            val refs = JSONObject()
            for ((k, v) in p.sessionRefs) refs.put(k, v)
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("workdir", p.workdir)
                    .apply { p.preferredAgent?.let { put("preferredAgent", it) } }
                    .put("sessionRefs", refs)
                    .put("createdAtMs", p.createdAtMs)
                    .put("updatedAtMs", p.updatedAtMs),
            )
        }
        val root =
            JSONObject()
                .put("projects", arr)
                .apply { selectedId?.let { put("selectedId", it) } }
        Versioned.writeFile(file, VERSION, root)
    }

    companion object {
        const val FILE_NAME = "agent-projects.json"
        private const val VERSION = 1
    }
}
