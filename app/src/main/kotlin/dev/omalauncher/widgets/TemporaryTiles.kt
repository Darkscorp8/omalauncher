package dev.omalauncher.widgets

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

enum class TemporaryDuration(
    val millis: Long?,
) {
    FIVE_MINUTES(5 * 60_000L),
    HALF_HOUR(30 * 60_000L),
    TWO_HOURS(2 * 60 * 60_000L),
    UNTIL_DONE(null),
}

class TemporaryTiles(
    private val file: File,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val wall: () -> Long = System::currentTimeMillis,
) : FileKeyed {
    sealed interface Standing {
        data object Permanent : Standing

        class Shown(
            val token: String,
        ) : Standing

        data object Hidden : Standing

        data object Unknown : Standing
    }

    private sealed interface Entry {
        data object Hidden : Entry

        class Leased(
            val token: String,
            val deadline: Long?,
            val boot: Long,
        ) : Entry
    }

    private val entries = mutableStateMapOf<String, Entry>()

    private var readable = true

    init {
        read()
    }

    fun standing(
        name: String,
        placed: Boolean,
    ): Standing =
        when {
            placed -> Standing.Permanent
            !readable -> Standing.Unknown
            name !in entries -> Standing.Permanent
            else -> live(name)?.let { Standing.Shown(it.token) } ?: Standing.Hidden
        }

    fun has(name: String) = name in entries

    fun shown(name: String) = live(name) != null

    fun hidden(): List<String> = entries.keys.filter { !shown(it) }.sorted()

    fun nextDeadline(): Long? = entries.values.mapNotNull { (it as? Entry.Leased)?.takeIf(::valid)?.deadline }.minOrNull()

    fun show(
        name: String,
        duration: TemporaryDuration,
    ): Boolean {
        if (shown(name)) return false
        val now = elapsed()
        val lease = Entry.Leased(UUID.randomUUID().toString(), duration.millis?.let { now + it }, wall() - now)
        return commit(entries + (name to lease))
    }

    fun finish(
        name: String,
        token: String,
    ): Boolean {
        val lease = entries[name] as? Entry.Leased ?: return false
        if (lease.token != token) return false
        return commit(entries + (name to Entry.Hidden))
    }

    fun dismiss(name: String): Boolean {
        if (entries[name] !is Entry.Leased) return false
        return commit(entries + (name to Entry.Hidden))
    }

    fun pin(name: String): Boolean = name in entries && commit(entries - name)

    fun reconcile(): Set<String> {
        val ended = entries.filter { (_, entry) -> entry is Entry.Leased && !valid(entry) }.keys.toSet()
        if (ended.isNotEmpty()) commit(entries + ended.associateWith { Entry.Hidden })
        return ended
    }

    override fun renamed(
        from: String,
        to: String,
    ) {
        if (from == to) return
        val state = entries[from] ?: return
        commit(entries - from + (to to state))
    }

    fun remove(name: String) {
        if (name in entries) commit(entries - name)
    }

    private fun live(name: String): Entry.Leased? = (entries[name] as? Entry.Leased)?.takeIf { valid(it) }

    private fun valid(lease: Entry.Leased): Boolean {
        val now = elapsed()
        if (lease.deadline != null && now >= lease.deadline) return false
        return abs(wall() - now - lease.boot) <= BOOT_SLACK_MS
    }

    private fun commit(next: Map<String, Entry>): Boolean {
        if (!readable || !save(next)) return false
        entries.clear()
        entries.putAll(next)
        return true
    }

    private fun read() {
        if (!file.exists()) return
        val parsed = runCatching { parse(Versioned.read(file.readText(), VERSION)) }.getOrNull()
        if (parsed == null) readable = false else entries.putAll(parsed)
    }

    private fun parse(data: Any?): Map<String, Entry>? {
        val tiles = (data as? JSONObject)?.getJSONArray(TILES) ?: return null
        val parsed = LinkedHashMap<String, Entry>()
        for (i in 0 until tiles.length()) {
            val o = tiles.getJSONObject(i)
            val name = o.getString(FILE).takeIf { it.isNotEmpty() } ?: return null
            parsed[name] =
                if (o.has(TOKEN)) {
                    Entry.Leased(o.getString(TOKEN), if (o.has(DEADLINE)) o.getLong(DEADLINE) else null, o.getLong(BOOT))
                } else {
                    Entry.Hidden
                }
        }
        return parsed
    }

    private fun save(next: Map<String, Entry>): Boolean {
        val tiles = JSONArray()
        for ((name, entry) in next) {
            val o = JSONObject().put(FILE, name)
            if (entry is Entry.Leased) {
                o.put(TOKEN, entry.token).put(BOOT, entry.boot)
                entry.deadline?.let { o.put(DEADLINE, it) }
            }
            tiles.put(o)
        }
        return try {
            Versioned.writeFile(file, VERSION, JSONObject().put(TILES, tiles))
            true
        } catch (e: IOException) {
            Log.w("temporary", "temporary tiles were not saved", e)
            false
        }
    }

    companion object {
        const val FILE_NAME = "temporary-tiles.json"

        const val VERSION = 1

        const val BOOT_SLACK_MS = 2_000L

        private const val TILES = "tiles"
        private const val FILE = "file"
        private const val TOKEN = "token"
        private const val DEADLINE = "deadline"
        private const val BOOT = "boot"
    }
}
