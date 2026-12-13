package dev.omalauncher.widgets

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

class HomeLock(
    private val file: File,
) {
    var locked by mutableStateOf(read())
        private set

    fun set(on: Boolean) {
        Versioned.writeFile(file, VERSION, JSONObject().put(LOCKED, on))
        locked = on
    }

    private fun read(): Boolean = Versioned.readFile(file, VERSION)?.optBoolean(LOCKED) == true

    companion object {
        const val VERSION = 1
        private const val LOCKED = "locked"
    }
}
