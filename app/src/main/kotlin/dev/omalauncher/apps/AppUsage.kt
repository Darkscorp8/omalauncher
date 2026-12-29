package dev.omalauncher.apps

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import kotlin.math.pow

internal object AppUsageFormat {
    const val KEY = "usage"
    const val VERSION = 1

    class Loaded(
        val scores: Map<String, String>,
        val removed: Set<String>,
        val document: String?,
    )

    fun load(all: Map<String, Any?>): Loaded {
        current(all[KEY] as? String)?.let { return Loaded(it, removed = emptySet(), document = null) }
        val legacy = legacy(all)
        if (legacy.isEmpty()) return Loaded(legacy, removed = emptySet(), document = null)
        return Loaded(legacy, removed = legacy.keys, document = encode(legacy))
    }

    fun encode(scores: Map<String, String>): String = Versioned.write(VERSION, JSONObject(scores))

    fun encodeScores(scores: Map<String, Pair<Double, Long>>): String = buildString {
        append("{\"v\":").append(VERSION).append(",\"data\":{")
        var first = true
        for ((key, value) in scores) {
            if (!first) append(',')
            first = false
            append(JSONObject.quote(key)).append(":\"")
            append(value.first).append(',').append(value.second).append('"')
        }
        append("}}")
    }

    fun decodeScores(scores: Map<String, String>): Map<String, Pair<Double, Long>> = buildMap {
        for ((key, value) in scores) {
            val comma = value.indexOf(',')
            if (comma < 0 || value.indexOf(',', comma + 1) >= 0) continue
            val score = value.substring(0, comma).toDoubleOrNull() ?: continue
            val at = value.substring(comma + 1).toLongOrNull() ?: continue
            put(key, score to at)
        }
    }

    private fun current(text: String?): Map<String, String>? {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return null
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun legacy(all: Map<String, Any?>): Map<String, String> =
        all.filterKeys { it != KEY }.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
}

internal class AppUsageEncoder(
    private val maxEntries: Int = 2048,
    private val maxChars: Int = 256 * 1024,
) {
    private class Entry(val value: Pair<Double, Long>, val fragment: String)

    private val cache = HashMap<String, Entry>()
    var retainedChars = 0
        private set
    val retainedEntries: Int get() = cache.size
    private var capacity = 16

    init {
        require(maxEntries >= 0 && maxChars >= 0)
    }

    fun clear() {
        cache.clear()
        retainedChars = 0
        capacity = 16
    }

    fun encode(scores: Map<String, Pair<Double, Long>>): String {
        if (scores.size > maxEntries || maxChars == 0) {
            clear()
            return AppUsageFormat.encodeScores(scores)
        }
        val estimate = if (cache.isEmpty()) (scores.size.toLong() * 72).coerceAtMost(maxChars.toLong()).toInt() else capacity
        val document = buildString(maxOf(capacity, estimate)) {
            append("{\"v\":").append(AppUsageFormat.VERSION).append(",\"data\":{")
            var first = true
            for ((key, value) in scores) {
                if (!first) append(',')
                first = false
                val old = cache[key]
                if (old?.value === value) {
                    append(old.fragment)
                } else {
                    val start = length
                    append(JSONObject.quote(key)).append(":\"")
                    append(value.first).append(',').append(value.second).append('"')
                    if (old != null) {
                        cache.remove(key)
                        retainedChars -= old.fragment.length
                    }
                    val chars = length - start
                    if (cache.size < maxEntries && chars <= maxChars - retainedChars) {
                        cache[key] = Entry(value, substring(start, length))
                        retainedChars += chars
                    }
                }
            }
            append("}}")
        }
        capacity = document.length.coerceIn(16, maxOf(16, maxChars))
        return document
    }
}

class AppUsage internal constructor(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(context.getSharedPreferences("app_usage", Context.MODE_PRIVATE))

    private val scores = mutableStateMapOf<String, Pair<Double, Long>>()

    init {
        val loaded = AppUsageFormat.load(prefs.all)
        loaded.document?.let { document ->
            prefs.edit(commit = true) {
                loaded.removed.forEach { remove(it) }
                putString(AppUsageFormat.KEY, document)
            }
        }
        scores.putAll(AppUsageFormat.decodeScores(loaded.scores))
    }

    private val encoder = AppUsageEncoder()
    private var recentDirty by mutableStateOf(false)

    var recent by mutableStateOf(order())
        private set

    private fun order() = scores.toMap().entries.sortedByDescending { it.value.second }.map { it.key }

    var settled by mutableIntStateOf(0)
        private set

    @Synchronized
    fun settle() {
        if (recentDirty) {
            recent = order()
            recentDirty = false
        }
        settled++
    }

    @Synchronized
    fun record(key: String) {
        val now = clock()
        val score = score(key, now) + 1
        scores[key] = score to now
        recentDirty = true
        prefs.edit { putString(AppUsageFormat.KEY, encoder.encode(scores.toMap())) }
    }

    fun score(
        key: String,
        now: Long = clock(),
    ): Double {
        val (score, at) = scores[key] ?: return 0.0
        return score * 0.5.pow((now - at).coerceAtLeast(0) / HALF_LIFE)
    }

    fun last(key: String): Long? = scores[key]?.second

    @Synchronized
    fun reset() {
        scores.clear()
        encoder.clear()
        recent = emptyList()
        recentDirty = false
        settled++
        prefs.edit { clear() }
    }

    @Synchronized
    fun resetProfile(profileSuffix: String) {
        val removed = scores.keys.filter { it.endsWith(profileSuffix) }
        if (removed.isEmpty()) return
        removed.forEach { scores.remove(it) }
        encoder.clear()
        recent = order()
        recentDirty = false
        settled++
        prefs.edit { putString(AppUsageFormat.KEY, encoder.encode(scores.toMap())) }
    }

    private companion object {
        const val HALF_LIFE = 14 * 24 * 60 * 60 * 1000.0
    }
}
