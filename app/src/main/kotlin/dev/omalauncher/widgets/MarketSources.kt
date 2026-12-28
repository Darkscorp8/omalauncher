package dev.omalauncher.widgets

import androidx.annotation.WorkerThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale

data class MarketSource(
    val at: String,
    val key: String? = null,
    val on: Boolean = true,
    val seen: Map<String, String> = emptyMap(),
) {
    val named get() = at.takeIf { it != STORE }

    val host get() = runCatching { URL(at).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: at

    val fingerprint get() = key?.let { sha256Hex(it.toByteArray()).take(16) }

    companion object {
        val STORE = Market.BASE.trimEnd('/')
    }
}

class MarketSources(
    private val file: File,
) {
    var list by mutableStateOf(listOf(MarketSource(MarketSource.STORE)))
        private set

    private var loaded = false

    @WorkerThread
    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        val data = Versioned.readFile(file, VERSION) ?: return
        list =
            data.optJSONArray("sources")?.mapObjects { o ->
                val seen = o.optJSONObject("seen")
                MarketSource(
                    at = o.getString("at"),
                    key = o.optString("key").ifEmpty { null },
                    on = o.optBoolean("on", true),
                    seen = seen?.keys()?.asSequence()?.associateWith { seen.getString(it) }.orEmpty(),
                )
            } ?: list
    }

    @WorkerThread
    @Synchronized
    fun add(source: MarketSource) = keep(if (list.any { it.at == source.at }) list.map { if (it.at == source.at) source else it } else list + source)

    @WorkerThread
    @Synchronized
    fun remove(at: String) = keep(list.filter { it.at != at })

    @WorkerThread
    @Synchronized
    fun turn(
        at: String,
        on: Boolean,
    ) = keep(list.map { if (it.at == at) it.copy(on = on) else it })

    @WorkerThread
    @Synchronized
    fun move(
        at: String,
        by: Int,
    ) {
        val from = list.indexOfFirst { it.at == at }
        val to = from + by
        if (from < 0 || to !in list.indices) return
        keep(list.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun keep(sources: List<MarketSource>) {
        list = sources
        val data =
            JSONArray(
                sources.map { s ->
                    JSONObject()
                        .put("at", s.at)
                        .put("on", s.on)
                        .put("seen", JSONObject(s.seen as Map<*, *>))
                        .apply { s.key?.let { put("key", it) } }
                },
            )
        runCatching { Versioned.writeFile(file, VERSION, JSONObject().put("sources", data)) }
    }

    @WorkerThread
    fun entries(
        source: MarketSource,
        catalog: String,
        kind: String,
        locale: Locale,
        get: (String) -> ByteArray,
    ): List<CatalogEntry> {
        lateinit var read: Read
        val bytes = Market.fetchCatalog(catalog, locale) { path -> read(source, path, get).also { read = it }.bytes }
        read.generated?.let { seen(source.at, read.path, it) }
        return Catalog.parse(String(bytes), "${kind}s").map { it.from(source.at, source.named) }
    }

    @Synchronized
    private fun seen(
        at: String,
        path: String,
        generated: String,
    ) {
        val source = list.firstOrNull { it.at == at } ?: return
        if (source.seen[path] != generated) keep(list.map { if (it.at == at) it.copy(seen = it.seen + (path to generated)) else it })
    }

    @WorkerThread
    fun probe(
        address: String,
        named: String?,
        get: (String) -> ByteArray,
    ): MarketSource {
        val at = address.trim().trimEnd('/')
        if (!at.startsWith("https://") && !at.startsWith("http://")) throw IOException("$at is no web address")
        var key = named
        var found = 0
        for (path in LISTS) {
            val signed = present { get("$at/$path.sig") }?.let { signatureOf(it).first }
            if (signed != null && named != null && signed != named) throw IOException("$at is signed with another key than the link names")
            if (signed != null && key == null) key = signed
            val source = MarketSource(at, key)
            if (present { read(source, path, get) } != null) found++
        }
        if (found == 0) throw IOException("$at has no index.json and no other list")
        return MarketSource(at, key)
    }

    private fun <T> present(read: () -> T): T? =
        try {
            read()
        } catch (e: IOException) {
            if (!Market.isNotFound(e)) throw e
            null
        }

    private class Read(
        val path: String,
        val bytes: ByteArray,
        val generated: String?,
    )

    private fun read(
        source: MarketSource,
        path: String,
        get: (String) -> ByteArray,
    ): Read {
        val bytes = get("${source.at}/$path")
        val key = source.key ?: return Read(path, bytes, null)
        val (theirs, signature) =
            signatureOf(
                present { get("${source.at}/$path.sig") } ?: throw IOException("${source.at} signs its lists, and $path has no signature"),
            )
        if (theirs != key) throw IOException("the key of ${source.at} has changed: remove it and add it again if its owner says so")
        if (!verified(key, bytes, signature)) throw IOException("the signature of $path of ${source.at} does not fit")
        val generated = ((Json.parse(String(bytes)) as? Obj)?.fields?.get("generated") as? Str)?.v.orEmpty()
        val newest = source.seen[path]
        if (newest != null && generated < newest) throw IOException("$path of ${source.at} is older than one seen before")
        return Read(path, bytes, generated)
    }

    companion object {
        private const val VERSION = 1

        private val LISTS = listOf("index.json", "faces.json", "apps.json", "panels.json", "wallpapers.json")

        fun signatureOf(text: ByteArray): Pair<String, ByteArray> {
            val lines = String(text).split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (lines.size < 2) throw IOException("the signature file has no key and signature")
            return lines[0] to runCatching { Base64.getDecoder().decode(lines[1]) }.getOrElse { throw IOException("the signature is not base64") }
        }

        fun verified(
            key: String,
            message: ByteArray,
            signature: ByteArray,
        ): Boolean =
            runCatching {
                val public = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key)))
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(public)
                    update(message)
                    verify(signature)
                }
            }.getOrDefault(false)
    }
}
