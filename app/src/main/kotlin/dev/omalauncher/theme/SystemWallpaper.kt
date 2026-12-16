package dev.omalauncher.theme

import android.app.WallpaperManager
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.graphics.decodeForScreen
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException

enum class SystemTarget(
    val wire: String,
    val flag: Int,
) {
    HOME("home", WallpaperManager.FLAG_SYSTEM),
    LOCK("lock", WallpaperManager.FLAG_LOCK),
    ;

    companion object {
        fun named(wire: String): SystemTarget? = entries.firstOrNull { it.wire == wire }
    }
}

enum class SystemProblem { UNREADABLE, NOT_ALLOWED, FAILED }

class SystemWallpaper(
    private val context: Context,
    private val file: File,
) {
    private val wallpapers = WallpaperManager.getInstance(context)

    var targets by mutableStateOf(readTargets(file))
        private set

    var problem by mutableStateOf<SystemProblem?>(null)
        private set

    fun choose(chosen: Set<SystemTarget>) {
        writeTargets(file, chosen)
        targets = chosen
    }

    suspend fun push(
        image: File?,
        replaceLive: Boolean,
    ) {
        val homeLive = wallpapers.wallpaperInfo != null
        val chosen = pushTargets(targets, homeLive, replaceLive)
        if (image == null || chosen.isEmpty()) return
        problem =
            if (!wallpapers.isSetWallpaperAllowed) {
                SystemProblem.NOT_ALLOWED
            } else {
                withContext(Dispatchers.IO) { write(image, chosen) }
            }
    }

    private fun write(
        image: File,
        chosen: Set<SystemTarget>,
    ): SystemProblem? {
        val bitmap = decodeForScreen(image, context) ?: return SystemProblem.UNREADABLE
        return try {
            chosen.forEach { wallpapers.setBitmap(bitmap, null, true, it.flag) }
            null
        } catch (e: IOException) {
            Log.w(TAG, "wallpaper not set", e)
            SystemProblem.FAILED
        } catch (e: SecurityException) {
            Log.w(TAG, "wallpaper not set", e)
            SystemProblem.FAILED
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        const val FILE = "wallpaper-sync.json"
        private const val VERSION = 1
        private const val TAG = "SystemWallpaper"

        internal fun readTargets(file: File): Set<SystemTarget> {
            val array = Versioned.read(file.takeIf(File::exists)?.readText(), VERSION) as? JSONArray ?: return emptySet()
            return (0 until array.length()).mapNotNullTo(LinkedHashSet()) { SystemTarget.named(array.optString(it)) }
        }

        internal fun writeTargets(
            file: File,
            chosen: Set<SystemTarget>,
        ) = Versioned.writeFile(file, VERSION, JSONArray(chosen.map { it.wire }))
    }
}

internal fun pushTargets(
    chosen: Set<SystemTarget>,
    homeLive: Boolean,
    replaceLive: Boolean,
): Set<SystemTarget> = chosen.filterTo(LinkedHashSet()) { it != SystemTarget.HOME || !homeLive || replaceLive }
