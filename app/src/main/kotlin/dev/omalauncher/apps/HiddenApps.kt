package dev.omalauncher.apps

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

class HiddenApps(
    saved: Set<String>,
    private val save: (Set<String>) -> Unit,
) {
    private var keys by mutableStateOf(saved)

    operator fun contains(app: AndroidApp): Boolean = app.key in keys

    fun hide(key: String) = set(keys + key)

    fun show(key: String) = set(keys - key)

    private fun set(next: Set<String>) {
        if (next == keys) return
        keys = next
        save(next)
    }

    companion object {
        private const val PREFS = "hidden_apps"
        private const val KEYS = "keys"

        fun of(context: Context): HiddenApps {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return HiddenApps(prefs.getStringSet(KEYS, null).orEmpty().toSet()) { prefs.edit { putStringSet(KEYS, it) } }
        }
    }
}
