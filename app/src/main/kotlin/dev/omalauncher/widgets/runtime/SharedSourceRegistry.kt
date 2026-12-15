package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

interface SharedServices {
    fun androidBatch(
        name: String,
        arg: Value?,
        batchId: Long,
    ): Value

    suspend fun httpSource(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        pin: String? = null,
        shareable: Boolean = true,
        secretHosts: Set<String> = emptySet(),
        permissionScope: String = "",
        allowUrl: (String) -> Boolean = { true },
    ): ShellResult
}

class SharedSourceStats {
    data class Snapshot(
        val requestsMade: Long,
        val duplicatesAvoided: Long,
        val deliveries: Long,
        val sharedBytes: Long,
    )

    private val requests = AtomicLong()
    private val duplicates = AtomicLong()
    private val delivered = AtomicLong()
    private val bytes = AtomicLong()

    fun recordRequestStarted() {
        requests.incrementAndGet()
    }

    fun recordRequestBytes(responseBytes: Int) {
        if (responseBytes > 0) bytes.addAndGet(responseBytes.toLong())
    }

    fun recordRequest(responseBytes: Int = 0) {
        requests.incrementAndGet()
        if (responseBytes > 0) bytes.addAndGet(responseBytes.toLong())
    }

    fun recordDuplicateAvoided() {
        duplicates.incrementAndGet()
    }

    fun recordDelivery() {
        delivered.incrementAndGet()
    }

    fun snapshot(): Snapshot =
        Snapshot(
            requestsMade = requests.get(),
            duplicatesAvoided = duplicates.get(),
            deliveries = delivered.get(),
            sharedBytes = bytes.get(),
        )
}

class PolledBatchCache(
    private val stats: SharedSourceStats = SharedSourceStats(),
    private val maxEntries: Int = MAX_ENTRIES,
) {
    private data class Key(
        val name: String,
        val arg: Value?,
        val permissionScope: String,
    )

    private val lock = Any()
    private var currentBatch = 0L
    private val entries = HashMap<Key, Value>()

    fun getOrSample(
        batchId: Long,
        name: String,
        arg: Value?,
        permissionScope: String = "",
        sample: () -> Value,
    ): Value {
        if (batchId <= 0L || name !in SHAREABLE_ANDROID) {
            val value = sample()
            stats.recordRequest()
            stats.recordDelivery()
            return value
        }
        val key = Key(name, arg, permissionScope)
        val cached =
            synchronized(lock) {
                when {
                    batchId < currentBatch -> null
                    batchId > currentBatch -> {
                        currentBatch = batchId
                        entries.clear()
                        null
                    }
                    else -> entries[key]
                }
            }
        if (cached != null) {
            stats.recordDuplicateAvoided()
            stats.recordDelivery()
            return cached
        }
        val value = sample()
        stats.recordRequest()
        stats.recordDelivery()
        synchronized(lock) {
            if (batchId == currentBatch && entries.size < maxEntries) {
                entries[key] = value
            }
        }
        return value
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    companion object {
        private const val MAX_ENTRIES = 16
        val SHAREABLE_ANDROID = setOf("device", "system", "network", "power")
    }
}

object SourceSharingPolicy {
    private val SENSITIVE_HEADERS =
        setOf(
            "authorization",
            "proxy-authorization",
            "cookie",
            "set-cookie",
            "x-api-key",
            "api-key",
            "apikey",
            "x-auth-token",
            "x-access-token",
            "x-session-id",
            "x-csrf-token",
            "x-xsrf-token",
        )

    private val SENSITIVE_TOKENS =
        listOf(
            "auth",
            "token",
            "secret",
            "key",
            "cookie",
            "session",
            "credential",
            "password",
        )

    private val SENSITIVE_QUERY_PARAMS =
        setOf(
            "token",
            "access_token",
            "refresh_token",
            "api_key",
            "apikey",
            "key",
            "secret",
            "password",
            "passwd",
            "pwd",
            "auth",
            "authorization",
            "session",
            "session_id",
            "sid",
            "cookie",
            "sig",
            "signature",
            "credential",
            "credentials",
        )

    fun isEligibleHttpSource(
        url: String,
        headers: Map<String, String>,
        method: String = "GET",
        body: ByteArray? = null,
        pin: String? = null,
        secretHosts: Set<String> = emptySet(),
    ): Boolean {
        if (body != null || !method.equals("GET", ignoreCase = true)) return false
        val uri = parsePublicHttpUri(url) ?: return false
        val host = uri.host?.removeSurrounding("[", "]")?.lowercase() ?: return false
        if (host in secretHosts) return false
        if (hasSensitiveQuery(uri.rawQuery)) return false
        if (hasSensitiveHeaders(headers)) return false
        if (pin != null && !uri.scheme.equals("https", ignoreCase = true)) return false
        return true
    }

    fun isEligibleRedirect(
        fromUrl: String,
        toUrl: String,
        pin: String?,
    ): Boolean {
        if (pin != null) return false
        val from = parsePublicHttpUri(fromUrl) ?: return false
        val to = parsePublicHttpUri(toUrl) ?: return false
        if (from.scheme.equals("https", ignoreCase = true) && !to.scheme.equals("https", ignoreCase = true)) return false
        return !hasSensitiveQuery(to.rawQuery)
    }

    private fun parsePublicHttpUri(url: String): URI? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (!uri.rawUserInfo.isNullOrEmpty()) return null
        val host = uri.host?.removeSurrounding("[", "]")?.lowercase() ?: return null
        if (host.isEmpty() || isPrivateHost(host)) return null
        return uri
    }

    private fun isPrivateHost(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan")) {
            return true
        }
        if (isIpLiteral(host)) {
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return true
            if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) {
                return true
            }
            if (addr is Inet6Address && (addr.address[0].toInt() and 0xfe) == 0xfc) return true
        }
        return false
    }

    private fun isIpLiteral(host: String): Boolean {
        if (':' in host) return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it in '0'..'9' } }
    }

    private fun hasSensitiveQuery(rawQuery: String?): Boolean {
        if (rawQuery.isNullOrEmpty()) return false
        for (pair in rawQuery.split('&')) {
            val name = pair.substringBefore('=').lowercase()
            if (name in SENSITIVE_QUERY_PARAMS) return true
        }
        return false
    }

    private fun hasSensitiveHeaders(headers: Map<String, String>): Boolean {
        for (rawName in headers.keys) {
            val lower = rawName.trim().lowercase()
            if (lower in SENSITIVE_HEADERS) return true
            if (SENSITIVE_TOKENS.any { it in lower }) return true
        }
        return false
    }
}

