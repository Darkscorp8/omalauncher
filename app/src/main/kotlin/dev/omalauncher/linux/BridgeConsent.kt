package dev.omalauncher.linux

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

enum class ConsentDecision(
    val wire: String,
) {
    ALLOW("allow"),
    DENY("deny"),
    TIMEOUT("timeout"),
}

data class ConsentGrant(
    val id: String,
    val principal: String,
    val operation: String,
    val scope: String,
    val generation: Int,
    val expiresAtMs: Long? = null,
)

data class ConsentAuditEntry(
    val timeMs: Long,
    val principal: String,
    val operation: String,
    val scope: String,
    val decision: ConsentDecision,
    val reason: String,
)

class BridgeConsent(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val promptTimeoutMs: Long = 30_000L,
    private val maxAudit: Int = 200,
) {
    private val grantsFile = File(filesDir, GRANTS_FILE)
    private val auditFile = File(filesDir, AUDIT_FILE)
    private val lock = Any()
    private val grantsList = ArrayList<ConsentGrant>()
    private val auditList = ArrayList<ConsentAuditEntry>()
    private val pendingPrompts = HashMap<String, CompletableDeferred<Boolean>>()
    private var generation = 1

    private val _grants = MutableStateFlow<List<ConsentGrant>>(emptyList())
    val grants: StateFlow<List<ConsentGrant>> = _grants.asStateFlow()

    private val _audit = MutableStateFlow<List<ConsentAuditEntry>>(emptyList())
    val audit: StateFlow<List<ConsentAuditEntry>> = _audit.asStateFlow()

    fun load() {
        val gData = Versioned.readFile(grantsFile, GRANTS_VERSION)
        val aData = Versioned.readFile(auditFile, AUDIT_VERSION)
        synchronized(lock) {
            grantsList.clear()
            if (gData != null) {
                generation = gData.optInt("generation", 1).coerceAtLeast(1)
                gData.optJSONArray("grants")?.mapObjects { o ->
                    ConsentGrant(
                        id = o.getString("id"),
                        principal = o.getString("principal"),
                        operation = o.getString("operation"),
                        scope = o.optString("scope", "*"),
                        generation = o.optInt("generation", generation),
                        expiresAtMs = if (o.has("expiresAtMs") && !o.isNull("expiresAtMs")) o.getLong("expiresAtMs") else null,
                    )
                }?.let(grantsList::addAll)
            }
            auditList.clear()
            if (aData != null) {
                aData.optJSONArray("entries")?.mapObjects { o ->
                    val dec = ConsentDecision.entries.firstOrNull { it.wire == o.optString("decision") } ?: ConsentDecision.DENY
                    ConsentAuditEntry(
                        timeMs = o.getLong("timeMs"),
                        principal = o.getString("principal"),
                        operation = o.getString("operation"),
                        scope = o.optString("scope", "*"),
                        decision = dec,
                        reason = o.optString("reason", ""),
                    )
                }?.let(auditList::addAll)
            }
            _grants.value = grantsList.toList()
            _audit.value = auditList.toList()
        }
    }

    fun grant(
        principal: String,
        operation: String,
        scope: String = "*",
        ttlMs: Long? = null,
    ): ConsentGrant {
        val now = clock()
        val item =
            synchronized(lock) {
                val id = "${principal}:${operation}:${scope}:$now"
                val g =
                    ConsentGrant(
                        id = id,
                        principal = principal,
                        operation = operation,
                        scope = scope,
                        generation = generation,
                        expiresAtMs = ttlMs?.let { now + it },
                    )
                grantsList.removeAll { it.principal == principal && it.operation == operation && it.scope == scope }
                grantsList.add(g)
                saveGrantsLocked()
                _grants.value = grantsList.toList()
                g
            }
        return item
    }

    fun revoke(id: String) {
        synchronized(lock) {
            grantsList.removeAll { it.id == id }
            pendingPrompts.values.forEach { it.complete(false) }
            pendingPrompts.clear()
            saveGrantsLocked()
            _grants.value = grantsList.toList()
        }
    }

    fun revokeAll() {
        synchronized(lock) {
            generation++
            grantsList.clear()
            pendingPrompts.values.forEach { it.complete(false) }
            pendingPrompts.clear()
            saveGrantsLocked()
            _grants.value = emptyList()
        }
    }

    fun resolvePending(
        promptId: String,
        allowed: Boolean,
    ) {
        synchronized(lock) { pendingPrompts.remove(promptId) }?.complete(allowed)
    }

    suspend fun authorize(
        principal: String,
        operation: String,
        scope: String = "*",
        interactiveLegacy: Boolean = false,
        onPrompt: ((promptId: String) -> Unit)? = null,
    ): ConsentDecision {
        val now = clock()
        val existing =
            synchronized(lock) {
                grantsList.removeAll { it.expiresAtMs != null && it.expiresAtMs <= now }
                grantsList.firstOrNull {
                    it.principal == principal &&
                        it.operation == operation &&
                        (it.scope == "*" || it.scope == scope) &&
                        it.generation == generation
                }
            }
        if (existing != null) {
            record(principal, operation, scope, ConsentDecision.ALLOW, "grant")
            return ConsentDecision.ALLOW
        }
        if (interactiveLegacy) {
            record(principal, operation, scope, ConsentDecision.ALLOW, "legacy")
            return ConsentDecision.ALLOW
        }
        if (onPrompt == null) {
            record(principal, operation, scope, ConsentDecision.DENY, "no-grant")
            return ConsentDecision.DENY
        }
        val promptId = "${principal}:${operation}:$now:${pendingPrompts.size}"
        val deferred = CompletableDeferred<Boolean>()
        synchronized(lock) { pendingPrompts[promptId] = deferred }
        onPrompt(promptId)
        val answered = withTimeoutOrNull(promptTimeoutMs) { deferred.await() }
        synchronized(lock) { pendingPrompts.remove(promptId) }
        return when (answered) {
            true -> {
                grant(principal, operation, scope)
                record(principal, operation, scope, ConsentDecision.ALLOW, "approved")
                ConsentDecision.ALLOW
            }
            false -> {
                record(principal, operation, scope, ConsentDecision.DENY, "denied")
                ConsentDecision.DENY
            }
            null -> {
                record(principal, operation, scope, ConsentDecision.TIMEOUT, "timeout")
                ConsentDecision.TIMEOUT
            }
        }
    }

    fun recordExternalDecision(
        operation: String,
        decision: String,
        reason: String,
    ) {
        val mapped = ConsentDecision.entries.firstOrNull { it.wire == decision } ?: ConsentDecision.DENY
        record("launcher", operation, "jobs", mapped, reason)
    }

    private fun record(
        principal: String,
        operation: String,
        scope: String,
        decision: ConsentDecision,
        reason: String,
    ) {
        val entry = ConsentAuditEntry(clock(), principal, operation, scope, decision, reason)
        synchronized(lock) {
            auditList.add(0, entry)
            while (auditList.size > maxAudit) auditList.removeAt(auditList.lastIndex)
            saveAuditLocked()
            _audit.value = auditList.toList()
        }
    }

    private fun saveGrantsLocked() {
        val arr = JSONArray()
        grantsList.forEach { g ->
            arr.put(
                JSONObject()
                    .put("id", g.id)
                    .put("principal", g.principal)
                    .put("operation", g.operation)
                    .put("scope", g.scope)
                    .put("generation", g.generation)
                    .apply { g.expiresAtMs?.let { put("expiresAtMs", it) } },
            )
        }
        val root = JSONObject().put("generation", generation).put("grants", arr)
        runCatching { Versioned.writeFile(grantsFile, GRANTS_VERSION, root) }
    }

    private fun saveAuditLocked() {
        val arr = JSONArray()
        auditList.forEach { e ->
            arr.put(
                JSONObject()
                    .put("timeMs", e.timeMs)
                    .put("principal", e.principal)
                    .put("operation", e.operation)
                    .put("scope", e.scope)
                    .put("decision", e.decision.wire)
                    .put("reason", e.reason),
            )
        }
        val root = JSONObject().put("entries", arr)
        runCatching { Versioned.writeFile(auditFile, AUDIT_VERSION, root) }
    }

    companion object {
        const val GRANTS_FILE = "bridge-grants.json"
        const val AUDIT_FILE = "bridge-audit.json"
        const val GUEST_PRINCIPAL = "guest:shared"
        private const val GRANTS_VERSION = 1
        private const val AUDIT_VERSION = 1
    }
}

