package dev.omalauncher.ui

import android.content.Context
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.R
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.apps.androidShortcutKey
import dev.omalauncher.graphics.PixelIcons
import dev.omalauncher.graphics.bitmapMask
import dev.omalauncher.graphics.decodeImageIcon
import dev.omalauncher.graphics.decodeSvgIcon
import dev.omalauncher.graphics.pixelTile
import dev.omalauncher.linux.LinuxAppCatalog
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.runtime.NotificationDots
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class ShortcutLooks(
    private val context: Context,
    private val androidApps: AndroidAppCatalog,
    private val linuxApps: LinuxAppCatalog,
    private val widgets: WidgetEngine,
    private val scope: CoroutineScope,
) {
    fun icon(
        shortcut: Shortcut,
        mono: Boolean,
    ): ImageBitmap? {
        if (shortcut.isStore) return storeIcon(mono)
        androidKeyOf(shortcut)?.let { return androidApps.icon(it, mono) }
        shortcut.owl?.let { file -> return widgets.specFor(file)?.takeIf { it.kind == OwlKind.App }?.let { owlIcon(it, mono) } }
        val id = shortcut.linux?.id ?: return null
        return linuxApps.icon(id, mono)
    }

    val storeLabel get() = context.getString(R.string.store_apps_title)

    private data class StoreLook(
        val accent: Int,
        val plate: Int,
        val mark: Int,
        val pixel: Boolean,
    )

    private var storeIcons by mutableStateOf<Pair<StoreLook, Pair<ImageBitmap, ImageBitmap>>?>(null)

    private var storeIconsAsked: StoreLook? = null

    @MainThread
    fun storeIcon(mono: Boolean): ImageBitmap? {
        val drawn = storeIcons
        val wanted = StoreLook(Palette.accent.toArgb(), Palette.surface.toArgb(), (Palette.named("bright_magenta") ?: Palette.accent).toArgb(), LauncherStyle.pixelIcons)
        if (drawn?.first != wanted && storeIconsAsked != wanted) {
            storeIconsAsked = wanted
            scope.launch {
                val icons = withContext(Dispatchers.Default) { drawStoreIcons(wanted) } ?: return@launch
                if (storeIconsAsked == wanted) storeIcons = wanted to icons
            }
        }
        val icons = drawn?.second ?: return null
        return if (mono) icons.second else icons.first
    }

    private fun drawStoreIcons(look: StoreLook): Pair<ImageBitmap, ImageBitmap>? {
        val size = (52 * context.resources.displayMetrics.density).toInt()
        if (look.pixel) {
            val tile = pixelTile(PixelIcons.named(context, "app-store") ?: return null, size, look.plate, mapOf('m' to look.accent, 'k' to look.mark))
            return tile.asImageBitmap() to bitmapMask(tile).asImageBitmap()
        }
        val icon = decodeSvgIcon(storeSvg(look.plate), size, look.accent) ?: return null
        val bag = decodeSvgIcon(STORE_BAG_SVG, size, look.accent) ?: return null
        return icon.asImageBitmap() to bitmapMask(bag).asImageBitmap()
    }

    private val owlIcons =
        OwlIconStore<Program, Pair<ImageBitmap, ImageBitmap>> { (icon, mask) ->
            icon.asAndroidBitmap().allocationByteCount.toLong() + mask.asAndroidBitmap().allocationByteCount
        }

    private val owlWake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            while (isActive) {
                owlIcons.resumeOptional(SystemClock.uptimeMillis())
                pumpOwlIcons()
                val wait = owlIcons.nextWake(SystemClock.uptimeMillis())
                if (wait == null) owlWake.receive() else withTimeoutOrNull(wait) { owlWake.receive() }
            }
        }
    }

    private fun lookOf(program: Program): OwlIconLook<Program>? {
        if (program.icon == null && program.iconImage == null) return null
        val size = (52 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        return OwlIconLook(program, Palette.accent.toArgb(), size)
    }

    fun owlIcon(
        spec: WidgetSpec,
        mono: Boolean,
        requestIfMissing: Boolean = true,
    ): ImageBitmap? {
        val look = spec.program?.let(::lookOf) ?: return null
        val name = spec.file.name
        val drawn = owlIcons.peek(name, look)
        if (requestIfMissing) requestOwlIcon(name, look, demand = true)
        return if (mono) drawn?.second else drawn?.first
    }

    internal fun owlHasIcon(spec: WidgetSpec): Boolean {
        val look = spec.program?.let(::lookOf) ?: return false
        val name = spec.file.name
        val available = owlIcons.available(name, look)
        if (!available) requestOwlIcon(name, look, demand = false)
        return available
    }

    internal fun retainOwlIcons(specs: List<WidgetSpec>) {
        val sources = specs.mapNotNull { spec -> spec.program?.takeIf { spec.kind == OwlKind.App }?.let { spec.file.name to it } }.toMap()
        owlIcons.retain(sources)
        owlWake.trySend(Unit)
    }

    private fun requestOwlIcon(
        name: String,
        look: OwlIconLook<Program>,
        demand: Boolean,
    ) {
        if (owlIcons.offer(name, look, demand, SystemClock.uptimeMillis())) owlWake.trySend(Unit)
    }

    private fun validLook(ticket: OwlIconStore.Ticket<Program>): Boolean =
        widgets.specFor(ticket.name)?.program?.let(::lookOf) == ticket.look

    private fun pumpOwlIcons() {
        while (true) {
            val ticket = owlIcons.take(SystemClock.uptimeMillis()) ?: return
            scope.launch {
                var rendered: Pair<ImageBitmap, ImageBitmap>? = null
                try {
                    if (owlIcons.isCurrent(ticket) && validLook(ticket)) {
                        rendered = withContext(Dispatchers.Default) { runCatching { drawOwlIcon(ticket.look) }.getOrNull() }
                    }
                } finally {
                    owlIcons.finish(ticket, rendered, isActive && validLook(ticket), SystemClock.uptimeMillis())
                    owlWake.trySend(Unit)
                }
            }
        }
    }

    private fun drawOwlIcon(look: OwlIconLook<Program>): Pair<ImageBitmap, ImageBitmap>? {
        val program = look.source
        val image = program.iconImage
        val bmp = if (image != null) decodeImageIcon(image, look.size) else decodeSvgIcon(program.icon!!, look.size, look.accent)
        return bmp?.let { it.asImageBitmap() to bitmapMask(it).asImageBitmap() }
    }

    fun register(memory: MemoryBudget) {
        memory.registerPool(
            object : MemoryPool {
                override val id = "owl-app-icons"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.EXACT
                override val stage = ReclaimStage.STAGE_2_COLD_ARTIFACTS

                override fun bytes(): Long = owlIcons.bytes

                override fun entries(): Int = owlIcons.entries

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long = owlIcons.trim(if (aggressive) 0 else targetBytes, SystemClock.uptimeMillis()).also { owlWake.trySend(Unit) }
            },
        )
    }

    fun pauseSpeculativeIcons() {
        owlIcons.pauseOptional(SystemClock.uptimeMillis())
        owlWake.trySend(Unit)
    }

    fun label(shortcut: Shortcut) =
        storeLabel.takeIf { shortcut.isStore }
            ?: androidKeyOf(shortcut)?.let { androidApps.labels[it] }
            ?: shortcut.owl?.let { widgets.specFor(it)?.takeIf { spec -> spec.kind == OwlKind.App }?.name }
            ?: shortcut.label

    fun hasDot(shortcut: Shortcut) =
        shortcut.component?.let { NotificationDots.has(it.packageName, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { NotificationDots.has(it.packageName, shortcut.profile, it.id) }
            ?: false

    fun androidKeyOf(shortcut: Shortcut) =
        shortcut.component?.let { androidApps.pinned(it, shortcut.profile)?.key ?: androidAppKey(it, shortcut.profile) }
            ?: shortcut.androidShortcut?.let { androidShortcutKey(it, shortcut.profile) }
}
