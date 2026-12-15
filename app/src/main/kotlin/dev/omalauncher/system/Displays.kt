package dev.omalauncher.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import dev.omalauncher.wayland.OutputInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.roundToInt

data class DisplayCandidate(
    val displayId: Int,
    val isValid: Boolean,
    val isPrivate: Boolean,
    val isOff: Boolean,
    val launchAllowed: Boolean,
)

internal fun selectExternalDisplayId(candidates: List<DisplayCandidate>): Int? =
    candidates.firstOrNull {
        it.displayId != Display.DEFAULT_DISPLAY &&
            it.isValid &&
            !it.isPrivate &&
            !it.isOff &&
            it.launchAllowed
    }?.displayId

internal fun outputInfoFromMetrics(
    displayId: Int,
    name: String,
    widthPx: Int,
    heightPx: Int,
    density: Float,
    xdpi: Float,
    refreshMilliHz: Int,
): OutputInfo {
    val safeDensity = density.takeIf { it > 0f } ?: 1f
    val safeXdpi = xdpi.takeIf { it > 0f } ?: 160f
    val mmPerPx = 25.4f / safeXdpi
    val scale = safeDensity.toInt().coerceIn(1, 4)
    val fractionalScale = (safeDensity * 120f).roundToInt().coerceIn(120, 480)
    return OutputInfo(
        widthPx = widthPx.coerceAtLeast(1),
        heightPx = heightPx.coerceAtLeast(1),
        scale = scale,
        physicalWidthMm = (widthPx * mmPerPx).toInt().coerceAtLeast(1),
        physicalHeightMm = (heightPx * mmPerPx).toInt().coerceAtLeast(1),
        refreshMilliHz = refreshMilliHz.coerceAtLeast(1_000),
        displayId = displayId,
        name = name.ifBlank { "Display" },
        fractionalScale = fractionalScale,
    )
}

fun defaultRefreshMilliHz(context: Context): Int {
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 60_000
    return (display.mode.refreshRate * 1000).roundToInt()
}

fun collectWaylandOutputs(context: Context): List<OutputInfo> {
    val defaultMetrics = context.resources.displayMetrics
    val defaultOutput =
        outputInfoFromMetrics(
            displayId = Display.DEFAULT_DISPLAY,
            name = "Display",
            widthPx = defaultMetrics.widthPixels,
            heightPx = defaultMetrics.heightPixels,
            density = defaultMetrics.density,
            xdpi = defaultMetrics.xdpi,
            refreshMilliHz = defaultRefreshMilliHz(context),
        )
    val dm = context.getSystemService(DisplayManager::class.java) ?: return listOf(defaultOutput)
    val extras =
        dm.displays
            .filter {
                it.displayId != Display.DEFAULT_DISPLAY &&
                    it.isValid &&
                    (it.flags and Display.FLAG_PRIVATE) == 0 &&
                    it.state != Display.STATE_OFF
            }
            .map { display -> outputForSecondaryDisplay(context, display, defaultMetrics) }
    return listOf(defaultOutput) + extras
}

private fun outputForSecondaryDisplay(
    context: Context,
    display: Display,
    fallback: DisplayMetrics,
): OutputInfo {
    val metrics =
        runCatching { context.createDisplayContext(display).resources.displayMetrics }
            .getOrDefault(fallback)
    val mode = display.mode
    val widthPx = metrics.widthPixels.takeIf { it > 0 } ?: mode.physicalWidth
    val heightPx = metrics.heightPixels.takeIf { it > 0 } ?: mode.physicalHeight
    val refresh = (mode.refreshRate * 1000f).roundToInt()
    val name = display.name?.takeIf { it.isNotBlank() } ?: "Display ${display.displayId}"
    return outputInfoFromMetrics(
        displayId = display.displayId,
        name = name,
        widthPx = widthPx,
        heightPx = heightPx,
        density = metrics.density,
        xdpi = metrics.xdpi,
        refreshMilliHz = refresh,
    )
}

fun findLaunchDisplayId(
    context: Context,
    intent: Intent,
): Int? {
    val dm = context.getSystemService(DisplayManager::class.java) ?: return null
    val am = context.getSystemService(ActivityManager::class.java) ?: return null
    val candidates =
        dm.displays.map { d ->
            val allowed =
                d.displayId != Display.DEFAULT_DISPLAY &&
                    d.isValid &&
                    (d.flags and Display.FLAG_PRIVATE) == 0 &&
                    d.state != Display.STATE_OFF &&
                    runCatching { am.isActivityStartAllowedOnDisplay(context, d.displayId, intent) }.getOrDefault(false)
            DisplayCandidate(
                displayId = d.displayId,
                isValid = d.isValid,
                isPrivate = (d.flags and Display.FLAG_PRIVATE) != 0,
                isOff = d.state == Display.STATE_OFF,
                launchAllowed = allowed,
            )
        }
    return selectExternalDisplayId(candidates)
}

fun isDisplayAvailable(
    context: Context,
    displayId: Int,
): Boolean {
    if (displayId == Display.DEFAULT_DISPLAY) return true
    val dm = context.getSystemService(DisplayManager::class.java) ?: return false
    val d = dm.getDisplay(displayId) ?: return false
    return d.isValid && (d.flags and Display.FLAG_PRIVATE) == 0 && d.state != Display.STATE_OFF
}

fun availableExternalDisplayId(context: Context): Int? {
    val dm = context.getSystemService(DisplayManager::class.java) ?: return null
    return dm.displays.firstOrNull {
        it.displayId != Display.DEFAULT_DISPLAY &&
            it.isValid &&
            (it.flags and Display.FLAG_PRIVATE) == 0 &&
            it.state != Display.STATE_OFF
    }?.displayId
}

internal fun externalDisplayFact(connected: Boolean): CapabilityFact =
    if (connected) CapabilityFact.AVAILABLE else CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NOT_CONNECTED)

class ExternalDisplayCapability(
    private val context: Context,
) : CapabilityProvider {
    private val displays get() = context.getSystemService(DisplayManager::class.java)

    override fun read(): CapabilityFact =
        externalDisplayFact(
            displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).isNotEmpty() ||
                displays.displays.any {
                    it.displayId != Display.DEFAULT_DISPLAY &&
                        it.isValid &&
                        (it.flags and Display.FLAG_PRIVATE) == 0 &&
                        it.state != Display.STATE_OFF
                },
        )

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
