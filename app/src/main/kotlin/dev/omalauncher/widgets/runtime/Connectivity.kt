package dev.omalauncher.widgets.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.os.Build
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class ConnectivityState(
    val wire: String,
) {
    NONE("none"),
    UNKNOWN("unknown"),
    REACHABLE("reachable"),
    VALIDATED("validated"),
}

data class WifiQuality(
    val signal: Int?,
    val rssi: Int?,
    val linkSpeed: Int?,
    val rxLinkSpeed: Int?,
    val frequency: Int?,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "signal" to (signal?.let { Num(it.toDouble()) } ?: Null),
                "rssi" to (rssi?.let { Num(it.toDouble()) } ?: Null),
                "linkSpeed" to (linkSpeed?.let { Num(it.toDouble()) } ?: Null),
                "rxLinkSpeed" to (rxLinkSpeed?.let { Num(it.toDouble()) } ?: Null),
                "frequency" to (frequency?.let { Num(it.toDouble()) } ?: Null),
            ),
        )
}

data class ConnectivitySnapshot(
    val available: Boolean,
    val state: ConnectivityState,
    val connected: Boolean,
    val validated: Boolean,
    val captivePortal: Boolean,
    val transports: List<String>,
    val transport: String?,
    val vpn: Boolean,
    val metered: Boolean?,
    val wifi: WifiQuality?,
) {
    fun toValue(): Value =
        Obj(
            mapOf(
                "available" to bool(available),
                "state" to Str(state.wire),
                "connected" to bool(connected),
                "validated" to bool(validated),
                "captivePortal" to bool(captivePortal),
                "transports" to Lst(transports.map(::Str)),
                "transport" to (transport?.let(::Str) ?: Null),
                "vpn" to bool(vpn),
                "metered" to (metered?.let(::bool) ?: Null),
                "wifi" to (wifi?.toValue() ?: Null),
            ),
        )

    companion object {
        val NONE =
            ConnectivitySnapshot(
                available = true,
                state = ConnectivityState.NONE,
                connected = false,
                validated = false,
                captivePortal = false,
                transports = emptyList(),
                transport = null,
                vpn = false,
                metered = null,
                wifi = null,
            )

        val UNKNOWN =
            ConnectivitySnapshot(
                available = false,
                state = ConnectivityState.UNKNOWN,
                connected = false,
                validated = false,
                captivePortal = false,
                transports = emptyList(),
                transport = null,
                vpn = false,
                metered = null,
                wifi = null,
            )
    }
}

internal data class ConnectivityCapabilitiesInput(
    val hasInternet: Boolean,
    val validated: Boolean,
    val captivePortal: Boolean,
    val notMetered: Boolean,
    val notVpn: Boolean,
    val transports: List<String>,
    val wifi: WifiQuality?,
    val blocked: Boolean = false,
)

internal fun rssiToSignalLevel(rssi: Int): Int =
    when {
        rssi >= -55 -> 4
        rssi >= -66 -> 3
        rssi >= -77 -> 2
        rssi >= -88 -> 1
        else -> 0
    }

internal fun wifiQualityOf(
    rssi: Int?,
    linkSpeedMbps: Int?,
    rxLinkSpeedMbps: Int?,
    frequencyMhz: Int?,
): WifiQuality? {
    val validRssi = rssi?.takeIf { it in -126..0 }
    val validTx = linkSpeedMbps?.takeIf { it > 0 }
    val validRx = rxLinkSpeedMbps?.takeIf { it > 0 }
    val validFreq = frequencyMhz?.takeIf { it > 0 }
    if (validRssi == null && validTx == null && validRx == null && validFreq == null) return null
    return WifiQuality(
        signal = validRssi?.let(::rssiToSignalLevel),
        rssi = validRssi,
        linkSpeed = validTx,
        rxLinkSpeed = validRx,
        frequency = validFreq,
    )
}

