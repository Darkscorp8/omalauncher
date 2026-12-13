package dev.omalauncher.recovery

import android.util.Log
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.strings
import dev.omalauncher.widgets.FileKeyed
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class StartupGuard(
    private val file: File,
) : FileKeyed {
    enum class Mode { NORMAL, SAFE }

    data class Record(
        val failures: Int = 0,
        val faults: List<String?> = emptyList(),
        val quarantined: Set<String> = emptySet(),
        val trial: String? = null,
    )

    private val lock = Any()
    private var record = read()

    @Volatile private var lastFault: String? = null

    fun snapshot(): Record = synchronized(lock) { record }

    fun isQuarantined(name: String) = synchronized(lock) { name in record.quarantined }

    fun begin(): Mode =
        synchronized(lock) {
            var r = record
            val trial = r.trial
            if (trial != null && r.failures > 0) {
                r = r.copy(quarantined = r.quarantined + trial, trial = null, failures = 0, faults = emptyList())
            }
            val blamed = r.faults.takeLast(THRESHOLD).distinct().singleOrNull()
            val mode =
                when {
                    r.failures < THRESHOLD -> Mode.NORMAL
                    blamed != null -> {
                        r = r.copy(quarantined = r.quarantined + blamed, failures = 0, faults = emptyList())
                        Mode.NORMAL
                    }
                    else -> Mode.SAFE
                }
            commit(r)
            mode
        }

    fun faulted(name: String) {
        lastFault = name
    }

    fun crashed() =
        update { it.copy(failures = it.failures + 1, faults = (it.faults + lastFault).takeLast(FAULTS)) }

    fun clear() = update { it.copy(failures = 0, faults = emptyList(), trial = null) }

    fun quarantine(name: String) =
        update { it.copy(quarantined = it.quarantined + name, trial = it.trial.takeUnless { t -> t == name }) }

    fun trial(name: String) =
        update { it.copy(quarantined = it.quarantined - name, trial = name, failures = 0, faults = emptyList()) }

    fun release(name: String) =
        update { it.copy(quarantined = it.quarantined - name, trial = it.trial.takeUnless { t -> t == name }) }

    override fun renamed(
        from: String,
        to: String,
    ) {
        update {
            if (from !in it.quarantined && it.trial != from) return@update it
            it.copy(quarantined = if (from in it.quarantined) it.quarantined - from + to else it.quarantined, trial = if (it.trial == from) to else it.trial)
        }
    }

    fun retain(listed: Set<String>) =
        update { it.copy(quarantined = it.quarantined.filterTo(HashSet()) { n -> n in listed }, trial = it.trial?.takeIf { t -> t in listed }) }

    private fun update(change: (Record) -> Record) = synchronized(lock) { commit(change(record)) }

    private fun commit(next: Record) {
        if (next == record) return
        record = next
        runCatching { write(next) }.onFailure { Log.e(TAG, "the startup record was not saved", it) }
    }

    private fun read(): Record {
        val json = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return Record()
        return Record(
            failures = json.optInt("failures"),
            faults = json.optJSONArray("faults")?.let { a -> (0 until a.length()).map { if (a.isNull(it)) null else a.getString(it) } }.orEmpty(),
            quarantined = json.optJSONArray("quarantined")?.strings()?.toSet().orEmpty(),
            trial = if (json.isNull("trial")) null else json.optString("trial").ifEmpty { null },
        )
    }

    private fun write(r: Record) {
        val json =
            JSONObject()
                .put("failures", r.failures)
                .put("faults", JSONArray(r.faults.map { it ?: JSONObject.NULL }))
                .put("quarantined", JSONArray(r.quarantined.sorted()))
                .put("trial", r.trial ?: JSONObject.NULL)
        Versioned.writeFile(file, VERSION, json)
    }

    companion object {
        const val VERSION = 1
        const val THRESHOLD = 2
        const val FAULTS = 4
        private const val TAG = "recovery"
    }
}
