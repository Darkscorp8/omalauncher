package dev.omalauncher.system

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.IdentityHashMap

enum class SurfaceKind {
    HOME,
    DRAWER,
    PANEL,
    OVERLAY,
    TEXT_FIELD,
    EMBEDDED_TERMINAL,
    EMBEDDED_BROWSER,
    LINUX_WINDOW,
    TERMINAL_WINDOW,
    OWL_APP,
}

data class FocusTarget(
    val id: Any,
    val kind: SurfaceKind,
    val generation: Long,
    val isEligible: () -> Boolean = { true },
    val requestFocus: () -> Boolean = { false },
)

data class FocusSnapshot(
    val scopeId: Any,
    val displayId: Int,
    val kind: SurfaceKind,
    val targetId: Any?,
    val generation: Long,
)

class OverlayFrame(
    val id: Long,
    val kind: SurfaceKind,
    val traps: Boolean,
    val opener: FocusTarget?,
    var enter: (first: Boolean) -> Boolean = { false },
) {
    var focused: Boolean = false
    var back: FocusTarget? = null
}

data class OverlayRestore(
    val expectedGeneration: Long,
    val opener: FocusTarget?,
    val under: OverlayFrame?,
)

class FocusScope(
    val id: Any,
    val displayId: Int,
) {
    var generation: Long = 0L
        private set

    var windowFocused: Boolean = false
    var rootFocused: Boolean = false
    var droppedAt: Long = -1L
    var passingAt: Long = -1L
    var waitingPass: Boolean = false

    var activeTarget: FocusTarget? = null
        private set

    val overlays = mutableListOf<OverlayFrame>()

    fun nextGeneration(): Long = ++generation

    fun recordTarget(
        id: Any,
        kind: SurfaceKind,
        isEligible: () -> Boolean = { true },
        requestFocus: () -> Boolean = { false },
    ): Long {
        val current = activeTarget
        if (current != null && current.id === id && current.kind == kind) {
            activeTarget = current.copy(isEligible = isEligible, requestFocus = requestFocus)
            return current.generation
        }
        val gen = nextGeneration()
        activeTarget = FocusTarget(id, kind, gen, isEligible, requestFocus)
        return gen
    }

    fun clearTarget(id: Any): Boolean {
        if (activeTarget?.id !== id) return false
        activeTarget = null
        nextGeneration()
        return true
    }

    fun pushOverlay(
        kind: SurfaceKind,
        traps: Boolean,
        enters: Boolean,
        enter: (Boolean) -> Boolean,
    ): OverlayFrame {
        val gen = nextGeneration()
        val under = overlays.lastOrNull()
        val opener = activeTarget?.takeIf { enters && (under?.focused ?: rootFocused) && it.isEligible() }
        return OverlayFrame(gen, kind, traps, opener, enter).also { overlays += it }
    }

    fun popOverlay(
        frame: OverlayFrame,
        restoreNow: Boolean,
    ): OverlayRestore? {
        val wasTop = overlays.lastOrNull() === frame
        if (!overlays.remove(frame)) return null
        val gen = nextGeneration()
        val under = overlays.lastOrNull()
        val opener = frame.opener
        if (under != null && opener != null) under.back = opener
        if (!wasTop || !restoreNow) return null
        return OverlayRestore(gen, opener, under)
    }

    fun restoreOverlay(restore: OverlayRestore): Boolean {
        if (generation != restore.expectedGeneration) return false
        val opener = restore.opener
        if (opener != null && opener.isEligible() && opener.requestFocus()) {
            activeTarget = opener
            return true
        }
        val under = restore.under
        if (under != null && under in overlays && under.enter(true)) return true
        return false
    }

    fun beginPass(at: Long): Long {
        passingAt = at
        return nextGeneration()
    }

    fun finishPass(
        at: Long,
        expectedGeneration: Long,
        isKeyboard: Boolean,
        requestFallback: () -> Boolean,
    ) {
        if (passingAt == at) passingAt = -1L
        if (generation != expectedGeneration) return
        if (!isKeyboard) return
        if (droppedAt >= at && !requestFallback()) waitingPass = true
    }

    fun consumeWaitingPass(
        expectedGeneration: Long,
        request: () -> Boolean,
    ): Boolean {
        if (generation != expectedGeneration || !waitingPass) return false
        if (!request()) return false
        waitingPass = false
        return true
    }

    fun snapshot(): FocusSnapshot {
        val top = overlays.lastOrNull()
        val kind = activeTarget?.kind ?: top?.kind ?: SurfaceKind.HOME
        return FocusSnapshot(id, displayId, kind, activeTarget?.id, generation)
    }
}

