package dev.omalauncher.ui.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleStackTest {
    private fun at(
        right: Boolean,
        down: Float,
        side: Int = 100,
    ) = Stacked(side, BubblePlace(right, down))

    @Test fun bubblesAtTheSamePlaceAreMovedApartDownward() {
        assertEquals(listOf(450f, 560f), stack(listOf(at(true, 0.5f), at(true, 0.5f)), height = 1000, gap = 10))
    }

    @Test fun bubblesAtTheBottomAreMovedApartUpward() {
        assertEquals(listOf(790f, 900f), stack(listOf(at(true, 1f), at(true, 1f)), height = 1000, gap = 10))
    }

    @Test fun eachEdgeIsStackedOnItsOwn() {
        assertEquals(listOf(450f, 450f), stack(listOf(at(false, 0.5f), at(true, 0.5f)), height = 1000, gap = 10))
    }

    @Test fun theOrderOnAnEdgeFollowsWhereEachWasLeft() {
        assertEquals(listOf(560f, 450f), stack(listOf(at(true, 0.55f), at(true, 0.5f)), height = 1000, gap = 10))
    }

    @Test fun moreThanFitsStaysOnTheScreen() {
        val tops = stack(List(3) { at(true, 0.5f, side = 400) }, height = 1000, gap = 10)
        assertTrue(tops.all { it >= 0f && it <= 600f })
    }
}
