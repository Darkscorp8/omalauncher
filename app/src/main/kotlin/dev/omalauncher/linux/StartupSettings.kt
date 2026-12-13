package dev.omalauncher.linux

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File

class StartupSettings(
    private val file: File,
) {
    var linuxOnDemand by mutableStateOf(read())
        private set

    fun saveLinuxOnDemand(on: Boolean) {
        linuxOnDemand = on
        runCatching { Versioned.writeFile(file, VERSION, JSONObject().put(ON_DEMAND, on)) }
            .onFailure { Log.w(TAG, "cannot save the startup choice", it) }
    }

    private fun read() = runCatching { Versioned.readFile(file, VERSION) }.getOrNull()?.optBoolean(ON_DEMAND, false) ?: false

    companion object {
        const val VERSION = 1
        private const val ON_DEMAND = "linuxOnDemand"
        private const val TAG = "startup"
    }
}
