package dev.omalauncher.apps

import android.content.Context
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

    private fun current(text: String?): Map<String, String>? {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return null
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    private fun legacy(all: Map<String, Any?>): Map<String, String> =
        all.filterKeys { it != KEY }.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()
}

class AppUsage(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("app_usage", Context.MODE_PRIVATE)

    private val scores = mutableStateMapOf<String, Pair<Double, Long>>()

    init {
        val loaded = AppUsageFormat.load(prefs.all)
        loaded.document?.let { document ->
            prefs.edit(commit = true) {
                loaded.removed.forEach { remove(it) }
                putString(AppUsageFormat.KEY, document)
            }
        }
        for ((key, value) in loaded.scores) {
            val (score, at) = value.split(',').takeIf { it.size == 2 } ?: continue
            scores[key] = (score.toDoubleOrNull() ?: continue) to (at.toLongOrNull() ?: continue)
        }
    }

    var recent by mutableStateOf(order())
        private set

    private fun order() = scores.entries.sortedByDescending { it.value.second }.map { it.key }

    var settled by mutableIntStateOf(0)
        private set

    fun settle() {
        recent = order()
        settled++
    }

    fun record(key: String) {
        val now = System.currentTimeMillis()
        val score = score(key, now) + 1
        scores[key] = score to now
        prefs.edit { putString(AppUsageFormat.KEY, AppUsageFormat.encode(scores.mapValues { (_, v) -> "${v.first},${v.second}" })) }
    }

    fun score(
        key: String,
        now: Long = System.currentTimeMillis(),
    ): Double {
        val (score, at) = scores[key] ?: return 0.0
        return score * 0.5.pow((now - at).coerceAtLeast(0) / HALF_LIFE)
    }

    fun last(key: String): Long? = scores[key]?.second

    fun reset() {
        scores.clear()
        recent = emptyList()
        settled++
        prefs.edit { clear() }
    }

    fun resetProfile(profileSuffix: String) {
        val removed = scores.keys.filter { it.endsWith(profileSuffix) }
        if (removed.isEmpty()) return
        removed.forEach { scores.remove(it) }
        recent = order()
        settled++
        prefs.edit { putString(AppUsageFormat.KEY, AppUsageFormat.encode(scores.mapValues { (_, v) -> "${v.first},${v.second}" })) }
    }

    private companion object {
        const val HALF_LIFE = 14 * 24 * 60 * 60 * 1000.0
    }
}
