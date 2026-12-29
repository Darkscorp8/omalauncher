package dev.omalauncher.apps

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.SnapshotStateList

internal class PersonalPackages<T : Any>(
    apps: SnapshotStateList<T>,
    personal: (T) -> Boolean,
    packageName: (T) -> String,
    private val key: (T) -> String,
) {
    private data class Entry<T>(val first: T, val unique: Boolean = true)

    private val packages by derivedStateOf {
        buildMap<String, Entry<T>> {
            for (app in apps.toList()) {
                if (!personal(app)) continue
                val name = packageName(app)
                val previous = get(name)
                if (previous == null) put(name, Entry(app))
                else if (previous.unique) put(name, previous.copy(unique = false))
            }
        }
    }

    fun first(name: String): T? = packages[name]?.first

    fun fileKey(app: String): String {
        if ('@' in app) return app
        val name = app.substringBefore('/')
        val entry = packages[name]
        return if (entry != null && entry.unique && key(entry.first) == app) name else app
    }
}