internal fun snapshotFromCapabilities(input: ConnectivityCapabilitiesInput?): ConnectivitySnapshot {
    if (input == null) return ConnectivitySnapshot.UNKNOWN
    if (input.blocked) return ConnectivitySnapshot.NONE
    val vpn = "vpn" in input.transports || !input.notVpn
    val transports = if (vpn && "vpn" !in input.transports) input.transports + "vpn" else input.transports
    val primary = transports.firstOrNull { it != "vpn" } ?: transports.firstOrNull()
    val state = if (input.validated) ConnectivityState.VALIDATED else ConnectivityState.REACHABLE
    return ConnectivitySnapshot(
        available = true,
        state = state,
        connected = true,
        validated = input.validated,
        captivePortal = input.captivePortal,
        transports = transports,
        transport = primary,
        vpn = vpn,
        metered = !input.notMetered,
        wifi = if ("wifi" in transports) input.wifi else null,
    )
}

internal class ConnectivityTracker<N>(
    initial: ConnectivitySnapshot = ConnectivitySnapshot.NONE,
) {
    private var currentNetwork: N? = null
    var current: ConnectivitySnapshot = initial
        private set

    fun reset(
        network: N?,
        snapshot: ConnectivitySnapshot,
    ): ConnectivitySnapshot {
        currentNetwork = network
        current = snapshot
        return snapshot
    }

    fun onAvailable(network: N): Boolean {
        val changed = currentNetwork != network
        currentNetwork = network
        return changed
    }

    fun onCapabilitiesChanged(
        network: N,
        snapshot: ConnectivitySnapshot,
    ): ConnectivitySnapshot? {
        if (currentNetwork != null && currentNetwork != network) return null
        currentNetwork = network
        current = snapshot
        return snapshot
    }

    fun onBlockedChanged(
        network: N,
        blocked: Boolean,
    ): ConnectivitySnapshot? {
        if (currentNetwork != network || !blocked) return null
        current = ConnectivitySnapshot.NONE
        return current
    }

    fun onLost(network: N): ConnectivitySnapshot? {
        if (currentNetwork != network) return null
        currentNetwork = null
        current = ConnectivitySnapshot.NONE
        return current
    }
}

