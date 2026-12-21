package dev.omalauncher.ui.bubble

import kotlin.math.hypot

internal enum class BubbleRelease { Tapped, Held, Dragged, Cancelled }

internal class BubbleTouch(
    private val slop: Float,
) {
    var dragging = false
        private set

    private var held = false
    private var fromX = 0f
    private var fromY = 0f
    private var dx = 0f
    private var dy = 0f

    fun down(
        x: Float,
        y: Float,
    ) {
        fromX = x
        fromY = y
        dx = 0f
        dy = 0f
        dragging = false
        held = false
    }

    fun move(
        byX: Float,
        byY: Float,
    ): Pair<Float, Float>? {
        dx += byX
        dy += byY
        if (!dragging && !held && hypot(dx, dy) > slop) dragging = true
        return if (dragging) fromX + dx to fromY + dy else null
    }

    fun hold(): Boolean {
        if (dragging || held) return false
        held = true
        return true
    }

    fun up(cancelled: Boolean = false): BubbleRelease =
        when {
            dragging -> BubbleRelease.Dragged
            held -> BubbleRelease.Held
            cancelled -> BubbleRelease.Cancelled
            else -> BubbleRelease.Tapped
        }
}