class FocusRegistry {
    private val scopes = IdentityHashMap<Any, FocusScope>()
    private val displayOwners = HashMap<Int, Any>()

    var platformOwner: Any? = null
        private set

    var waylandOwner: Any? = null
        private set

    var keyboardOwner: Any? = null
        private set

    private val _changes = MutableStateFlow<FocusSnapshot?>(null)
    val changes: StateFlow<FocusSnapshot?> = _changes.asStateFlow()

    fun scope(
        id: Any,
        displayId: Int = 0,
    ): FocusScope = scopes.getOrPut(id) { FocusScope(id, displayId) }

    fun existingScope(id: Any): FocusScope? = scopes[id]

    fun claimWindowFocus(
        scopeId: Any,
        displayId: Int = 0,
        kind: SurfaceKind = SurfaceKind.HOME,
        targetId: Any? = null,
    ): FocusScope {
        val s = scope(scopeId, displayId)
        s.windowFocused = true
        platformOwner = scopeId
        displayOwners[displayId] = scopeId
        if (targetId != null) s.recordTarget(targetId, kind)
        notifyChange(s)
        return s
    }

    fun releaseWindowFocus(scopeId: Any) {
        val s = scopes[scopeId] ?: return
        s.windowFocused = false
        if (platformOwner === scopeId) {
            platformOwner = scopes.values.firstOrNull { it.windowFocused }?.id
            _changes.value = activeSurface()
        }
    }

    fun claimWaylandFocus(
        scopeId: Any,
        displayId: Int = 0,
        targetId: Any? = null,
    ) {
        val s = scope(scopeId, displayId)
        waylandOwner = scopeId
        if (targetId != null) s.recordTarget(targetId, SurfaceKind.LINUX_WINDOW)
        notifyChange(s)
    }

    fun canClearWaylandFocus(callerScopeId: Any): Boolean {
        val owner = waylandOwner ?: return true
        if (owner === callerScopeId) return true
        return scopes[owner]?.windowFocused != true
    }

    fun releaseWaylandFocus(callerScopeId: Any): Boolean {
        val owner = waylandOwner ?: return true
        if (owner !== callerScopeId && scopes[owner]?.windowFocused == true) return false
        waylandOwner = null
        return true
    }

    fun claimKeyboard(scopeId: Any) {
        keyboardOwner = scopeId
    }

    fun canReleaseKeyboard(callerScopeId: Any): Boolean {
        val owner = keyboardOwner ?: return true
        if (owner === callerScopeId) return true
        return scopes[owner]?.windowFocused != true
    }

    fun releaseKeyboard(callerScopeId: Any): Boolean {
        if (!canReleaseKeyboard(callerScopeId)) return false
        keyboardOwner = null
        return true
    }

    fun detachScope(scopeId: Any) {
        val removed = scopes.remove(scopeId) ?: return
        removed.windowFocused = false
        removed.nextGeneration()
        if (displayOwners[removed.displayId] === scopeId) displayOwners.remove(removed.displayId)
        if (platformOwner === scopeId) platformOwner = scopes.values.firstOrNull { it.windowFocused }?.id
        if (waylandOwner === scopeId) waylandOwner = null
        if (keyboardOwner === scopeId) keyboardOwner = null
        _changes.value = activeSurface()
    }

    fun detachDisplay(displayId: Int) {
        val toRemove = scopes.values.filter { it.displayId == displayId }.map { it.id }
        displayOwners.remove(displayId)
        toRemove.forEach(::detachScope)
    }

    fun activeSurface(displayId: Int? = null): FocusSnapshot? {
        val id = if (displayId != null) displayOwners[displayId] else platformOwner
        return id?.let { scopes[it]?.snapshot() }
    }

    fun captureState(): List<FocusSnapshot> = scopes.values.map { it.snapshot() }

    fun handoff(
        fromScopeId: Any,
        toScopeId: Any,
        toDisplayId: Int,
        kind: SurfaceKind,
        targetId: Any?,
    ): Long {
        scopes[fromScopeId]?.let { from ->
            if (targetId != null) from.clearTarget(targetId)
        }
        val to = claimWindowFocus(toScopeId, toDisplayId, kind, targetId)
        if (waylandOwner === fromScopeId) waylandOwner = toScopeId
        if (keyboardOwner === fromScopeId) keyboardOwner = toScopeId
        return to.generation
    }

    fun notifyChange(scope: FocusScope) {
        _changes.value = scope.snapshot()
    }
}

object FocusOwners {
    val registry = FocusRegistry()
}
