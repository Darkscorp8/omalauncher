package dev.omalauncher.recovery

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SourceRevisions(
    val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Revision(
        val digest: String,
        val compiler: String,
        val at: Long,
        val draft: Boolean,
    )

    sealed interface Restore {
        data class Done(
            val replaced: String,
        ) : Restore

        data object Changed : Restore

        data object Unavailable : Restore
    }

    @Synchronized
    fun record(
        name: String,
        bytes: ByteArray,
        compiler: String,
    ) = store(name, bytes, compiler, draft = false)

    @Synchronized
    fun list(name: String): List<Revision> = entries(name)

    @Synchronized
    fun latestUsable(name: String): Revision? = entries(name).lastOrNull { !it.draft }

    @Synchronized
    fun read(
        name: String,
        revision: Revision,
    ): ByteArray? = content(name, revision.digest).takeIf { it.isFile }?.readBytes()?.takeIf { sha256Hex(it) == revision.digest }

    @Synchronized
    fun restore(
        key: String,
        file: File,
        revision: Revision,
        seen: String,
        compiler: String,
    ): Restore {
        val current = runCatching { file.readBytes() }.getOrNull() ?: return Restore.Unavailable
        val digest = sha256Hex(current)
        if (digest != seen) return Restore.Changed
        val wanted = read(key, revision) ?: return Restore.Unavailable
        if (digest != revision.digest) store(key, current, compiler, draft = true)
        AtomicFiles.write(file, wanted)
        return Restore.Done(digest)
    }

    @Synchronized
    fun revalidate() {
        dir.listFiles().orEmpty().filter { it.isDirectory }.forEach { revalidate(it.name) }
    }

    private fun revalidate(name: String) {
        val all = entries(name)
        val valid = all.filter { read(name, it) != null }
        if (valid.size != all.size) {
            save(name, valid)
            all.filter { r -> valid.none { it.digest == r.digest } }.forEach { content(name, it.digest).delete() }
        }
    }

    private fun store(
        name: String,
        bytes: ByteArray,
        compiler: String,
        draft: Boolean,
    ) {
        val digest = sha256Hex(bytes)
        val current = entries(name)
        val existing = current.firstOrNull { it.digest == digest }
        if (existing != null && (draft || (!existing.draft && existing == current.last()))) return
        val file = content(name, digest)
        if (!file.isFile || sha256Hex(file.readBytes()) != digest) AtomicFiles.write(file, bytes)
        val next = current.filter { it.digest != digest } + Revision(digest, compiler, clock(), draft)
        val kept = next.takeLast(KEEP)
        save(name, kept)
        next.filter { r -> kept.none { it.digest == r.digest } }.forEach { content(name, it.digest).delete() }
    }

    private fun entries(name: String): List<Revision> {
        val index = index(name)
        if (!index.isFile) return emptyList()
        val array = Versioned.read(runCatching { index.readText() }.getOrNull(), VERSION) as? JSONArray ?: return emptyList()
        return array.mapObjects { o -> Revision(o.getString("digest"), o.optString("compiler"), o.getLong("at"), o.getBoolean("draft")) }
    }

    private fun save(
        name: String,
        revisions: List<Revision>,
    ) {
        val array =
            JSONArray(
                revisions.map { r ->
                    JSONObject().put("digest", r.digest).put("compiler", r.compiler).put("at", r.at).put("draft", r.draft)
                },
            )
        Versioned.writeFile(index(name), VERSION, array)
    }

    private fun index(name: String) = File(File(dir, name), INDEX)

    private fun content(
        name: String,
        digest: String,
    ) = File(File(dir, name), "$digest.owl")

    companion object {
        const val VERSION = 1
        const val KEEP = 10
        private const val INDEX = "index.json"
    }
}
