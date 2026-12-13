package dev.omalauncher.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executor

data class PowerReading(
    val powerSave: Boolean,
    val thermal: Int,
    val charging: Boolean,
    val batteryLow: Boolean,
) {
    val savingFrames: Boolean get() = powerSave || thermal >= PowerManager.THERMAL_STATUS_SEVERE
}

interface PowerSource {
    fun read(): PowerReading

    fun watch(onChange: () -> Unit): AutoCloseable
}

class PowerState internal constructor(
    private val source: PowerSource,
) {
    constructor(context: Context) : this(AndroidPowerSource(context))

    private val reading = MutableStateFlow(source.read())

    val state: StateFlow<PowerReading> = reading.asStateFlow()

    init {
        source.watch { reading.value = source.read() }
    }
}

private class AndroidPowerSource(
    private val context: Context,
) : PowerSource {
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)

    private val lowLevel: Int by lazy {
        @Suppress("DiscouragedApi")
        val id = Resources.getSystem().getIdentifier("config_lowBatteryWarningLevel", "integer", "android")
        (if (id != 0) runCatching { Resources.getSystem().getInteger(id) }.getOrNull() else null) ?: 15
    }

    override fun read() =
        PowerReading(
            powerSave = power.isPowerSaveMode,
            thermal = power.currentThermalStatus,
            charging = battery.isCharging,
            batteryLow = batteryLow(),
        )

    private fun batteryLow(): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return level >= 0 && scale > 0 && level * 100 / scale <= lowLevel
    }

    override fun watch(onChange: () -> Unit): AutoCloseable {
        val filter =
            IntentFilter().apply {
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_BATTERY_OKAY)
            }
        val receiver = context.registerNotExported(filter) { onChange() }
        val main = Handler(Looper.getMainLooper())
        val listener = PowerManager.OnThermalStatusChangedListener { onChange() }
        power.addThermalStatusListener(Executor { main.post(it) }, listener)
        return AutoCloseable {
            context.unregisterReceiver(receiver)
            power.removeThermalStatusListener(listener)
        }
    }
}
