package dev.omalauncher.widgets

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.SnapshotStateList

internal class HomeShortcutRows<T : Any>(
    items: SnapshotStateList<T>,
    folderOf: (T) -> String?,
    stackOf: (T) -> String?,
) {
    private data class Groups<T>(val loose: List<T>, val folders: Map<String, List<T>>)

    private val groups by derivedStateOf {
        val loose = ArrayList<T>()
        val folders = HashMap<String, MutableList<T>>()
        for (item in items.toList()) {
            val folder = folderOf(item)
            if (folder != null) folders.getOrPut(folder) { ArrayList() }.add(item)
            else if (stackOf(item) == null) loose.add(item)
        }
        Groups(loose, folders)
    }

    fun loose(): List<T> = groups.loose

    fun inFolder(folder: String): List<T> = groups.folders[folder].orEmpty()
}
