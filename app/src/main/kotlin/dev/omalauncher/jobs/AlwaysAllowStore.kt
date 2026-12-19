package dev.omalauncher.jobs

import android.util.Log
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.upgrade.strings
import dev.omalauncher.voice.Steps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AlwaysAllowStore(
    private val file: File,
) {
    private val lock = Any()
    private val scopes: MutableMap<Scope, MutableSet<String>> = read(file)

    private val _grants = MutableStateFlow(grantsOf(null, null))
    val grants: StateFlow<List<AlwaysGrant>> = _grants.asStateFlow()

    fun allow(
        agent: String,
        project: String,
        key: String,
    ) {
        synchronized(lock) {
            if (scopes.getOrPut(Scope(agent, project)) { LinkedHashSet() }.add(key)) changed()
        }
    }

    fun covers(
        agent: String,
        project: String,
        key: String,
    ): Boolean = synchronized(lock) { Steps.covered(key, scopes[Scope(agent, project)].orEmpty()) }

    fun list(
        agent: String? = null,
        project: String? = null,
    ): List<AlwaysGrant> = synchronized(lock) { grantsOf(agent, project) }

    private fun grantsOf(
        agent: String?,
        project: String?,
    ): List<AlwaysGrant> =
        scopes
            .filterKeys { it.matches(agent, project) }
            .entries
            .flatMap { (scope, keys) -> keys.map { AlwaysGrant(scope.agent, scope.project, it) } }

    fun revoke(
        agent: String,
        project: String,
        key: String,
    ) {
        synchronized(lock) {
            val scope = Scope(agent, project)
            val keys = scopes[scope] ?: return
            if (!keys.remove(key)) return
            if (keys.isEmpty()) scopes.remove(scope)
            changed()
        }
    }

    fun revokeAll(
        agent: String? = null,
        project: String? = null,
    ) {
        synchronized(lock) {
            if (scopes.keys.removeAll { it.matches(agent, project) }) changed()
        }
    }

    private fun changed() {
        save()
        _grants.value = grantsOf(null, null)
    }

    private fun save() {
        val entries = JSONArray()
        for ((scope, keys) in scopes) {
            entries.put(
                JSONObject()
                    .put("agent", scope.agent)
                    .put("project", scope.project)
                    .put("keys", JSONArray(keys.toList())),
            )
        }
        runCatching { Versioned.writeFile(file, VERSION, JSONObject().put("scopes", entries)) }
            .onFailure { Log.w(TAG, "always-allow grants not saved", it) }
    }

    private data class Scope(
        val agent: String,
        val project: String,
    ) {
        fun matches(
            agent: String?,
            project: String?,
        ): Boolean = (agent == null || this.agent == agent) && (project == null || this.project == project)
    }

    companion object {
        const val FILE_NAME = "always-allow.json"
        const val NO_PROJECT = ""
        internal const val VERSION = 1
        private const val TAG = "always-allow"

        private fun read(file: File): MutableMap<Scope, MutableSet<String>> {
            val scopes = HashMap<Scope, MutableSet<String>>()
            Versioned.readFile(file, VERSION)?.optJSONArray("scopes")?.mapObjects { o ->
                val keys = o.optJSONArray("keys")?.strings()?.filter { it.isNotEmpty() }.orEmpty()
                if (keys.isEmpty()) null else Scope(o.getString("agent"), o.getString("project")) to keys
            }?.forEach { (scope, keys) -> scopes.getOrPut(scope) { LinkedHashSet() }.addAll(keys) }
            return scopes
        }
    }
}

data class AlwaysGrant(
    val agent: String,
    val project: String,
    val key: String,
)
