package dev.omalauncher.linux

import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.system.CapabilityFact
import dev.omalauncher.system.CapabilityProvider
import dev.omalauncher.system.CapabilityReason
import dev.omalauncher.system.CapabilityState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

internal fun linuxFact(
    state: LinuxState,
    stopped: Boolean,
): CapabilityFact =
    when (state) {
        LinuxState.Checking -> CapabilityFact(CapabilityState.UNKNOWN, CapabilityReason.CHECKING)
        LinuxState.NotInstalled -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NOT_INSTALLED)
        is LinuxState.Installing, LinuxState.Removing -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.BUSY)
        is LinuxState.Failed -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.FAILED)
        LinuxState.Installed -> if (stopped) CapabilityFact(CapabilityState.DISABLED, CapabilityReason.STOPPED) else CapabilityFact.AVAILABLE
    }

class LinuxCapability(
    private val bootstrap: Bootstrap,
    private val stopped: () -> Boolean,
    private val stoppedChanges: Flow<Boolean>,
) : CapabilityProvider {
    override fun read(): CapabilityFact = linuxFact(bootstrap.state.value, stopped())

    override fun changes(): Flow<Unit> = merge(bootstrap.state.map { }, stoppedChanges.map { })
}

internal fun gpuFact(
    supported: Boolean,
    active: Boolean,
    working: Boolean,
): CapabilityFact =
    when {
        !supported -> CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.NO_HARDWARE)
        active -> CapabilityFact.AVAILABLE
        working -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.BUSY)
        else -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF)
    }

class GpuCapability(
    private val gpu: Gpu,
) : CapabilityProvider {
    override fun read(): CapabilityFact = gpuFact(gpu.supported, gpu.active, gpu.state is JobState.Working)

    override fun changes(): Flow<Unit> = snapshotFlow { Triple(gpu.active, gpu.state, gpu.wanted) }.map { }
}
