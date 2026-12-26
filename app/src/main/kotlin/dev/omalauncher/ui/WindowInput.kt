package dev.omalauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import dev.omalauncher.wayland.AXIS_SOURCE_FINGER
import dev.omalauncher.wayland.AXIS_SOURCE_WHEEL
import dev.omalauncher.wayland.BTN_LEFT
import dev.omalauncher.wayland.BTN_MIDDLE
import dev.omalauncher.wayland.BTN_RIGHT
import dev.omalauncher.wayland.SurfaceHit
import dev.omalauncher.wayland.XdgToplevel
import kotlin.math.roundToInt

private const val WHEEL_STEP = 15f

@Composable
fun Modifier.guestCursor(wm: WindowManager): Modifier {
    val context = LocalContext.current
    val cursor = wm.cursor
    val icon = remember(context, cursor) { PointerIcon(android.view.PointerIcon.getSystemIcon(context, cursor.pointer)) }
    return pointerHoverIcon(icon)
}

fun Modifier.linuxWindowInput(
    wm: WindowManager,
    window: XdgToplevel,
    onCursorTap: () -> Unit = {},
) = pointerInput(wm, window) {
    handlePointer(wm, window, viewConfiguration.touchSlop, viewConfiguration.longPressTimeoutMillis, onCursorTap)
}

private fun XdgToplevel.hitTest(
    x: Float,
    y: Float,
) = renderer?.hitTest(x, y)

private suspend fun PointerInputScope.handlePointer(
    wm: WindowManager,
    window: XdgToplevel,
    touchSlop: Float,
    longPressMs: Long,
    onCursorTap: () -> Unit,
) = awaitPointerEventScope {
    var mouseButtons = 0
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: continue
            if (change.type == PointerType.Mouse) {
                mouseButtons = handleMouse(wm, window, event, mouseButtons)
                change.consume()
                continue
            }
            if (event.type != PointerEventType.Press || change.isConsumed) continue

            val start = change.position
            val hit = window.hitTest(start.x, start.y)
            change.consume()
            if (!wm.onPress(window, hit) || hit == null) continue

            if (change.type == PointerType.Stylus && event.buttons.isSecondaryPressed) {
                wm.click(hit, BTN_RIGHT)
                continue
            }

            // foot turns hold-and-drag into selection.
            if (wm.wantsTouch(hit.surface)) {
                val active = LinkedHashMap<Long, SurfaceHit>()
                val primaryId = change.id.value.toInt()
                active[change.id.value] = hit
                wm.touchDown(hit, primaryId)
                var moved = false
                var tapped = false
                try {
                    while (active.isNotEmpty()) {
                        val next = awaitPointerEvent()
                        for (c in next.changes) {
                            if (c.isConsumed) {
                                wm.touchCancel()
                                active.clear()
                                break
                            }
                            val pid = c.id.value
                            if (c.pressed && pid !in active) {
                                val extraHit = window.hitTest(c.position.x, c.position.y)
                                if (extraHit != null) {
                                    active[pid] = extraHit
                                    wm.touchDown(extraHit, pid.toInt())
                                    moved = true
                                }
                                c.consume()
                                continue
                            }
                            val owned = active[pid] ?: continue
                            c.consume()
                            if (!c.pressed) {
                                active.remove(pid)
                                wm.touchUp(pid.toInt())
                                if (active.isEmpty() && pid == change.id.value) {
                                    tapped = !moved && c.uptimeMillis - change.uptimeMillis < longPressMs
                                }
                            } else {
                                if (pid == change.id.value && (c.position - start).getDistance() > touchSlop) moved = true
                                val d = (c.position - start) / owned.scale
                                wm.touchMotion(pid.toInt(), owned.x + d.x, owned.y + d.y)
                            }
                        }
                    }
                } finally {
                    if (active.isNotEmpty()) {
                        wm.touchCancel()
                        active.clear()
                    }
                }
                if (tapped && wm.onTextCursorRow(hit)) onCursorTap()
                continue
            }

            var scrolling = false
            var longPressed = false
            var last = start
            try {
                while (true) {
                    val next =
                        if (!scrolling && !longPressed) {
                            withTimeoutOrNull(longPressMs) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                    if (next == null) {
                        longPressed = true
                        wm.click(hit, BTN_RIGHT)
                        continue
                    }
                    val c = next.changes.firstOrNull { it.id == change.id } ?: break
                    if (c.isConsumed) {
                        if (scrolling) wm.scrollStop()
                        break
                    }
                    c.consume()
                    if (!c.pressed) {
                        if (scrolling) {
                            wm.scrollStop()
                            scrolling = false
                        } else if (!longPressed) {
                            wm.click(hit, BTN_LEFT)
                            if (wm.onTextCursorRow(hit)) onCursorTap()
                        }
                        break
                    }
                    if (!scrolling && !longPressed && (c.position - start).getDistance() > touchSlop) {
                        scrolling = true
                        wm.pointerMove(hit)
                    }
                    if (scrolling) {
                        val d = c.position - last
                        wm.scroll(-d.x / hit.scale, -d.y / hit.scale, AXIS_SOURCE_FINGER)
                    }
                    last = c.position
                }
            } finally {
                if (scrolling) wm.scrollStop()
            }
        }
    } finally {
        releaseMouseButtons(wm, mouseButtons)
    }
}

