package dev.omalauncher.system

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import kotlin.math.roundToInt

fun defaultRefreshMilliHz(context: Context): Int {
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 60_000
    return (display.mode.refreshRate * 1000).roundToInt()
}