class AutomationTokens(
    filesDir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(filesDir, FILE_NAME)
    private val lock = Any()
    private val random = SecureRandom()
    private val seenNonces = LinkedHashSet<String>()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _tokenCount = MutableStateFlow(0)
    val tokenCount: StateFlow<Int> = _tokenCount.asStateFlow()

    private val hashes = HashSet<String>()

    fun load() {
        val data = Versioned.readFile(file, VERSION) ?: return
        synchronized(lock) {
            _enabled.value = data.optBoolean("enabled", false)
            hashes.clear()
            val arr = data.optJSONArray("hashes")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotEmpty() }?.let(hashes::add)
                }
            }
            _tokenCount.value = hashes.size
        }
    }

    fun setEnabled(on: Boolean) {
        synchronized(lock) {
            _enabled.value = on
            saveLocked()
        }
    }

    fun createToken(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        val raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val digest = sha256(raw)
        synchronized(lock) {
            hashes.add(digest)
            _tokenCount.value = hashes.size
            saveLocked()
        }
        return raw
    }

    fun revokeAll() {
        synchronized(lock) {
            hashes.clear()
            seenNonces.clear()
            _tokenCount.value = 0
            saveLocked()
        }
    }

    fun validate(
        rawToken: String?,
        nonce: String?,
    ): Boolean {
        if (rawToken.isNullOrBlank()) return false
        val digest = sha256(rawToken)
        synchronized(lock) {
            if (!_enabled.value) return false
            if (digest !in hashes) return false
            if (!nonce.isNullOrBlank()) {
                if (!seenNonces.add(nonce)) return false
                while (seenNonces.size > 256) {
                    val first = seenNonces.firstOrNull() ?: break
                    seenNonces.remove(first)
                }
            }
            return true
        }
    }

    private fun saveLocked() {
        val root =
            JSONObject()
                .put("enabled", _enabled.value)
                .put("hashes", JSONArray(hashes.toList()))
                .put("updatedAt", clock())
        runCatching { Versioned.writeFile(file, VERSION, root) }
    }

    private fun sha256(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val FILE_NAME = "automation.json"
        private const val VERSION = 1
    }
}
