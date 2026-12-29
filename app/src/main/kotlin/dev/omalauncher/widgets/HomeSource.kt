package dev.omalauncher.widgets

import android.content.Context
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File

object HomeAuthority {
    sealed interface Start {
        data object Fresh : Start

        data class Legacy(
            val edited: Boolean,
        ) : Start

        data object Unreadable : Start

        data object Current : Start

        data object Missing : Start

        data object Damaged : Start
    }

    const val TOOK_OVER = "home_layout_in_file"

    fun decide(
        text: String?,
        tookOver: Boolean,
        writtenHash: String?,
    ): Start {
        if (text == null) return if (tookOver) Start.Missing else Start.Fresh
        val table = runCatching { Toml.parse(text) }.getOrNull() ?: return if (tookOver) Start.Damaged else Start.Unreadable
        val version = (table[VERSION_KEY] as? Double)?.toInt() ?: 0
        if (version >= HomeFile.AUTHORITY_SINCE || (tookOver && text.isBlank())) return Start.Current
        return Start.Legacy(edited = sha256Hex(text.toByteArray()) != writtenHash)
    }

    private const val VERSION_KEY = "version"
}

class HomeSource(
    context: Context,
) {
    private val prefs = LauncherData.prefs(context)

    val text: String? = runCatching { File(LauncherData.homeDir(context), HomeStore.FILE).takeIf { it.isFile }?.readText() }.getOrNull()

    val start: HomeAuthority.Start =
        HomeAuthority.decide(text, prefs.getBoolean(HomeAuthority.TOOK_OVER, false), prefs.getString(HomeStore.WRITTEN, null))

    val seed: HomeSeed = HomeSeed.start(start, text) { savedCopies(context) }

    fun tookOver() = prefs.edit { putBoolean(HomeAuthority.TOOK_OVER, true) }

    private fun savedCopies(context: Context): SavedCopies {
        val grid = context.getSharedPreferences(GRID, Context.MODE_PRIVATE)
        val shortcuts = context.getSharedPreferences(SHORTCUTS, Context.MODE_PRIVATE)
        return SavedCopies(
            layout = grid.getString(GRID_LAYOUT, null),
            items = shortcuts.getString(SHORTCUT_ITEMS, null),
            folders = shortcuts.getString(SHORTCUT_FOLDERS, null),
        )
    }

    private companion object {
        const val GRID = "widget_grid"
        const val GRID_LAYOUT = "layout"
        const val SHORTCUTS = "shortcuts"
        const val SHORTCUT_ITEMS = "items"
        const val SHORTCUT_FOLDERS = "folders"
    }
}
