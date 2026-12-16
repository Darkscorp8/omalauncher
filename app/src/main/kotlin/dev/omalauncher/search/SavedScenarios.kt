package dev.omalauncher.search

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class ScenarioKind {
    ACTION,
    TERMINAL,
    AGENT,
}

data class SavedScenario(
    val id: String,
    val title: String,
    val kind: ScenarioKind,
    val payload: String,
    val requiresConfirm: Boolean = kind != ScenarioKind.ACTION,
    val jobDigest: String? = null,
)

sealed interface AgentActivation {
    data class RunJob(val entry: dev.omalauncher.jobs.JobEntry) : AgentActivation
    data class Confirm(
        val payload: String,
        val jobId: String? = null,
        val jobDigest: String? = null,
    ) : AgentActivation
    data class RunPrompt(val payload: String) : AgentActivation
    data object Disabled : AgentActivation
}

internal object SavedScenariosFormat {
    const val VERSION = 1

    fun load(text: String?): List<SavedScenario> {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<SavedScenario>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val title = item.optString("title").trim()
            val kind = runCatching { ScenarioKind.valueOf(item.optString("kind").uppercase()) }.getOrNull() ?: continue
            val payload = item.optString("payload").trim()
            if (id.isEmpty() || title.isEmpty() || payload.isEmpty()) continue
            val confirm = item.optBoolean("confirm", kind != ScenarioKind.ACTION)
            val jobDigest = item.optString("jobDigest").takeIf { it.isNotEmpty() }
            out += SavedScenario(id, title, kind, payload, confirm, jobDigest)
        }
        return out
    }

    fun encode(items: List<SavedScenario>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("kind", item.kind.name.lowercase())
                    .put("payload", item.payload)
                    .put("confirm", item.requiresConfirm)
                    .apply { item.jobDigest?.let { put("jobDigest", it) } },
            )
        }
        return Versioned.write(VERSION, JSONObject().put("items", arr))
    }
}

class SavedScenarios(
    private val file: File,
) {
    private val lock = Any()
    private var items: ArrayList<SavedScenario> = ArrayList(loadFromDisk())

    private fun loadFromDisk(): List<SavedScenario> {
        val raw = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        return SavedScenariosFormat.load(raw)
    }

    fun list(): List<SavedScenario> = synchronized(lock) { items.toList() }

    fun save(scenario: SavedScenario) {
        synchronized(lock) {
            val idx = items.indexOfFirst { it.id == scenario.id }
            if (idx >= 0) items[idx] = scenario else items.add(scenario)
            persistLocked()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            if (items.removeAll { it.id == id }) persistLocked()
        }
    }

    fun clear() {
        synchronized(lock) {
            items.clear()
            if (file.exists()) file.delete()
        }
    }

    fun bindApprovedJob(
        spec: dev.omalauncher.jobs.JobSpec,
        approved: Boolean,
    ): Boolean {
        if (!approved) return false
        save(
            SavedScenario(
                id = "job-${spec.id}",
                title = spec.title,
                kind = ScenarioKind.AGENT,
                payload = spec.prompt,
                requiresConfirm = spec.mode != dev.omalauncher.jobs.JobMode.READ_ONLY,
                jobDigest = dev.omalauncher.jobs.JobToml.digest(spec),
            ),
        )
        return true
    }

    fun approvedJobFor(
        scenarioId: String,
        jobStore: dev.omalauncher.jobs.JobStore,
    ): dev.omalauncher.jobs.JobEntry? {
        if (!scenarioId.startsWith("job-")) return null
        val jobId = scenarioId.removePrefix("job-")
        val entry = jobStore.find(jobId) ?: return null
        return if (entry.approved && !entry.paused) entry else null
    }

    fun resolveAgentActivation(
        scenario: SavedScenario,
        jobStore: dev.omalauncher.jobs.JobStore,
    ): AgentActivation {
        if (scenario.id.startsWith("job-")) {
            val approvedJob = approvedJobFor(scenario.id, jobStore) ?: return AgentActivation.Disabled
            val currentDigest = dev.omalauncher.jobs.JobToml.digest(approvedJob.spec)
            if (scenario.jobDigest == null || scenario.jobDigest != currentDigest) return AgentActivation.Disabled
            return if (scenario.requiresConfirm || approvedJob.spec.mode != dev.omalauncher.jobs.JobMode.READ_ONLY) {
                AgentActivation.Confirm(scenario.payload, approvedJob.spec.id, currentDigest)
            } else {
                AgentActivation.RunJob(approvedJob)
            }
        }
        return if (scenario.requiresConfirm) {
            AgentActivation.Confirm(scenario.payload)
        } else {
            AgentActivation.RunPrompt(scenario.payload)
        }
    }

    private fun persistLocked() {
        AtomicFiles.write(file, SavedScenariosFormat.encode(items).toByteArray())
    }

    companion object {
        const val FILE_NAME = "saved-scenarios.json"
    }
}
