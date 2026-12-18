package dev.omalauncher.ui

import dev.omalauncher.system.FocusRegistry
import dev.omalauncher.system.FocusSnapshot
import dev.omalauncher.system.SurfaceKind
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import java.util.ArrayDeque

enum class RoutingDecision {
    HANDLED,
    PASS_THROUGH,
    CANCELLED,
}

enum class InputSequenceKind {
    KEY,
    POINTER,
    LIFECYCLE,
}

data class RouteTraceEntry(
    val sequenceKind: InputSequenceKind,
    val action: String,
    val surfaceKind: SurfaceKind,
    val deviceId: Int,
    val toolType: Int,
    val decision: RoutingDecision,
    val reason: String,
)

data class KeyRouteRequest(
    val scopeId: Any,
    val displayId: Int,
    val deviceId: Int,
    val keyCode: Int,
    val action: Int,
    val repeatCount: Int = 0,
    val metaState: Int = 0,
    val isMetaPressed: Boolean = false,
    val isCtrlPressed: Boolean = false,
    val isAltPressed: Boolean = false,
    val isGamepadButton: Boolean = false,
    val isPrintingKey: Boolean = false,
    val isCanceled: Boolean = false,
    val imeComposing: Boolean = false,
    val event: KeyEvent? = null,
) {
    companion object {
        fun from(
            scopeId: Any,
            displayId: Int,
            event: KeyEvent,
            imeComposing: Boolean = false,
        ): KeyRouteRequest =
            KeyRouteRequest(
                scopeId = scopeId,
                displayId = displayId,
                deviceId = event.deviceId,
                keyCode = event.keyCode,
                action = event.action,
                repeatCount = event.repeatCount,
                metaState = event.metaState,
                isMetaPressed = event.isMetaPressed,
                isCtrlPressed = event.isCtrlPressed,
                isAltPressed = event.isAltPressed,
                isGamepadButton = KeyEvent.isGamepadButton(event.keyCode),
                isPrintingKey = event.isPrintingKey,
                isCanceled = event.isCanceled,
                imeComposing = imeComposing,
                event = event,
            )
    }
}

data class KeySequenceOwner(
    val deviceId: Int,
    val keyCode: Int,
    val scopeId: Any,
    val surfaceKind: SurfaceKind,
    val generation: Long,
    val handledByGuest: Boolean,
    var cancelled: Boolean = false,
)

data class PointerSequence(
    val deviceId: Int,
    val pointerId: Int,
    val toolType: Int,
    val scopeId: Any,
    val surfaceKind: SurfaceKind,
    val generation: Long,
    var x: Float,
    var y: Float,
    var pressure: Float = 1f,
    var metaState: Int = 0,
    var active: Boolean = true,
    var cancelled: Boolean = false,
)

private data class KeyId(
    val deviceId: Int,
    val keyCode: Int,
)

private data class PointerIdKey(
    val deviceId: Int,
    val pointerId: Int,
)

