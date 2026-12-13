package dev.omalauncher.system

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.roundToInt

fun defaultRefreshMilliHz(context: Context): Int {
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 60_000
    return (display.mode.refreshRate * 1000).roundToInt()
}

internal fun externalDisplayFact(connected: Boolean): CapabilityFact =
    if (connected) CapabilityFact.AVAILABLE else CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NOT_CONNECTED)

class ExternalDisplayCapability(
    private val context: Context,
) : CapabilityProvider {
    private val displays get() = context.getSystemService(DisplayManager::class.java)

    override fun read(): CapabilityFact = externalDisplayFact(displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).isNotEmpty())

    override fun changes(): Flow<Unit> =
        callbackFlow {
            val listener =
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) {
                        trySend(Unit)
                    }

                    override fun onDisplayRemoved(displayId: Int) {
                        trySend(Unit)
                    }

                    override fun onDisplayChanged(displayId: Int) {
                        trySend(Unit)
                    }
                }
            displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
            awaitClose { displays.unregisterDisplayListener(listener) }
        }
}
