package dev.omalauncher.widgets.runtime

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.FileKeyed
import dev.omalauncher.widgets.lang.MAX_FPS
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class PowerChoice(val word: String) {
    BALANCED("balanced"),
    ECONOMY("economy"),
    PERFORMANCE("performance");

    companion object {
        fun of(word: String?) = entries.firstOrNull { it.word == word } ?: BALANCED
    }
}

data class Ceilings(
    val maxFps: Double,
    val refreshStretch: Double,
) {
    companion object {
        val NONE = Ceilings(MAX_FPS.toDouble(), 1.0)
        val SAVING = Ceilings(30.0, 2.0)

        fun of(
            choice: PowerChoice,
            saving: Boolean,
        ): Ceilings =
            when (choice) {
                PowerChoice.PERFORMANCE -> NONE
                PowerChoice.BALANCED -> if (saving) SAVING else NONE
                PowerChoice.ECONOMY -> SAVING
            }
    }
}

class WidgetPowerSettings(
    private val file: File,
) : FileKeyed {
    private val stored = read()

    var choice by mutableStateOf(stored.first)
        private set

    var paused by mutableStateOf(stored.second)
        private set

    fun choose(next: PowerChoice) {
        choice = next
        save()
    }

    fun setPaused(
        name: String,
        on: Boolean,
    ) {
        if ((name in paused) == on) return
        paused = if (on) paused + name else paused - name
        save()
    }

    fun forget(name: String) = setPaused(name, false)

    override fun renamed(
        from: String,
        to: String,
    ) {
        if (from !in paused) return
        paused = paused - from + to
        save()
    }

    fun retain(listed: Set<String>) {
        val kept = paused.filterTo(HashSet()) { it in listed }
        if (kept.size == paused.size) return
        paused = kept
        save()
    }

    internal fun preloadOnly(page: Int, visible: List<Int>) = choice != PowerChoice.PERFORMANCE && page !in visible

    fun ceilings(saving: Boolean): Ceilings = Ceilings.of(choice, saving)

    private fun read(): Pair<PowerChoice, Set<String>> {
        val data = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return PowerChoice.BALANCED to emptySet()
        val names = data.optJSONArray(PAUSED)
        val paused = names?.let { list -> (0 until list.length()).map { list.optString(it) }.filter { it.isNotEmpty() }.toSet() }.orEmpty()
        return PowerChoice.of(data.optString(CHOICE, null)) to paused
    }

    private fun save() {
        val data = JSONObject().put(CHOICE, choice.word).put(PAUSED, JSONArray(paused.sorted()))
        runCatching { Versioned.writeFile(file, VERSION, data) }
            .onFailure { Log.w(TAG, "cannot save the widget power choice", it) }
    }

    companion object {
        const val VERSION = 1
        private const val CHOICE = "choice"
        private const val PAUSED = "pausedRefreshes"
        private const val TAG = "widget-power"
    }
}