class InputRouter(
    private val focus: FocusRegistry,
    private val keyboard: KeyboardBridge? = null,
    private val maxTraceEntries: Int = DEFAULT_TRACE_LIMIT,
) {
    private val activeKeys = HashMap<KeyId, KeySequenceOwner>()
    private val activePointers = HashMap<PointerIdKey, PointerSequence>()
    private val trace = ArrayDeque<RouteTraceEntry>(maxTraceEntries)

    fun resolveSurface(
        scopeId: Any,
        displayId: Int,
    ): FocusSnapshot {
        val scope = focus.existingScope(scopeId)
        if (scope != null) return scope.snapshot()
        return focus.activeSurface(displayId) ?: FocusSnapshot(scopeId, displayId, SurfaceKind.HOME, null, 0L)
    }

    fun routeKey(
        request: KeyRouteRequest,
        isGuestActive: () -> Boolean = { false },
        onShortcut: (Int) -> Boolean = { false },
        onAltShortcut: (Int) -> Boolean = { false },
        onGuestKey: (KeyRouteRequest) -> Boolean = { req -> req.event?.let { keyboard?.handle(it) } == true },
        onFocusRecovery: () -> Boolean = { false },
    ): RoutingDecision {
        val surface = resolveSurface(request.scopeId, request.displayId)
        val kind = surface.kind
        val actionLabel =
            when (request.action) {
                KeyEvent.ACTION_DOWN -> if (request.repeatCount > 0) "REPEAT" else "DOWN"
                KeyEvent.ACTION_UP -> "UP"
                else -> "OTHER"
            }

        if (request.keyCode in platformReservedKeys) {
            return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "platform_reserved")
        }

        val keyId = KeyId(request.deviceId, request.keyCode)

        if (request.action == KeyEvent.ACTION_UP) {
            val owner = activeKeys.remove(keyId)
            if (owner != null && (owner.cancelled || request.isCanceled)) {
                return record(InputSequenceKind.KEY, "CANCEL", kind, request.deviceId, 0, RoutingDecision.CANCELLED, "cancelled_key_up")
            }
            if (owner != null && (owner.scopeId !== request.scopeId || owner.generation != surface.generation)) {
                if (owner.handledByGuest) keyboard?.releaseDevice(request.deviceId)
                return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.CANCELLED, "focus_changed_up")
            }
            if (owner?.handledByGuest == true) {
                onGuestKey(request)
                return record(InputSequenceKind.KEY, actionLabel, owner.surfaceKind, request.deviceId, 0, RoutingDecision.HANDLED, "guest_key_up")
            }
            if (request.keyCode == KeyEvent.KEYCODE_BACK) {
                return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "platform_back")
            }
            return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "native_key_up")
        }

        if (request.keyCode == KeyEvent.KEYCODE_BACK) {
            return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "platform_back")
        }

        if (request.action == KeyEvent.ACTION_DOWN && request.repeatCount > 0) {
            val owner = activeKeys[keyId]
            if (owner != null) {
                if (owner.cancelled || owner.scopeId !== request.scopeId || owner.generation != surface.generation) {
                    return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.CANCELLED, "repeat_cancelled")
                }
                if (owner.handledByGuest) {
                    onGuestKey(request)
                    return record(
                        InputSequenceKind.KEY,
                        actionLabel,
                        owner.surfaceKind,
                        request.deviceId,
                        0,
                        RoutingDecision.HANDLED,
                        if (request.isGamepadButton) "gamepad_repeat" else "guest_repeat",
                    )
                }
                return record(InputSequenceKind.KEY, actionLabel, owner.surfaceKind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "native_repeat")
            }
        }

        if (request.action == KeyEvent.ACTION_DOWN) {
            if ((request.isMetaPressed && onShortcut(request.keyCode)) ||
                (request.isAltPressed && !request.isCtrlPressed && onAltShortcut(request.keyCode))
            ) {
                return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.HANDLED, "shortcut")
            }
            if (request.imeComposing || kind == SurfaceKind.TEXT_FIELD || kind == SurfaceKind.EMBEDDED_BROWSER) {
                activeKeys[keyId] = KeySequenceOwner(request.deviceId, request.keyCode, request.scopeId, kind, surface.generation, handledByGuest = false)
                return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "text_composition")
            }
            if ((kind in guestSurfaces || isGuestActive()) && onGuestKey(request)) {
                activeKeys[keyId] = KeySequenceOwner(request.deviceId, request.keyCode, request.scopeId, kind, surface.generation, handledByGuest = true)
                return record(
                    InputSequenceKind.KEY,
                    actionLabel,
                    kind,
                    request.deviceId,
                    0,
                    RoutingDecision.HANDLED,
                    if (request.isGamepadButton) "gamepad_guest" else "guest_key",
                )
            }
            if (onFocusRecovery()) {
                return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.HANDLED, "focus_recovery")
            }
            activeKeys[keyId] = KeySequenceOwner(request.deviceId, request.keyCode, request.scopeId, kind, surface.generation, handledByGuest = false)
            return record(
                InputSequenceKind.KEY,
                actionLabel,
                kind,
                request.deviceId,
                0,
                RoutingDecision.PASS_THROUGH,
                if (request.isGamepadButton) "gamepad_ui" else "ui_pass_through",
            )
        }

        return record(InputSequenceKind.KEY, actionLabel, kind, request.deviceId, 0, RoutingDecision.PASS_THROUGH, "unhandled_action")
    }

    fun beginPointer(
        deviceId: Int,
        pointerId: Int,
        toolType: Int,
        scopeId: Any,
        displayId: Int,
        x: Float,
        y: Float,
        pressure: Float = 1f,
        metaState: Int = 0,
    ): PointerSequence {
        val surface = resolveSurface(scopeId, displayId)
        val seq =
            PointerSequence(
                deviceId = deviceId,
                pointerId = pointerId,
                toolType = toolType,
                scopeId = scopeId,
                surfaceKind = surface.kind,
                generation = surface.generation,
                x = x,
                y = y,
                pressure = pressure,
                metaState = metaState,
            )
        activePointers[PointerIdKey(deviceId, pointerId)] = seq
        record(InputSequenceKind.POINTER, "DOWN", surface.kind, deviceId, toolType, RoutingDecision.HANDLED, "pointer_begin")
        return seq
    }

    fun updatePointer(
        deviceId: Int,
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float = 1f,
        metaState: Int = 0,
    ): RoutingDecision {
        val key = PointerIdKey(deviceId, pointerId)
        val seq = activePointers[key] ?: return RoutingDecision.PASS_THROUGH
        if (seq.cancelled || !seq.active) {
            seq.cancelled = true
            seq.active = false
            return record(InputSequenceKind.POINTER, "MOVE", seq.surfaceKind, deviceId, seq.toolType, RoutingDecision.CANCELLED, "pointer_invalidated")
        }
        seq.x = x
        seq.y = y
        seq.pressure = pressure
        seq.metaState = metaState
        return RoutingDecision.HANDLED
    }

    fun endPointer(
        deviceId: Int,
        pointerId: Int,
        cancelled: Boolean = false,
    ): RoutingDecision {
        val seq = activePointers.remove(PointerIdKey(deviceId, pointerId)) ?: return RoutingDecision.PASS_THROUGH
        val wasCancelled = cancelled || seq.cancelled
        seq.active = false
        seq.cancelled = wasCancelled
        val decision = if (wasCancelled) RoutingDecision.CANCELLED else RoutingDecision.HANDLED
        val reason = if (wasCancelled) "pointer_cancelled" else "pointer_end"
        return record(InputSequenceKind.POINTER, if (wasCancelled) "CANCEL" else "UP", seq.surfaceKind, deviceId, seq.toolType, decision, reason)
    }

    fun hasActivePointer(scopeId: Any? = null): Boolean =
        activePointers.values.any { it.active && !it.cancelled && (scopeId == null || it.scopeId === scopeId) }

    fun activePointerCount(scopeId: Any? = null): Int =
        activePointers.values.count { it.active && !it.cancelled && (scopeId == null || it.scopeId === scopeId) }

    fun onDeviceRemoved(deviceId: Int) {
        var cancelledAny = false
        for (entry in activeKeys.values) {
            if (entry.deviceId == deviceId && !entry.cancelled) {
                entry.cancelled = true
                cancelledAny = true
            }
        }
        for (entry in activePointers.values) {
            if (entry.deviceId == deviceId && entry.active) {
                entry.cancelled = true
                entry.active = false
                cancelledAny = true
            }
        }
        keyboard?.releaseDevice(deviceId)
        if (cancelledAny || keyboard != null) {
            record(InputSequenceKind.LIFECYCLE, "DEVICE_REMOVED", SurfaceKind.HOME, deviceId, 0, RoutingDecision.CANCELLED, "device_removed")
        }
    }

    fun onFocusLost(scopeId: Any) {
        var cancelledAny = false
        for (entry in activeKeys.values) {
            if (entry.scopeId === scopeId && !entry.cancelled) {
                entry.cancelled = true
                cancelledAny = true
            }
        }
        for (entry in activePointers.values) {
            if (entry.scopeId === scopeId && entry.active) {
                entry.cancelled = true
                entry.active = false
                cancelledAny = true
            }
        }
        keyboard?.releaseHeld()
        if (cancelledAny) {
            val kind = focus.existingScope(scopeId)?.snapshot()?.kind ?: SurfaceKind.HOME
            record(InputSequenceKind.LIFECYCLE, "FOCUS_LOSS", kind, 0, 0, RoutingDecision.CANCELLED, "focus_lost")
        }
    }

    fun onTransfer(
        fromScopeId: Any,
        toScopeId: Any,
    ) {
        onFocusLost(fromScopeId)
        val kind = focus.existingScope(toScopeId)?.snapshot()?.kind ?: SurfaceKind.HOME
        record(InputSequenceKind.LIFECYCLE, "TRANSFER", kind, 0, 0, RoutingDecision.HANDLED, "destination_transfer")
    }

    fun cancelAll(scopeId: Any? = null) {
        for (entry in activeKeys.values) {
            if (scopeId == null || entry.scopeId === scopeId) entry.cancelled = true
        }
        for (entry in activePointers.values) {
            if (scopeId == null || entry.scopeId === scopeId) {
                entry.cancelled = true
                entry.active = false
            }
        }
        if (scopeId == null) keyboard?.releaseHeld()
        record(InputSequenceKind.LIFECYCLE, "CANCEL_ALL", SurfaceKind.HOME, 0, 0, RoutingDecision.CANCELLED, "cancel_all")
    }

    fun traceSnapshot(): List<RouteTraceEntry> = trace.toList()

    private fun record(
        sequenceKind: InputSequenceKind,
        action: String,
        surfaceKind: SurfaceKind,
        deviceId: Int,
        toolType: Int,
        decision: RoutingDecision,
        reason: String,
    ): RoutingDecision {
        if (maxTraceEntries > 0) {
            if (trace.size >= maxTraceEntries) trace.removeFirst()
            trace.addLast(RouteTraceEntry(sequenceKind, action, surfaceKind, deviceId, toolType, decision, reason))
        }
        return decision
    }

    companion object {
        const val DEFAULT_TRACE_LIMIT = 64

        fun toolTypeFromMotion(event: MotionEvent, pointerIndex: Int = 0): Int =
            event.getToolType(pointerIndex)

        fun trackMotion(
            router: InputRouter,
            scopeId: Any,
            displayId: Int,
            event: MotionEvent,
        ): RoutingDecision {
            val action = event.actionMasked
            val idx = event.actionIndex
            return when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    router.beginPointer(
                        deviceId = event.deviceId,
                        pointerId = event.getPointerId(idx),
                        toolType = event.getToolType(idx),
                        scopeId = scopeId,
                        displayId = displayId,
                        x = event.getX(idx),
                        y = event.getY(idx),
                        pressure = event.getPressure(idx),
                        metaState = event.metaState,
                    )
                    RoutingDecision.HANDLED
                }
                MotionEvent.ACTION_MOVE -> {
                    var result = RoutingDecision.PASS_THROUGH
                    for (i in 0 until event.pointerCount) {
                        val d =
                            router.updatePointer(
                                deviceId = event.deviceId,
                                pointerId = event.getPointerId(i),
                                x = event.getX(i),
                                y = event.getY(i),
                                pressure = event.getPressure(i),
                                metaState = event.metaState,
                            )
                        if (d == RoutingDecision.CANCELLED) result = RoutingDecision.CANCELLED
                    }
                    result
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                    router.endPointer(event.deviceId, event.getPointerId(idx), cancelled = false)
                MotionEvent.ACTION_CANCEL -> {
                    for (i in 0 until event.pointerCount) {
                        router.endPointer(event.deviceId, event.getPointerId(i), cancelled = true)
                    }
                    RoutingDecision.CANCELLED
                }
                else -> RoutingDecision.PASS_THROUGH
            }
        }

        fun dispatchMotion(
            router: InputRouter,
            scopeId: Any,
            displayId: Int,
            event: MotionEvent,
            dispatch: (MotionEvent) -> Boolean,
        ): Boolean {
            val lifted = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP
            if (trackMotion(router, scopeId, displayId, event) != RoutingDecision.CANCELLED || !lifted) return dispatch(event)
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            try {
                dispatch(cancel)
            } finally {
                cancel.recycle()
            }
            return true
        }

        fun registerDeviceListener(
            inputManager: InputManager,
            router: InputRouter,
            handler: Handler = Handler(Looper.getMainLooper()),
        ): InputManager.InputDeviceListener {
            val listener =
                object : InputManager.InputDeviceListener {
                    override fun onInputDeviceAdded(deviceId: Int) = Unit

                    override fun onInputDeviceRemoved(deviceId: Int) {
                        router.onDeviceRemoved(deviceId)
                    }

                    override fun onInputDeviceChanged(deviceId: Int) = Unit
                }
            inputManager.registerInputDeviceListener(listener, handler)
            return listener
        }
    }
}

private val guestSurfaces =
    setOf(
        SurfaceKind.EMBEDDED_TERMINAL,
        SurfaceKind.TERMINAL_WINDOW,
        SurfaceKind.LINUX_WINDOW,
    )

private val platformReservedKeys =
    setOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_APP_SWITCH,
        KeyEvent.KEYCODE_ASSIST,
        KeyEvent.KEYCODE_VOICE_ASSIST,
        KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
        KeyEvent.KEYCODE_BRIGHTNESS_UP,
    )
