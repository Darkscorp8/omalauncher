package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

class ScreenLock : AccessibilityService() {
    @MainThread
    override fun onServiceConnected() {
        connected = this
    }

    @MainThread
    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        return super.onUnbind(intent)
    }

    @MainThread
    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        private var connected by mutableStateOf<ScreenLock?>(null)

        @Volatile private var declaredHere: Boolean? = null

        val on: Boolean get() = connected != null

        fun declared(context: Context): Boolean =
            declaredHere ?: runCatching { context.packageManager.getServiceInfo(ComponentName(context, ScreenLock::class.java), 0) }.isSuccess.also { declaredHere = it }

        @MainThread
        fun lock(): Boolean = perform(GLOBAL_ACTION_LOCK_SCREEN)

        @MainThread
        fun perform(action: Int): Boolean = connected?.performGlobalAction(action) == true

        fun settings(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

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
    override fun read(): CapabilityFact = screenLockFact(ScreenLock.declared(context), ScreenLock.on)

    override fun changes(): Flow<Unit> = snapshotFlow { ScreenLock.on }.drop(1).map { }
}
