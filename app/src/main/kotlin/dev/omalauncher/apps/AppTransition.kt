package dev.omalauncher.apps

import android.graphics.Rect
import dev.omalauncher.theme.Style
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class BoundRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)

    companion object {
        fun fromFloats(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
        ) = BoundRect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
    }
}

enum class TransitionPreset(
    val id: String,
    val baseDurationMs: Int,
    val initialScale: Float,
    val interpolator: TransitionInterpolator,
) {
    NONE("none", 0, 1f, TransitionInterpolator.LINEAR),
    REVEAL("reveal", 260, 0.88f, TransitionInterpolator.FAST_OUT_SLOW_IN),
    SCALE("scale", 300, 0.25f, TransitionInterpolator.EMPHASIZED),
    FADE("fade", 220, 0.94f, TransitionInterpolator.FAST_OUT_SLOW_IN),
    ;

    companion object {
        fun fromId(id: String): TransitionPreset = entries.firstOrNull { it.id == id } ?: NONE
    }
}

enum class TransitionInterpolator { FAST_OUT_SLOW_IN, EMPHASIZED, LINEAR }

data class AppTransition(
    val preset: TransitionPreset,
    val sourceBounds: BoundRect?,
    val cornerRadiusDp: Float,
    val initialScale: Float,
    val durationMs: Int,
    val dimAlpha: Float,
    val blurRadiusDp: Float,
    val interpolator: TransitionInterpolator,
) {
    val enabled: Boolean get() = preset != TransitionPreset.NONE && durationMs > 0

    companion object {
        val DISABLED =
            AppTransition(
                preset = TransitionPreset.NONE,
                sourceBounds = null,
                cornerRadiusDp = 0f,
                initialScale = 1f,
                durationMs = 0,
                dimAlpha = 0f,
                blurRadiusDp = 0f,
                interpolator = TransitionInterpolator.LINEAR,
            )

        fun resolve(
            style: Style,
            sourceBounds: BoundRect? = null,
            reduceMotion: Boolean = false,
        ): AppTransition {
            if (reduceMotion) return DISABLED
            val presetId = style[Style.ANIMATION_PRESET]
            val preset =
                when {
                    presetId != TransitionPreset.NONE.id -> TransitionPreset.fromId(presetId)
                    style[Style.APP_ANIMATION] -> TransitionPreset.REVEAL
                    else -> TransitionPreset.NONE
                }
            if (preset == TransitionPreset.NONE) return DISABLED
            val speed = style[Style.ANIMATION_SPEED].toFloat().coerceIn(0.25f, 2.0f)
            val durationMs = (preset.baseDurationMs / speed).roundToInt().coerceIn(50, 1200)
            return AppTransition(
                preset = preset,
                sourceBounds = sourceBounds?.takeIf { !it.isEmpty },
                cornerRadiusDp = style[Style.ANIMATION_RADIUS].toFloat().coerceIn(0f, 48f),
                initialScale = preset.initialScale,
                durationMs = durationMs,
                dimAlpha = style[Style.ANIMATION_DIM].toFloat().coerceIn(0f, 0.8f),
                blurRadiusDp = style[Style.ANIMATION_BLUR].toFloat().coerceIn(0f, 32f),
                interpolator = preset.interpolator,
            )
        }
    }
}

class IconBoundsRegistry {
    private data class Entry(
        val bounds: BoundRect,
        val surface: String,
        val displayId: Int,
        val generation: Long,
        val recordedAtMs: Long,
    )

    private val entries = ConcurrentHashMap<String, Entry>()
    private val generations = ConcurrentHashMap<Int, Long>()

    fun currentGeneration(displayId: Int): Long = generations[displayId] ?: 0L

    fun bumpGeneration(displayId: Int): Long =
        generations.compute(displayId) { _, cur -> (cur ?: 0L) + 1L } ?: 1L

    fun record(
        key: String,
        bounds: BoundRect,
        surface: String,
        displayId: Int,
        generation: Long = currentGeneration(displayId),
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (bounds.isEmpty) return
        entries[entryKey(key, surface, displayId)] = Entry(bounds, surface, displayId, generation, nowMs)
    }

    fun clearSurface(
        surface: String,
        displayId: Int? = null,
    ) {
        entries.entries.removeIf { (_, v) -> v.surface == surface && (displayId == null || v.displayId == displayId) }
    }

    fun lookup(
        key: String,
        displayId: Int,
        surface: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): BoundRect? {
        val gen = currentGeneration(displayId)
        val match =
            if (surface != null) {
                entries[entryKey(key, surface, displayId)]
            } else {
                entries.values
                    .filter { it.displayId == displayId && it.generation == gen && !it.bounds.isEmpty }
                    .filter { entryMatchesKey(it, key, surface, displayId) }
                    .maxByOrNull { it.recordedAtMs }
            }
        val entry = match ?: return null
        if (entry.displayId != displayId || entry.generation != gen || entry.bounds.isEmpty) return null
        if (nowMs - entry.recordedAtMs !in 0..MAX_AGE_MS) return null
        return entry.bounds
    }

    private fun entryMatchesKey(
        entry: Entry,
        key: String,
        surface: String?,
        displayId: Int,
    ): Boolean = entries[entryKey(key, surface ?: entry.surface, displayId)] === entry

    private fun entryKey(
        key: String,
        surface: String,
        displayId: Int,
    ) = "$displayId|$surface|$key"

    companion object {
        const val MAX_AGE_MS = 60_000L
    }
}
