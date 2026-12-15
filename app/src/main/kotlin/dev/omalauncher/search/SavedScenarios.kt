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
)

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
            out += SavedScenario(id, title, kind, payload, confirm)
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
                    .put("confirm", item.requiresConfirm),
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

    private fun persistLocked() {
        AtomicFiles.write(file, SavedScenariosFormat.encode(items).toByteArray())
    }

    companion object {
        const val FILE_NAME = "saved-scenarios.json"
    }
}
