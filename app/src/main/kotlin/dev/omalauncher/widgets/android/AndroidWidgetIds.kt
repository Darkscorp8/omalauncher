package dev.omalauncher.widgets.android

import android.content.Context
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AndroidWidgetBinding(
    val appWidgetId: Int,
    val provider: String,
    val profile: Long? = null,
)

data class BoundWidgetInfo(
    val provider: String,
    val profile: Long? = null,
)

class AndroidWidgetIds(
    private val file: File,
) {
    private val bindings = LinkedHashMap<String, AndroidWidgetBinding>()
    private val pending = LinkedHashSet<Int>()

    init {
        load()
    }

    fun binding(placementId: String): AndroidWidgetBinding? = bindings[placementId]

    fun allBindings(): Map<String, AndroidWidgetBinding> = bindings.toMap()

    fun pendingIds(): Set<Int> = pending.toSet()

    fun addPending(appWidgetId: Int) {
        if (pending.add(appWidgetId)) save()
    }

    fun removePending(appWidgetId: Int) {
        if (pending.remove(appWidgetId)) save()
    }

    fun bind(
        placementId: String,
        appWidgetId: Int,
        provider: String,
        profile: Long?,
    ): Int? {
        val previous = bindings.put(placementId, AndroidWidgetBinding(appWidgetId, provider, profile))?.appWidgetId
        pending.remove(appWidgetId)
        save()
        return previous?.takeIf { it != appWidgetId }
    }

    fun unbind(placementId: String): Int? {
        val removed = bindings.remove(placementId)?.appWidgetId ?: return null
        save()
        return removed
    }

    fun unbindMissing(activePlacements: Set<String>): List<Int> {
        val removed = ArrayList<Int>()
        val it = bindings.entries.iterator()
        while (it.hasNext()) {
            val (id, binding) = it.next()
            if (id !in activePlacements) {
                removed += binding.appWidgetId
                it.remove()
            }
        }
        if (removed.isNotEmpty()) save()
        return removed
    }

    fun reconcile(
        hostIds: Set<Int>,
        boundInfo: (Int) -> BoundWidgetInfo?,
        activePlacements: Set<String>? = null,
    ): List<Int> {
        val orphaned = ArrayList<Int>()
        var changed = false

        if (pending.isNotEmpty()) {
            orphaned += pending
            pending.clear()
            changed = true
        }

        val it = bindings.entries.iterator()
        while (it.hasNext()) {
            val (placementId, binding) = it.next()
            val info = if (binding.appWidgetId in hostIds) boundInfo(binding.appWidgetId) else null
            val keep =
                (activePlacements == null || placementId in activePlacements) &&
                    info != null &&
                    info.provider == binding.provider &&
                    info.profile == binding.profile
            if (!keep) {
                if (binding.appWidgetId in hostIds) orphaned += binding.appWidgetId
                it.remove()
                changed = true
            }
        }

        val boundIds = bindings.values.map { it.appWidgetId }.toSet()
        for (id in hostIds) {
            if (id !in boundIds && id !in orphaned) orphaned += id
        }

        if (changed) save()
        return orphaned.distinct()
    }

    private fun load() {
        val root = Versioned.readFile(file, VERSION) ?: return
        root.optJSONObject(KEY_BINDINGS)?.mapEntries { _, obj ->
            val id = obj.optInt(KEY_ID, -1)
            val provider = obj.optString(KEY_PROVIDER).takeIf { it.isNotBlank() }
            if (id < 0 || provider == null) null
            else AndroidWidgetBinding(id, provider, if (obj.has(KEY_PROFILE) && !obj.isNull(KEY_PROFILE)) obj.optLong(KEY_PROFILE) else null)
        }?.let { bindings.putAll(it) }
        root.optJSONArray(KEY_PENDING)?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optInt(i, -1)
                if (id >= 0) pending += id
            }
        }
    }

    private fun save() {
        val bindingsJson = JSONObject()
        for ((placementId, binding) in bindings) {
            val obj =
                JSONObject()
                    .put(KEY_ID, binding.appWidgetId)
                    .put(KEY_PROVIDER, binding.provider)
            binding.profile?.let { obj.put(KEY_PROFILE, it) }
            bindingsJson.put(placementId, obj)
        }
        val pendingJson = JSONArray()
        for (id in pending) pendingJson.put(id)
        val root = JSONObject().put(KEY_BINDINGS, bindingsJson).put(KEY_PENDING, pendingJson)
        Versioned.writeFile(file, VERSION, root)
    }

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "android-widgets.json"
        private const val KEY_BINDINGS = "bindings"
        private const val KEY_PENDING = "pending"
        private const val KEY_ID = "appWidgetId"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_PROFILE = "profile"

        fun file(context: Context): File = File(context.noBackupFilesDir, FILE_NAME)
    }
}
