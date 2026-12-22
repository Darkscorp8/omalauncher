package dev.omalauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import dev.omalauncher.system.DragDropValidator
import dev.omalauncher.system.DropItem
import dev.omalauncher.system.DropProposal
import dev.omalauncher.system.DropSourceKind
import dev.omalauncher.system.DropTargetKind
import dev.omalauncher.system.DropTargetSpec

internal class DropZone(
    val spec: DropTargetSpec,
    val bounds: () -> Rect?,
    val onHover: (DropProposal?) -> Unit,
    val onDrop: (DropProposal, List<DropItem>) -> Unit,
)

internal class DropZones {
    private val zones = LinkedHashSet<DropZone>()
    private var hovered: DropZone? = null

    fun add(zone: DropZone) {
        zones += zone
    }

    fun remove(zone: DropZone) {
        zones -= zone
        if (hovered === zone) hovered = null
    }

    fun hover(
        app: DropItem.AppIcon,
        at: Offset,
    ): Boolean {
        val (zone, proposal) = accepting(app, at) ?: (null to null)
        if (hovered !== zone) {
            hovered?.onHover?.invoke(null)
            hovered = zone
            zone?.onHover?.invoke(proposal)
        }
        return zone != null
    }

    fun leave() {
        hovered?.onHover?.invoke(null)
        hovered = null
    }

    fun drop(app: DropItem.AppIcon): Boolean {
        val zone = hovered ?: return false
        leave()
        zone.onDrop(proposalOf(zone, app), listOf(app))
        return true
    }

    private fun accepting(
        app: DropItem.AppIcon,
        at: Offset,
    ): Pair<DropZone, DropProposal>? =
        zones
            .filter { it.spec.kind == DropTargetKind.WIDGET && it.bounds()?.contains(at) == true }
            .map { it to proposalOf(it, app) }
            .lastOrNull { it.second.accepted }

    private fun proposalOf(
        zone: DropZone,
        app: DropItem.AppIcon,
    ) = DragDropValidator.propose(DropSourceKind.APP_ICON, listOf(app), zone.spec)
}

internal val LocalDropZones = staticCompositionLocalOf<DropZones?> { null }

@Composable
internal fun Modifier.dropZone(
    spec: DropTargetSpec,
    onHover: (DropProposal?) -> Unit,
    onDrop: (DropProposal, List<DropItem>) -> Unit,
): Modifier {
    val zones = LocalDropZones.current ?: return this
    val hover by rememberUpdatedState(onHover)
    val drop by rememberUpdatedState(onDrop)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(zones, spec) {
        val zone =
            DropZone(
                spec,
                bounds = { place[0]?.takeIf { it.isAttached }?.boundsInWindow() },
                onHover = { hover(it) },
                onDrop = { proposal, items -> drop(proposal, items) },
            )
        zones.add(zone)
        onDispose { zones.remove(zone) }
    }
    return onGloballyPositioned { place[0] = it }
}
