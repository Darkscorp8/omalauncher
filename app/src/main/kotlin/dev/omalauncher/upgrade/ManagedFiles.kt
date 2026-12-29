package dev.omalauncher.upgrade

import android.content.Context
import android.util.Log
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.lang.hex
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.WeakHashMap

enum class Policy {
    /** Launcher plumbing (shims, scripts): always rewritten to the current version. */
    Owned,

    /**
     * A default the user may edit or delete: updated only while it's unchanged
     * since we wrote it, never brought back once deleted. A file that was
     * already there before we first wrote it is the user's.
     */
    Seeded,
}

class Managed(
    val file: File,
    val policy: Policy,
    val executable: Boolean = false,
    val assetDigest: String? = null,
    internal val onContentDigest: ((String) -> Unit)? = null,
    val content: () -> ByteArray,
) {
    companion object {
        fun text(
            file: File,
            policy: Policy,
            executable: Boolean = false,
            content: () -> String,
        ) = Managed(file, policy, executable) { content().toByteArray() }

        fun asset(
            context: Context,
            path: String,
            file: File,
            policy: Policy,
            executable: Boolean = false,
            digest: String? = null,
        ): Managed {
            val assets = context.assets
            val known = digest ?: learnedAssetDigests.get(assets, path)
            return Managed(file, policy, executable, known, { learnedAssetDigests.remember(assets, path, it) }) {
                assets.open(path).use { it.readBytes() }
            }
        }

        private val learnedAssetDigests = ManagedAssetDigests()
    }
}

internal class ManagedAssetDigests {
    private val indexes = WeakHashMap<Any, MutableMap<String, String>>()

    @Synchronized
    fun get(assetManager: Any, path: String): String? = indexes[assetManager]?.get(path)

    @Synchronized
    fun remember(assetManager: Any, path: String, sha: String) {
        val index = indexes.getOrPut(assetManager) { HashMap() }
        if (path in index || index.size < MAX_PATHS) index[path] = sha
    }

    private companion object {
        const val MAX_PATHS = 2048
    }
}

/**
 * Keeps launcher-provided files in step with the installed APK. Every file
 * we write is recorded with its hash in a manifest, which tells an untouched
 * default (safe to update or remove) from one the user edited (left alone).
 * Files that drop out of the desired set are deleted if still untouched, so
 * nothing lingers from older versions.
 */
class ManagedFiles(
    /** Paths in the manifest are relative to this, so they survive a moved data dir. */
    private val base: File,
    private val manifest: File,
) {
    fun sync(desired: List<Managed>): Boolean {
        val recorded = load()
        val hashBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val next = HashMap<String, String>()
        var failed = false
        for (m in desired) {
            val key = key(m.file)
            val before = recorded[key]
            val current = hash(m.file, hashBuffer)
            val write =
                when (m.policy) {
                    Policy.Owned -> true
                    // Missing but recorded: the user deleted it.
                    Policy.Seeded -> if (current == null) before == null else current == before
                }
            if (!write) {
                // Edited or deleted defaults keep what we last wrote on record, so they stay the user's, removal included.
                before?.let { next[key] = it }
                continue
            }
            try {
                if (current != null && current == m.assetDigest) {
                    next[key] = current
                    continue
                }
                val bytes = m.content()
                val sha = sha256Hex(bytes)
                m.onContentDigest?.invoke(sha)
                if (current != sha) AtomicFiles.write(m.file, bytes, m.executable)
                next[key] = sha
            } catch (e: Exception) {
                // Keeps the old record: the next sync tries again, and nothing counts as removed.
                Log.w("managed", "can't write ${m.file}", e)
                failed = true
                before?.let { next[key] = it }
            }
        }
        if (failed) {
            save(recorded + next)
            return false
        }
        for ((key, sha) in recorded - next.keys) {
            val file = File(base, key)
            if (hash(file, hashBuffer) == sha && !file.delete() && file.exists()) {
                next[key] = sha
                failed = true
            }
        }
        if (next != recorded) save(next)
        return !failed
    }

    fun forgetAll() = manifest.delete()

    fun records(file: File) = key(file) in load()

    fun isUntouched(file: File) = load()[key(file)]?.let { it == hash(file) } == true

    private fun key(file: File) = file.relativeTo(base).invariantSeparatorsPath

    private fun load(): Map<String, String> {
        val json = Versioned.readFile(manifest, VERSION) ?: return emptyMap()
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun save(files: Map<String, String>) =
        Versioned.writeFile(manifest, VERSION, JSONObject(files as Map<*, *>))

    private companion object {
        const val VERSION = 1

        fun hash(file: File, buffer: ByteArray = ByteArray(DEFAULT_BUFFER_SIZE)): String? {
            if (!file.isFile) return null
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().hex()
        }
    }
}
