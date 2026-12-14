package dev.omalauncher.actions

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class BoundAppAction(
    val id: String,
    val profile: Long?,
    val packageName: String,
    val shortcutId: String,
    val label: String,
)

internal object BoundAppActionsFormat {
    const val VERSION = 1

    fun load(text: String?): List<BoundAppAction> {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<BoundAppAction>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val pkg = item.optString("package").trim()
            val shortcutId = item.optString("shortcutId").trim()
            val label = item.optString("label").trim()
            val profile = if (item.has("profile") && !item.isNull("profile")) item.optLong("profile") else null
            if (id.isEmpty() || pkg.isEmpty() || shortcutId.isEmpty() || label.isEmpty()) continue
            out += BoundAppAction(id, profile, pkg, shortcutId, label)
        }
        return out
    }

    fun encode(items: List<BoundAppAction>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("package", item.packageName)
                    .put("shortcutId", item.shortcutId)
                    .put("label", item.label)
                    .apply { if (item.profile != null) put("profile", item.profile) },
            )
        }
        return Versioned.write(VERSION, JSONObject().put("items", arr))
    }
}

class BoundAppActions(
    private val file: File,
) {
    private val lock = Any()
    private var items: ArrayList<BoundAppAction> = ArrayList(loadFromDisk())

    private fun loadFromDisk(): List<BoundAppAction> {
        val raw = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        return BoundAppActionsFormat.load(raw)
    }

    fun list(): List<BoundAppAction> = synchronized(lock) { items.toList() }

    fun get(id: String): BoundAppAction? = synchronized(lock) { items.firstOrNull { it.id == id } }

    fun bind(
        profile: Long?,
        packageName: String,
        shortcutId: String,
        label: String,
    ): BoundAppAction =
        synchronized(lock) {
            val existing = items.indexOfFirst { it.profile == profile && it.packageName == packageName && it.shortcutId == shortcutId }
            if (existing >= 0) {
                val updated = items[existing].copy(label = label)
                items[existing] = updated
                persistLocked()
                return@synchronized updated
            }
            val created = BoundAppAction("act_${UUID.randomUUID().toString().replace("-", "").take(12)}", profile, packageName, shortcutId, label)
            items += created
            persistLocked()
            created
        }

    fun rebind(
        id: String,
        profile: Long?,
        packageName: String,
        shortcutId: String,
        label: String,
    ): BoundAppAction? =
        synchronized(lock) {
            val idx = items.indexOfFirst { it.id == id }
            if (idx < 0) return@synchronized null
            val updated = BoundAppAction(id, profile, packageName, shortcutId, label)
            items[idx] = updated
            persistLocked()
            updated
        }

    fun remove(id: String) {
        synchronized(lock) {
            if (items.removeAll { it.id == id }) persistLocked()
        }
    }

    private fun persistLocked() {
        AtomicFiles.write(file, BoundAppActionsFormat.encode(items).toByteArray())
    }

    companion object {
        const val FILE_NAME = "bound-app-actions.json"
    }
}