class Connectivity(
    private val context: Context,
) {
    private val latest = AtomicReference(ConnectivitySnapshot.UNKNOWN)

    fun snapshot(): ConnectivitySnapshot {
        val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            ?: return ConnectivitySnapshot.UNKNOWN.also(latest::set)
        return readSnapshot(cm).also(latest::set)
    }

    fun latestSnapshot(): ConnectivitySnapshot = latest.get()

    fun value(): Value = snapshot().toValue()

    fun snapshots(): Flow<ConnectivitySnapshot> =
        callbackFlow {
            val cm = runCatching { context.getSystemService(ConnectivityManager::class.java) }.getOrNull()
            if (cm == null) {
                latest.set(ConnectivitySnapshot.UNKNOWN)
                trySend(ConnectivitySnapshot.UNKNOWN)
                awaitClose {}
                return@callbackFlow
            }
            val active = AtomicBoolean(true)
            val tracker = ConnectivityTracker<Network>()
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (!active.get()) return
                        val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                        val emitted =
                            synchronized(tracker) {
                                tracker.onAvailable(network)
                                if (caps != null) {
                                    tracker.onCapabilitiesChanged(network, snapshotFromCapabilities(extractInput(caps)))
                                } else {
                                    null
                                }
                            }
                        if (emitted != null) {
                            latest.set(emitted)
                            trySend(emitted)
                        }
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        if (!active.get()) return
                        val next = snapshotFromCapabilities(extractInput(networkCapabilities))
                        val emitted = synchronized(tracker) { tracker.onCapabilitiesChanged(network, next) }
                        if (emitted != null) {
                            latest.set(emitted)
                            trySend(emitted)
                        }
                    }

                    override fun onBlockedStatusChanged(
                        network: Network,
                        blocked: Boolean,
                    ) {
                        if (!active.get()) return
                        val emitted =
                            synchronized(tracker) {
                                if (blocked) {
                                    tracker.onBlockedChanged(network, true)
                                } else {
                                    val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                                    caps?.let { tracker.onCapabilitiesChanged(network, snapshotFromCapabilities(extractInput(it))) }
                                }
                            }
                        if (emitted != null) {
                            latest.set(emitted)
                            trySend(emitted)
                        }
                    }

                    override fun onLost(network: Network) {
                        if (!active.get()) return
                        val emitted = synchronized(tracker) { tracker.onLost(network) }
                        if (emitted != null) {
                            latest.set(emitted)
                            trySend(emitted)
                        }
                    }
                }
            val registered =
                try {
                    cm.registerDefaultNetworkCallback(callback)
                    true
                } catch (_: SecurityException) {
                    false
                } catch (_: RuntimeException) {
                    false
                }
            if (!registered) {
                latest.set(ConnectivitySnapshot.UNKNOWN)
                trySend(ConnectivitySnapshot.UNKNOWN)
                awaitClose {}
                return@callbackFlow
            }
            val initial =
                synchronized(tracker) {
                    val network = runCatching { cm.activeNetwork }.getOrNull()
                    val snap =
                        if (network == null) {
                            ConnectivitySnapshot.NONE
                        } else {
                            val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                            snapshotFromCapabilities(caps?.let(::extractInput))
                        }
                    tracker.reset(network, snap)
                }
            latest.set(initial)
            trySend(initial)
            awaitClose {
                active.set(false)
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }.conflate().distinctUntilChanged()

    fun updates(): Flow<Value> = snapshots().map { it.toValue() }

    private fun readSnapshot(cm: ConnectivityManager): ConnectivitySnapshot {
        val network =
            try {
                cm.activeNetwork
            } catch (_: SecurityException) {
                return ConnectivitySnapshot.UNKNOWN
            } catch (_: RuntimeException) {
                return ConnectivitySnapshot.UNKNOWN
            } ?: return ConnectivitySnapshot.NONE
        val caps =
            try {
                cm.getNetworkCapabilities(network)
            } catch (_: SecurityException) {
                return ConnectivitySnapshot.UNKNOWN
            } catch (_: RuntimeException) {
                return ConnectivitySnapshot.UNKNOWN
            } ?: return ConnectivitySnapshot.UNKNOWN
        return snapshotFromCapabilities(extractInput(caps))
    }

    private fun extractInput(caps: NetworkCapabilities): ConnectivityCapabilitiesInput {
        val transports = ArrayList<String>(4)
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports += "wifi"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports += "cellular"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports += "ethernet"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) transports += "bluetooth"
        if (Build.VERSION.SDK_INT >= 31 && caps.hasTransport(NetworkCapabilities.TRANSPORT_USB)) transports += "usb"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI_AWARE)) transports += "wifi-aware"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)) transports += "lowpan"
        if (Build.VERSION.SDK_INT >= 34 && caps.hasTransport(NetworkCapabilities.TRANSPORT_THREAD)) transports += "thread"
        if (Build.VERSION.SDK_INT >= 35 && caps.hasTransport(NetworkCapabilities.TRANSPORT_SATELLITE)) transports += "satellite"
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports += "vpn"
        val wifi =
            if ("wifi" in transports) {
                val info = caps.transportInfo as? WifiInfo
                val capRssi = caps.signalStrength.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED }
                val rssi = info?.rssi?.takeIf { it in -126..0 } ?: capRssi
                @Suppress("DEPRECATION")
                val txSpeed = info?.txLinkSpeedMbps?.takeIf { it > 0 } ?: info?.linkSpeed?.takeIf { it > 0 }
                val rxSpeed = info?.rxLinkSpeedMbps?.takeIf { it > 0 }
                val freq = info?.frequency?.takeIf { it > 0 }
                wifiQualityOf(rssi, txSpeed, rxSpeed, freq)
            } else {
                null
            }
        return ConnectivityCapabilitiesInput(
            hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            captivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            notMetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            notVpn = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN),
            transports = transports,
            wifi = wifi,
        )
    }
}
