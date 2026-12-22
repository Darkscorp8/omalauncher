package dev.omalauncher.system

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

enum class Guard(
    val key: String,
) {
    AGENTS("agents"),
    HIDDEN_APPS("hidden-apps"),
}

class Identity(
    saved: Set<String>,
    private val save: (Set<String>) -> Unit,
    private val phoneLocked: () -> Boolean,
    private val confirm: suspend () -> Boolean,
) {
    private var guarded by mutableStateOf(Guard.entries.filterTo(HashSet()) { it.key in saved }.toSet())

    val available: Boolean get() = phoneLocked()

    fun guards(what: Guard): Boolean = what in guarded && phoneLocked()

    suspend fun passes(what: Guard): Boolean = !guards(what) || confirm()

    suspend fun setGuard(
        what: Guard,
        on: Boolean,
    ) {
        if (on == what in guarded) return
        if (!phoneLocked() || !confirm()) return
        guarded = if (on) guarded + what else guarded - what
        save(guarded.mapTo(HashSet()) { it.key })
    }

    companion object {
        private const val PREFS = "identity"
        private const val GUARDED = "guarded"

        fun of(context: Context): Identity {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Identity(
                saved = prefs.getStringSet(GUARDED, null).orEmpty(),
                save = { prefs.edit { putStringSet(GUARDED, it) } },
                phoneLocked = { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true },
                confirm = { IdentityActivity.confirm(context) },
            )
        }
    }
}
