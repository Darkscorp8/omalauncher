package dev.omalauncher.widgets

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.structuralEqualityPolicy

internal class NamedStateList<T : Any>(
    private val items: SnapshotStateList<T>,
    private val nameOf: (T) -> String,
) {
    private val named by derivedStateOf(structuralEqualityPolicy()) {
        buildMap {
            for (item in items) putIfAbsent(nameOf(item), item)
        }
    }

    operator fun get(name: String): T? = named[name]

    fun replace(next: List<T>) {
        if (items.toList() == next) return
        Snapshot.withMutableSnapshot {
            items.clear()
            items.addAll(next)
        }
    }
}
