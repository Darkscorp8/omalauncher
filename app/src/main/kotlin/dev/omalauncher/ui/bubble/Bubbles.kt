package dev.omalauncher.ui.bubble

import androidx.annotation.MainThread
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.unit.Dp

enum class BubbleSurface { Home, OverApps }

data class BubbleEntry(
    val id: String,
    val side: Dp,
)

class BubbleSpec(
    val label: String,
    val tapLabel: String,
    val holdLabel: String,
    val onTap: () -> Unit,
    val onHold: () -> Unit,
    val onDrop: () -> Unit,
    val panel: (@Composable () -> Unit)? = null,
    val face: @Composable (pressed: Boolean) -> Unit,
)

interface BubbleSource {
    fun entries(surface: BubbleSurface): List<BubbleEntry>

    @Composable
    fun spec(
        id: String,
        surface: BubbleSurface,
    ): BubbleSpec?
}

data class ShownBubble(
    val source: BubbleSource,
    val entry: BubbleEntry,
)

@MainThread
class Bubbles(
    private val sources: List<BubbleSource>,
) {
    private val places = mutableStateMapOf<String, BubblePlace>()

    fun shown(surface: BubbleSurface): List<ShownBubble> = sources.flatMap { source -> source.entries(surface).map { ShownBubble(source, it) } }

    fun place(id: String): BubblePlace = places[id] ?: BubblePlace()

    fun settle(
        id: String,
        place: BubblePlace,
    ) {
        places[id] = place
    }
}
