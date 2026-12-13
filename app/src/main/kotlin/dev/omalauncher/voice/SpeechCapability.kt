package dev.omalauncher.voice

import android.Manifest
import android.content.Context
import dev.omalauncher.system.CapabilityFact
import dev.omalauncher.system.CapabilityProvider
import dev.omalauncher.system.CapabilityReason
import dev.omalauncher.system.CapabilityState
import dev.omalauncher.system.hasPermission
import dev.omalauncher.system.packageChanges
import kotlinx.coroutines.flow.Flow

internal fun speechFact(
    hasRecognizer: Boolean,
    micGranted: Boolean,
): CapabilityFact =
    when {
        !hasRecognizer -> CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NO_SERVICE)
        !micGranted -> CapabilityFact(CapabilityState.BLOCKED, CapabilityReason.PERMISSION)
        else -> CapabilityFact.AVAILABLE
    }

class SpeechCapability(
    private val context: Context,
) : CapabilityProvider {
    override fun read(): CapabilityFact = speechFact(Speech.available(context), context.hasPermission(Manifest.permission.RECORD_AUDIO))

    override fun changes(): Flow<Unit> = context.packageChanges()
}
