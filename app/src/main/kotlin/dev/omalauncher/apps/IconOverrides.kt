package dev.omalauncher.apps

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.graphics.drawable.toDrawable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.SyncedFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class IconOverrides(
    private val context: Context,
    private val packs: IconPacks,
) {
    private val dir = LauncherData.iconsDir(context)
    private val images = File(dir, IMAGES)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile private var file = IconOverrideFile.EMPTY

    private var applied by mutableStateOf<Map<String, IconOverride>>(emptyMap())

    private var listed: Set<String>? = null

    private val unused = ConcurrentHashMap.newKeySet<String>()

    private val synced = SyncedFile(File(dir, IconOverrideFile.FILE), File(dir, ERRORS), "the icon overrides") { file.render() }

    var onChanged: (changed: Set<String>) -> Unit = {}

    val errors get() = synced.errors

    val readable get() = synced.readable

    @MainThread
    fun start() {
        dir.mkdirs()
        synced.open()?.let(::read)
        if (synced.readable) pruneImages()
        synced.onWritten = { deleteUnused() }
        synced.start { text ->
            val before = applied
            read(text)
            onChanged(changedKeys(before, applied))
        }
    }

    fun lookup(key: String): IconOverride? = applied[key]

    @WorkerThread
    fun drawableOf(
        key: String,
        densityDpi: Int,
    ): Drawable? {
        val override = applied[key] ?: return null
        val drawable =
            when (override) {
                is IconOverride.Image -> IconImages.decode(File(images, override.file))?.toDrawable(context.resources)
                is IconOverride.FromPack -> packs.get(override.pack)?.drawableNamed(override.drawable, densityDpi)
            }
        if (drawable == null) {
            val what =
                when (override) {
                    is IconOverride.Image -> "image ${override.file}"
                    is IconOverride.FromPack -> "drawable ${override.drawable} of ${override.pack}"
                }
            scope.launch { synced.report("icon override for $key: $what can't be read; the pack's or Android's icon is shown") }
        }
        return drawable
    }

    @MainThread
    fun listed(keys: Set<String>) {
        listed = keys
        publishProblems()
    }

    @MainThread
    fun set(
        key: String,
        override: IconOverride,
    ): Boolean {
        if (!synced.readable) return false
        commit(file.with(key, override), key)
        return true
    }

    @MainThread
    fun remove(key: String): Boolean {
        if (!synced.readable) return false
        commit(file.without(key), key)
        return true
    }

    @WorkerThread
    fun storeImage(bytes: ByteArray): String? {
        images.mkdirs()
        return IconImages.store(images, bytes)
    }

    @MainThread
    private fun commit(
        next: IconOverrideFile,
        key: String,
    ) {
        val before = applied
        unused += file.imageNames() - next.imageNames()
        file = next
        applied = next.applied
        synced.drop { problem -> problem.startsWith("icon override for $key:") }
        publishProblems()
        if (synced.exists) synced.save() else synced.create()
        onChanged(changedKeys(before, applied))
    }

    private fun read(text: String) {
        val parsed =
            try {
                IconOverrideFile.parse(text, ::hasImage)
            } catch (e: Toml.Error) {
                return unreadable("overrides.toml ${e.message}")
            } catch (e: IconOverrideFile.NewerVersion) {
                return unreadable("overrides.toml is from a newer launcher (version ${e.version})")
            } catch (e: IconOverrideFile.Unreadable) {
                return unreadable("overrides.toml ${e.message}")
            }
        synced.readable = true
        file = parsed
        applied = parsed.applied
        publishProblems()
    }

    private fun unreadable(problem: String) {
        synced.readable = false
        synced.setProblems(listOf("$problem; the icons it set stay as they were until it's fixed, and it is not saved over"))
    }

    private fun publishProblems() {
        if (!synced.readable) return
        synced.setProblems(file.problems + listed?.let { file.absent(it) }.orEmpty())
    }

    private fun pruneImages() {
        val referenced = file.imageNames()
        images.list()?.filter { IconImages.isStoredName(it) && it !in referenced }?.forEach { File(images, it).delete() }
    }

    private fun deleteUnused() {
        val referenced = file.imageNames()
        val gone = unused.filter { it !in referenced }
        unused.removeAll(gone.toSet())
        gone.forEach { File(images, it).delete() }
    }

    private fun hasImage(name: String) = File(images, name).isFile

    private fun changedKeys(
        before: Map<String, IconOverride>,
        after: Map<String, IconOverride>,
    ): Set<String> = (before.keys + after.keys).filterTo(HashSet()) { before[it] != after[it] }

    private companion object {
        const val ERRORS = "errors.txt"
        const val IMAGES = "images"
    }
}