data class SharedHttpKey(
    val url: String,
    val headers: List<Pair<String, String>>,
    val pin: String?,
    val timeoutSeconds: Int,
    val providerScope: String,
    val profileId: Long,
    val permissionScope: String,
    val networkGeneration: Long,
) {
    override fun toString(): String = "SharedHttpKey(redacted)"

    companion object {
        fun of(
            url: String,
            headers: Map<String, String>,
            pin: String?,
            timeoutSeconds: Int,
            providerScope: String,
            profileId: Long,
            permissionScope: String,
            networkGeneration: Long,
        ): SharedHttpKey =
            SharedHttpKey(
                url = url,
                headers = headers.entries.map { it.key.trim() to it.value }.sortedWith(compareBy({ it.first.lowercase() }, { it.first }, { it.second })),
                pin = pin,
                timeoutSeconds = timeoutSeconds,
                providerScope = providerScope,
                profileId = profileId,
                permissionScope = permissionScope,
                networkGeneration = networkGeneration,
            )
    }
}

data class SharedHttpResult(
    val result: ShellResult,
    val visitedUrls: List<String>,
    val bytes: Int,
)

class SharedSourceRegistry(
    private val scope: CoroutineScope,
    private val stats: SharedSourceStats = SharedSourceStats(),
    private val maxEntries: Int = MAX_ENTRIES,
    private val context: CoroutineContext = EmptyCoroutineContext,
) {
    private class Entry(
        val key: SharedHttpKey,
        val work: Deferred<SharedHttpResult>,
    ) {
        var holders = 0
    }

    private val lock = Any()
    private val entries = HashMap<SharedHttpKey, Entry>()

    fun activeCount(): Int = synchronized(lock) { entries.size }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    fun invalidateNetwork(generation: Long) {
        synchronized(lock) {
            entries.entries.removeAll { it.key.networkGeneration != generation }
        }
    }

    suspend fun run(
        key: SharedHttpKey,
        allowUrl: (String) -> Boolean,
        checkEligibility: () -> ShellResult? = { null },
        onSharedDelivery: (Int) -> Unit = {},
        fetch: suspend (recordHop: (String) -> Unit) -> ShellResult,
    ): ShellResult {
        if (!allowUrl(key.url)) return ShellResult("", "permission denied for ${key.url}", -1)
        checkEligibility()?.let { return it }
        var joined = false
        val entry: Entry? =
            synchronized(lock) {
                val existing = entries[key]?.takeIf { it.work.isActive }
                if (existing != null) {
                    joined = true
                    existing.holders++
                    existing
                } else if (entries.size >= maxEntries) {
                    null
                } else {
                    val created =
                        Entry(
                            key,
                            scope.async(context) {
                                val hops = ArrayList<String>(2)
                                hops += key.url
                                stats.recordRequestStarted()
                                val r = fetch { hop -> if (hops.lastOrNull() != hop) hops += hop }
                                val byteCount = r.out.toByteArray(Charsets.UTF_8).size
                                stats.recordRequestBytes(byteCount)
                                SharedHttpResult(r, hops, byteCount)
                            },
                        )
                    created.work.invokeOnCompletion {
                        synchronized(lock) {
                            if (entries[key] === created) entries.remove(key)
                        }
                    }
                    created.holders++
                    entries[key] = created
                    created
                }
            }
        if (entry == null) {
            stats.recordRequestStarted()
            val r = fetch {}
            stats.recordRequestBytes(r.out.toByteArray(Charsets.UTF_8).size)
            stats.recordDelivery()
            return r
        }
        if (joined) stats.recordDuplicateAvoided()
        return try {
            val res = entry.work.await()
            val denied = res.visitedUrls.firstOrNull { !allowUrl(it) }
            if (denied != null) {
                ShellResult("", "permission denied for $denied", -1)
            } else {
                stats.recordDelivery()
                if (joined) onSharedDelivery(res.bytes)
                res.result
            }
        } finally {
            val cancelWork =
                synchronized(lock) {
                    entry.holders--
                    val done = !entry.work.isActive
                    val abandoned = entry.holders == 0 && entry.work.isActive
                    if ((done || abandoned) && entries[key] === entry) entries.remove(key)
                    abandoned
                }
            if (cancelWork) entry.work.cancel()
        }
    }

    companion object {
        const val MAX_ENTRIES = 64
    }
}
