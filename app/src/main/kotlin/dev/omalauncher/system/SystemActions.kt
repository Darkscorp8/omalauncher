package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import android.content.Context
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.ScreenAgent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

enum class SystemAction(
    val wire: String,
    val globalAction: Int,
) {
    SHADE("shade", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS),
    QUICK_SETTINGS("quick-settings", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS),
    RECENTS("recents", AccessibilityService.GLOBAL_ACTION_RECENTS),
    POWER("power", AccessibilityService.GLOBAL_ACTION_POWER_DIALOG),
    ;

    companion object {
        fun named(wire: String): SystemAction? = entries.firstOrNull { it.wire == wire }
    }
}

fun screenLockFact(
    declared: Boolean,
    on: Boolean,
): CapabilityFact =
    when {
        !declared -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.BUILD)
        !on -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF)
        else -> CapabilityFact.AVAILABLE
    }

class ScreenLockCapability(
    private val context: Context,
) : CapabilityProvider {
    override fun read(): CapabilityFact = screenLockFact(ScreenAgent.declared(context), ScreenAgent.on)

    override fun changes(): Flow<Unit> = snapshotFlow { ScreenAgent.on }.drop(1).map { }
}
