package dev.omalauncher.widgets.runtime

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.IntentFilter
import dev.omalauncher.system.CapabilityFact
import dev.omalauncher.system.CapabilityProvider
import dev.omalauncher.system.CapabilityReason
import dev.omalauncher.system.CapabilityState
import dev.omalauncher.system.broadcasts
import kotlinx.coroutines.flow.Flow

internal fun airPodsFact(
    supported: Boolean,
    granted: Boolean,
    enabled: () -> Boolean,
): CapabilityFact =
    when {
        !supported -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.OS)
        !granted -> CapabilityFact(CapabilityState.BLOCKED, CapabilityReason.PERMISSION)
        !enabled() -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF)
        else -> CapabilityFact.AVAILABLE
    }

class AirPodsCapability(
    private val context: Context,
    private val airpods: AirPods,
) : CapabilityProvider {
    override fun read(): CapabilityFact = airPodsFact(airpods.supported, airpods.granted) { airpods.enabled }

    override fun changes(): Flow<Unit> = context.broadcasts(IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
}
