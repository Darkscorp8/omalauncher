package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import dev.omalauncher.Runtime
import kotlin.math.abs

internal enum class TwoFingerGesture(
    val slot: GestureSlot,
) {
    UP(GestureSlot.TWO_FINGER_UP),
    DOWN(GestureSlot.TWO_FINGER_DOWN),
    TAP(GestureSlot.TWO_FINGER_TAP),
    PINCH_IN(GestureSlot.PINCH_IN),
    PINCH_OUT(GestureSlot.PINCH_OUT),
}

internal class TwoFingerDetector(
    private val slop: Float,
    private val swipeDistance: Float,
    private val pinchDistance: Float,
    private val tapTimeoutMillis: Long,
) {
    private class Start(
        val at: Long,
        val span: Float,
        val centre: Offset,
    )

    private val down = LinkedHashMap<Long, Offset>()
    private var start: Start? = null
    private var spent = false
    private var still = true

    fun down(
        id: Long,
        at: Offset,
        time: Long,
    ) {
        down[id] = at
        when {
            spent -> Unit
            down.size == 2 -> start = Start(time, span(), centre())
            down.size > 2 -> spend()
        }
    }

    fun move(
        id: Long,
        at: Offset,
    ): TwoFingerGesture? {
        if (id !in down) return null
        down[id] = at
        val begun = start ?: return null
        if (spent || down.size != 2) return null
        val span = span()
        val centre = centre()
        val spread = span - begun.span
        val drift = centre - begun.centre
        if (abs(spread) > slop || drift.getDistance() > slop) still = false
        return when {
            abs(spread) >= pinchDistance && abs(spread) >= abs(drift.y) -> spend(if (spread < 0) TwoFingerGesture.PINCH_IN else TwoFingerGesture.PINCH_OUT)
            abs(drift.y) >= swipeDistance && abs(drift.y) >= abs(drift.x) * 2 ->
                spend(if (drift.y < 0) TwoFingerGesture.UP else TwoFingerGesture.DOWN)
            else -> null
        }
    }

    fun up(
        id: Long,
        time: Long,
    ): TwoFingerGesture? {
        if (down.remove(id) == null) return null
        val begun = start
        if (down.isNotEmpty()) return null
        val result =
            if (!spent && still && begun != null && time - begun.at <= tapTimeoutMillis) TwoFingerGesture.TAP else null
        reset()
        return result
    }

    fun cancel() = reset()

    private fun span(): Float {
        val (a, b) = down.values.toList()
        return (a - b).getDistance()
    }

    private fun centre(): Offset {
        val points = down.values
        return points.fold(Offset.Zero) { sum, p -> sum + p } / points.size.toFloat()
    }

    private fun spend(gesture: TwoFingerGesture? = null): TwoFingerGesture? {
        spent = true
        start = null
        return gesture
    }

    private fun reset() {
        down.clear()
        start = null
        spent = false
        still = true
    }
}

@Composable
internal fun Modifier.homeTwoFingers(
    runtime: Runtime,
    actions: LauncherActions,
    enabled: Boolean,
    onServiceOff: () -> Unit,
): Modifier {
    val configuration = LocalViewConfiguration.current
    val slop = configuration.touchSlop
    return pointerInput(runtime, actions, enabled) {
        val detector =
            TwoFingerDetector(
                slop = slop,
                swipeDistance = slop * 4,
                pinchDistance = slop * 4,
                tapTimeoutMillis = configuration.doubleTapTimeoutMillis,
            )
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!enabled) {
                    detector.cancel()
                    continue
                }
                var found: TwoFingerGesture? = null
                for (change in event.changes) {
                    val result =
                        when {
                            change.changedToDownIgnoreConsumed() -> {
                                detector.down(change.id.value, change.position, change.uptimeMillis)
                                null
                            }
                            change.changedToUpIgnoreConsumed() -> detector.up(change.id.value, change.uptimeMillis)
                            change.positionChanged() -> detector.move(change.id.value, change.position)
                            else -> null
                        }
                    found = result ?: found
                }
                val gesture = found ?: continue
                event.changes.forEach { it.consume() }
                actions.gesture(GestureAction.of(runtime.gestures[gesture.slot]), onServiceOff)?.invoke()
            }
        }
    }
}
