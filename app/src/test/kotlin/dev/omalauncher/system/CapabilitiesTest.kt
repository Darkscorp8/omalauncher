package dev.omalauncher.system

import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Stage
import dev.omalauncher.linux.gpuFact
import dev.omalauncher.linux.linuxFact
import dev.omalauncher.voice.speechFact
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.airPodsFact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CapabilitiesTest {
    private val available = CapabilityFact.AVAILABLE
    private val blocked = CapabilityFact(CapabilityState.BLOCKED, CapabilityReason.PERMISSION)
    private val disabled = CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF)
    private val unsupported = CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.BUILD)

    private class Owner(
        var fact: CapabilityFact,
    ) : CapabilityProvider {
        val changed = MutableStateFlow(0)

        override fun read() = fact

        override fun changes(): Flow<Unit> = changed.map { }

        fun change(to: CapabilityFact) {
            fact = to
            changed.value++
        }
    }

    private fun registry(
        owners: Map<Capability, CapabilityProvider>,
    ) = Capabilities(owners)

    private fun everyOwner(fact: CapabilityFact) = Capability.entries.associateWith { Owner(fact) }

    @Test fun theKeysAreTheStableNames() {
        assertEquals(
            listOf("linux", "gpu", "speech", "display.external", "airpods", "location", "calendar", "calls", "sms", "system.actions", "wallpaper"),
            Capability.entries.map { it.wire },
        )
        assertEquals(Capability.EXTERNAL_DISPLAY, Capability.named("display.external"))
        assertNull(Capability.named("Linux"))
        assertNull(Capability.named("packages"))
    }

    @Test fun aRegistryNeedsOneProviderForEveryKey() {
        val owners = everyOwner(available).filterKeys { it != Capability.GPU }
        val error = assertThrows(IllegalArgumentException::class.java) { registry(owners) }
        assertTrue(error.message.orEmpty(), "gpu" in error.message.orEmpty())
    }

    @Test fun aFactWithAReasonIsNotAvailableAndAnAvailableOneHasNone() {
        assertThrows(IllegalArgumentException::class.java) { CapabilityFact(CapabilityState.DISABLED, null) }
        assertThrows(IllegalArgumentException::class.java) { CapabilityFact(CapabilityState.AVAILABLE, CapabilityReason.OFF) }
        assertEquals(CapabilityState.UNKNOWN, CapabilityFact(CapabilityState.UNKNOWN, CapabilityReason.CHECKING).state)
    }

    @Test fun linuxIsUnknownWhileItChecksNotInstalledStoppedBusyOrFailedAndAvailableOtherwise() {
        val installing = LinuxState.Installing(Stage.Packages, "step", null, emptyList())
        assertEquals(CapabilityFact(CapabilityState.UNKNOWN, CapabilityReason.CHECKING), linuxFact(LinuxState.Checking, false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NOT_INSTALLED), linuxFact(LinuxState.NotInstalled, false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.BUSY), linuxFact(installing, false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.BUSY), linuxFact(LinuxState.Removing, false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.FAILED), linuxFact(LinuxState.Failed(Stage.Packages, "x", emptyList()), false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.STOPPED), linuxFact(LinuxState.Installed, true))
        assertEquals(available, linuxFact(LinuxState.Installed, false))
    }

    @Test fun aMachineWithoutAGpuDriverIsUnsupportedAndOneWithoutTheDriverOnIsDisabled() {
        assertEquals(CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.NO_HARDWARE), gpuFact(supported = false, active = false, working = false))
        assertEquals(available, gpuFact(supported = true, active = true, working = false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF), gpuFact(supported = true, active = false, working = false))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.BUSY), gpuFact(supported = true, active = false, working = true))
    }

    @Test fun aMissingExternalDisplayIsDisabledAndAConnectedOneAvailable() {
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NOT_CONNECTED), externalDisplayFact(false))
        assertEquals(available, externalDisplayFact(true))
    }

    @Test fun speechNeedsARecognizerAndTheMicrophone() {
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.NO_SERVICE), speechFact(hasRecognizer = false, micGranted = true))
        assertEquals(blocked, speechFact(hasRecognizer = true, micGranted = false))
        assertEquals(available, speechFact(hasRecognizer = true, micGranted = true))
    }

    @Test fun airPodsOnAPhoneWithoutTheLinkAreUnsupportedWhateverElseIsTrue() {
        val neverAsked = { error("Bluetooth is not asked when the link is missing") }
        assertEquals(CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.OS), airPodsFact(supported = false, granted = true, enabled = neverAsked))
        assertEquals(blocked, airPodsFact(supported = true, granted = false, enabled = neverAsked))
        assertEquals(disabled, airPodsFact(supported = true, granted = true, enabled = { false }))
        assertEquals(available, airPodsFact(supported = true, granted = true, enabled = { true }))
    }

    @Test fun aRefusedPermissionBlocksAndAnUndeclaredOneIsUnsupported() {
        assertEquals(unsupported, permissionFact(declared = false, granted = false))
        assertEquals(unsupported, permissionFact(declared = false, granted = true))
        assertEquals(blocked, permissionFact(declared = true, granted = false))
        assertEquals(available, permissionFact(declared = true, granted = true))
    }

    @Test fun theWallpaperNeedsTheDeclarationTheOsAndThePolicyInThatOrder() {
        assertEquals(unsupported, wallpaperFact(declared = false, supported = false, allowed = false))
        assertEquals(CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.OS), wallpaperFact(declared = true, supported = false, allowed = true))
        assertEquals(blocked, wallpaperFact(declared = true, supported = true, allowed = false))
        assertEquals(available, wallpaperFact(declared = true, supported = true, allowed = true))
    }

    @Test fun onlyTheFossManifestDeclaresWhatPlayRestricts() {
        val play = File("play-permissions.txt").readLines().map { it.trim() }.filter { it.startsWith("android.permission.") }.toSet()
        val foss = File("src/foss/AndroidManifest.xml").readText()
        val fossOnly = Capability.entries.mapNotNull { it.permission }.filter { it !in play }
        assertEquals(setOf("android.permission.READ_CALL_LOG", "android.permission.READ_SMS"), fossOnly.toSet())
        for (permission in fossOnly) assertTrue(permission, "\"$permission\"" in foss)
        assertEquals(setOf(Capability.CALLS, Capability.SMS), Capability.entries.filter { it.permission != null && it.permission !in play }.toSet())
    }

    @Test fun aRevokedPermissionIsSeenByAnObserverWhileObserved() {
        val location = Owner(available)
        val registry = registry(everyOwner(available) + (Capability.LOCATION to location))
        val seen = mutableListOf<CapabilityFact>()
        runBlocking {
            val job = launch(Dispatchers.Unconfined) { registry.observe(Capability.LOCATION).collect { seen += it } }
            location.change(blocked)
            job.cancel()
        }
        assertEquals(listOf(available, blocked), seen)
        assertEquals(blocked, registry.read(Capability.LOCATION))
    }

    @Test fun aRefreshRereadsEveryObserverWhenTheLauncherComesBack() {
        val location = Owner(available)
        val registry = registry(everyOwner(available) + (Capability.LOCATION to location))
        val seen = mutableListOf<CapabilityFact>()
        runBlocking {
            val job = launch(Dispatchers.Unconfined) { registry.observe(Capability.LOCATION).collect { seen += it } }
            location.fact = blocked
            registry.refresh()
            job.cancel()
        }
        assertEquals(listOf(available, blocked), seen)
    }

    @Test fun nothingIsReadUntilSomeoneObserves() {
        var reads = 0
        val counting =
            object : CapabilityProvider {
                override fun read(): CapabilityFact {
                    reads++
                    return available
                }
            }
        val registry = registry(everyOwner(available) + (Capability.GPU to counting))
        val flow = registry.observe(Capability.GPU)
        assertEquals(0, reads)
        runBlocking { flow.first() }
        assertEquals(1, reads)
    }

    @Test fun aNewRegistryAnswersFromTheOwnersAgainAndKeepsNothingSaved() {
        val gpu = Owner(available)
        val first = registry(everyOwner(available) + (Capability.GPU to gpu))
        assertEquals(available, first.read(Capability.GPU))

        val after = Owner(blocked)
        val restarted = registry(everyOwner(available) + (Capability.GPU to after))
        assertEquals(blocked, restarted.read(Capability.GPU))
        assertEquals(blocked, restarted.readAll()[Capability.GPU])
        assertEquals(Capability.entries.toSet(), restarted.readAll().keys)
    }

    @Test fun anotherProviderForTheSameKeyAnswersInTheSameShape() {
        val asAvailable = registry(everyOwner(available) + (Capability.LINUX to Owner(available)))
        val asStopped = registry(everyOwner(available) + (Capability.LINUX to Owner(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.STOPPED))))
        val shownAvailable = capabilitiesValue(asAvailable.readAll()) as Obj
        val shownStopped = capabilitiesValue(asStopped.readAll()) as Obj
        assertEquals(shownAvailable.fields.keys, shownStopped.fields.keys)
        assertEquals(Obj(mapOf("state" to Str("available"))), shownAvailable.fields["linux"])
        assertEquals(Obj(mapOf("state" to Str("disabled"), "reason" to Str("stopped"))), shownStopped.fields["linux"])
    }

    @Test fun aFactShowsItsReasonOnlyWhenItHasOne() {
        assertFalse((available.value() as Obj).fields.containsKey("reason"))
        assertEquals(Obj(mapOf("state" to Str("blocked"), "reason" to Str("permission"))), blocked.value())
        assertEquals(Obj(mapOf("state" to Str("unknown"), "reason" to Str("checking"))), CapabilityFact(CapabilityState.UNKNOWN, CapabilityReason.CHECKING).value())
    }

    @Test fun observeAllCarriesEveryKey() {
        val registry = registry(everyOwner(available))
        val all = runBlocking { registry.observeAll().first() }
        assertEquals(Capability.entries.toSet(), all.keys)
        assertTrue(all.values.all { it == available })
    }
}