private fun releaseMouseButtons(
    wm: WindowManager,
    buttons: Int,
) {
    for ((bit, code) in BUTTONS) {
        if (buttons and bit != 0) wm.pointerButton(code, false)
    }
}

internal fun touchpadScroll(
    latest: Offset,
    batched: List<Offset>,
    scale: Float,
) = batched.fold(latest, Offset::plus) / scale

private fun handleMouse(
    wm: WindowManager,
    window: XdgToplevel,
    event: PointerEvent,
    previousButtons: Int,
): Int {
    val change = event.changes.first()
    when (event.type) {
        PointerEventType.Exit -> {
            wm.pointerMove(null)
            return previousButtons
        }
        PointerEventType.Scroll -> {
            val d = change.scrollDelta
            wm.scroll(d.x * WHEEL_STEP, d.y * WHEEL_STEP, AXIS_SOURCE_WHEEL, d.y.roundToInt())
            return previousButtons
        }
        PointerEventType.PanStart -> {
            wm.pointerMove(window.hitTest(change.position.x, change.position.y))
            return previousButtons
        }
        PointerEventType.PanMove -> {
            val scale = window.hitTest(change.position.x, change.position.y)?.scale ?: 1f
            val d = touchpadScroll(change.panOffset, change.historical.map { it.panOffset }, scale)
            wm.scroll(d.x, d.y, AXIS_SOURCE_FINGER)
            return previousButtons
        }
        PointerEventType.PanEnd -> {
            wm.scrollStop()
            return previousButtons
        }
        else -> Unit
    }
    val hit: SurfaceHit? = window.hitTest(change.position.x, change.position.y)
    val buttons =
        (if (event.buttons.isPrimaryPressed) 1 else 0) or
            (if (event.buttons.isSecondaryPressed) 2 else 0) or
            (if (event.buttons.isTertiaryPressed) 4 else 0)
    val pressed = buttons and previousButtons.inv()
    if (pressed != 0 && !wm.onPress(window, hit)) return buttons
    if (previousButtons == 0 || wm.server.input.pointerFocus == hit?.surface) wm.pointerMove(hit)
    for ((bit, code) in BUTTONS) {
        if (pressed and bit != 0) wm.pointerButton(code, true)
        if (previousButtons and bit != 0 && buttons and bit == 0) wm.pointerButton(code, false)
    }
    return buttons
}

private val BUTTONS = listOf(1 to BTN_LEFT, 2 to BTN_RIGHT, 4 to BTN_MIDDLE)
