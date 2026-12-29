package dev.omalauncher.linux

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.graphics.PixelIcons
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.loadLinuxApps
import dev.omalauncher.graphics.bitmapMask
import dev.omalauncher.graphics.decodeIcon
import dev.omalauncher.graphics.pixelTile
import dev.omalauncher.theme.LauncherStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LinuxAppCatalog(
    private val context: Context,
    private val proot: Proot,
) {
    val apps = mutableStateListOf<LinuxApp>()

    val icons = mutableStateMapOf<String, ImageBitmap>()

    val masks = mutableStateMapOf<String, ImageBitmap>()

    private val pixelTiles = mutableStateMapOf<String, Pair<ImageBitmap, ImageBitmap>>()

    fun icon(
        id: String,
        mono: Boolean,
    ): ImageBitmap? {
        pixelTiles[id]?.takeIf { LauncherStyle.pixelIcons }?.let { (icon, mask) -> return if (mono) mask else icon }
        return if (mono) masks[id] else icons[id]
    }

    var removals by mutableStateOf(emptyMap<String, AppRemoval>())
        private set

    private val appRemovals = AppRemovals(proot.rootfs, proot.applications, ::androidManifestStamp)

    private val iconFiles = HashMap<String, File>()

    var listed by mutableStateOf(false)

    private val desktopEntries = DesktopEntryCache()
    private val refreshing = CatalogRefreshGate()

    suspend fun refresh(publish: suspend () -> Unit = {}) = refreshing.refresh {
        rescan()
        publish()
    }

    fun invalidateRemovals() = appRemovals.invalidate()

    suspend fun verifiedRemovalIds(app: LinuxApp, removal: AppRemoval): Set<String>? =
        withContext(Dispatchers.IO) {
            verifiedRemovalIds(proot.rootfs, proot.applications, app, removal, ::androidManifestStamp)
        }

    private suspend fun rescan() {
        val (loaded, removable) =
            withContext(Dispatchers.IO) {
                val found = loadLinuxApps(proot.rootfs, proot.applications, desktopEntries)
                found to appRemovals.of(found)
            }
        removals = removable
        if (loaded != apps.toList()) {
            apps.clear()
            apps += loaded
        }
        listed = true
        val ids = loaded.mapTo(HashSet()) { it.id }
        val files = withContext(Dispatchers.IO) { loaded.mapNotNull { app -> iconFile(proot.rootfs, app)?.let { app.id to it } }.toMap() }
        for (id in iconFiles.filter { (id, file) -> files[id] != file }.keys) {
            icons -= id
            masks -= id
            iconFiles -= id
        }
        icons.keys.retainAll(ids)
        masks.keys.retainAll(ids)
        val size = (52 * context.resources.displayMetrics.density).toInt()
        pixelTiles.keys.retainAll(ids)
        for (app in loaded) {
            val name = PIXEL_TILES[app.icon] ?: continue
            if (app.id !in pixelTiles) pixelTiles[app.id] = withContext(Dispatchers.IO) { pixelTile(name, size) }
        }
        for ((id, file) in files) {
            if (id in icons) continue
            val (icon, mask) =
                withContext(Dispatchers.IO) {
                    decodeIcon(file, size)?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
                } ?: continue
            icons[id] = icon
            masks[id] = mask
            iconFiles[id] = file
        }
    }

    private fun pixelTile(
        name: String,
        size: Int,
    ): Pair<ImageBitmap, ImageBitmap> {
        val tile = pixelTile(requireNotNull(PixelIcons.named(context, name)) { "pixel-icons.txt has no $name" }, size, TILE_PLATE, TILE_COLORS)
        return tile.asImageBitmap() to bitmapMask(tile).asImageBitmap()
    }

    suspend fun clear() = refreshing.clear {
        desktopEntries.clear()
        appRemovals.clear()
        pixelTiles.clear()
        apps.clear()
        removals = emptyMap()
        icons.clear()
        masks.clear()
        iconFiles.clear()
    }
}

private val PIXEL_TILES = listOf("files", "editor", "voice", "omaterminal").associate { bundledIcon(it) to "app-$it" }

private const val TILE_PLATE = 0xFF1A1B26.toInt()

private val TILE_COLORS = mapOf('m' to 0xFF7AA2F7.toInt(), 'k' to 0xFFBB9AF7.toInt())

private fun androidManifestStamp(file: File): ManifestStamp? =
    runCatching {
        val stat = Os.stat(file.path)
        if (!OsConstants.S_ISREG(stat.st_mode)) return null
        ManifestStamp(
            stat.st_dev,
            stat.st_ino,
            stat.st_size,
            stat.st_ctim.tv_sec,
            stat.st_ctim.tv_nsec,
            stat.st_mtim.tv_sec,
            stat.st_mtim.tv_nsec,
        )
    }.getOrNull()
