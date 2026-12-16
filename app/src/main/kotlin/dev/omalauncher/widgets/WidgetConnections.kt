package dev.omalauncher.widgets

import android.util.Log
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class WidgetConnections(
    private val store: File,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) {
    data class Connection(
        val id: String,
        val sourceId: String,
        val sourcePort: String,
        val targetId: String,
        val targetPort: String,
        val enabled: Boolean = true,
        val disabledReason: String? = null,
    )

    private val records = mutableListOf<Connection>()
    private var loaded = false
    private var loadedGeneration = -1L
    private val changesFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 32)
    val changes: SharedFlow<Unit> = changesFlow.asSharedFlow()

    init {
        registerLive(store, this)
    }

    @Synchronized
    fun all(): List<Connection> {
        load()
        return records.toList()
    }

    @Synchronized
    fun forWidget(id: String): List<Connection> {
        load()
        return records.filter { it.sourceId == id || it.targetId == id }
    }

    @Synchronized
    fun outgoing(
        sourceId: String,
        sourcePort: String,
    ): List<Connection> {
        load()
        return records.filter { it.sourceId == sourceId && it.sourcePort == sourcePort }
    }

    @Synchronized
    fun connect(
        sourceId: String,
        sourcePort: String,
        targetId: String,
        targetPort: String,
    ): Connection {
        load()
        val existing =
            records.indexOfFirst {
                it.sourceId == sourceId && it.sourcePort == sourcePort && it.targetId == targetId && it.targetPort == targetPort
            }
        if (existing >= 0) {
            val updated = records[existing].copy(enabled = true, disabledReason = null)
            records[existing] = updated
            save()
            changesFlow.tryEmit(Unit)
            return updated
        }
        val created = Connection(newId(), sourceId, sourcePort, targetId, targetPort, enabled = true, disabledReason = null)
        records += created
        save()
        changesFlow.tryEmit(Unit)
        return created
    }

    @Synchronized
    fun disconnect(id: String): Boolean {
        load()
        val removed = records.removeAll { it.id == id }
        if (removed) {
            save()
            changesFlow.tryEmit(Unit)
        }
        return removed
    }

    @Synchronized
    fun setEnabled(
        id: String,
        enabled: Boolean,
        reason: String? = null,
    ): Boolean {
        load()
        val i = records.indexOfFirst { it.id == id }
        if (i < 0) return false
        records[i] = records[i].copy(enabled = enabled, disabledReason = if (enabled) null else reason)
        save()
        changesFlow.tryEmit(Unit)
        return true
    }

    @Synchronized
    fun reauthorize(id: String): Boolean = setEnabled(id, enabled = true, reason = null)

    @Synchronized
    fun forgetWidget(id: String): Int {
        load()
        val before = records.size
        records.removeAll { it.sourceId == id || it.targetId == id }
        val removed = before - records.size
        if (removed > 0) {
            save()
            changesFlow.tryEmit(Unit)
        }
        return removed
    }

    fun reloadFromRestore() {
        synchronized(this) {
            loaded = false
            load()
        }
        changesFlow.tryEmit(Unit)
    }

    private fun load() {
        val gen = generationFor(store).get()
        if (loaded && loadedGeneration == gen) return
        loaded = true
        loadedGeneration = gen
        records.clear()
        if (!store.exists()) return
        val data =
            try {
                Versioned.read(store.readText(), CURRENT_VERSION) { from, d ->
                    when (from) {
                        else -> d
                    }
                }
            } catch (e: Exception) {
                Log.w("WidgetConnections", "ignoring damaged connections store", e)
                null
            } ?: return
        val items = (data as? JSONObject)?.optJSONArray("connections") ?: return
        records +=
            items.mapObjects { obj ->
                val id = obj.optString("id").takeIf { it.isNotEmpty() } ?: return@mapObjects null
                val sourceId = obj.optString("sourceId").takeIf { it.isNotEmpty() } ?: return@mapObjects null
                val sourcePort = obj.optString("sourcePort").takeIf { it.isNotEmpty() } ?: return@mapObjects null
                val targetId = obj.optString("targetId").takeIf { it.isNotEmpty() } ?: return@mapObjects null
                val targetPort = obj.optString("targetPort").takeIf { it.isNotEmpty() } ?: return@mapObjects null
                Connection(
                    id = id,
                    sourceId = sourceId,
                    sourcePort = sourcePort,
                    targetId = targetId,
                    targetPort = targetPort,
                    enabled = obj.optBoolean("enabled", true),
                    disabledReason = obj.optString("disabledReason").takeIf { it.isNotEmpty() },
                )
            }
    }

    private fun save() {
        val array = JSONArray()
        for (c in records) {
            array.put(
                JSONObject()
                    .put("id", c.id)
                    .put("sourceId", c.sourceId)
                    .put("sourcePort", c.sourcePort)
                    .put("targetId", c.targetId)
                    .put("targetPort", c.targetPort)
                    .put("enabled", c.enabled)
                    .apply { c.disabledReason?.let { put("disabledReason", it) } },
            )
        }
        val text = Versioned.write(CURRENT_VERSION, JSONObject().put("connections", array))
        store.parentFile?.mkdirs()
        AtomicFiles.write(store, text.toByteArray())
    }

    companion object {
        const val FILE_NAME = "widget-connections.json"
        const val CURRENT_VERSION = 1
        const val REASON_RESTORED = "restored"
        const val REASON_USER = "disabled"

        private val generations = ConcurrentHashMap<String, AtomicLong>()
        private val liveInstances = ConcurrentHashMap<String, MutableList<WeakReference<WidgetConnections>>>()

        private fun keyFor(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

        private fun generationFor(file: File): AtomicLong = generations.computeIfAbsent(keyFor(file)) { AtomicLong(0L) }

        private fun registerLive(
            file: File,
            instance: WidgetConnections,
        ) {
            val list = liveInstances.computeIfAbsent(keyFor(file)) { mutableListOf() }
            synchronized(list) {
                list.removeAll { it.get() == null }
                list += WeakReference(instance)
            }
        }

        fun disableOnRestore(filesDir: File) {
            val file = File(filesDir, FILE_NAME)
            if (file.exists()) {
                val store = WidgetConnections(file)
                for (c in store.all()) {
                    store.setEnabled(c.id, enabled = false, reason = REASON_RESTORED)
                }
            }
            generationFor(file).incrementAndGet()
            val list = liveInstances[keyFor(file)] ?: return
            val active = synchronized(list) {
                list.removeAll { it.get() == null }
                list.mapNotNull { it.get() }
            }
            for (instance in active) {
                instance.reloadFromRestore()
            }
        }
    }
}
