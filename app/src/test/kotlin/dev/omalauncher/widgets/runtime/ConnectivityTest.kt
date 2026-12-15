package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectivityTest {
    @Test fun unknownAndNoneRemainDistinct() {
        assertFalse(ConnectivitySnapshot.UNKNOWN.available)
        assertEquals(ConnectivityState.UNKNOWN, ConnectivitySnapshot.UNKNOWN.state)
        assertFalse(ConnectivitySnapshot.UNKNOWN.connected)
        assertNull(ConnectivitySnapshot.UNKNOWN.metered)

        assertTrue(ConnectivitySnapshot.NONE.available)
        assertEquals(ConnectivityState.NONE, ConnectivitySnapshot.NONE.state)
        assertFalse(ConnectivitySnapshot.NONE.connected)
        assertNull(ConnectivitySnapshot.NONE.metered)

        val unknownVal = ConnectivitySnapshot.UNKNOWN.toValue() as Obj
        assertEquals(FALSE, unknownVal.fields["available"])
        assertEquals(Str("unknown"), unknownVal.fields["state"])
        assertEquals(Null, unknownVal.fields["metered"])
        assertEquals(Null, unknownVal.fields["wifi"])

        val noneVal = ConnectivitySnapshot.NONE.toValue() as Obj
        assertEquals(TRUE, noneVal.fields["available"])
        assertEquals(Str("none"), noneVal.fields["state"])
        assertEquals(Null, noneVal.fields["metered"])
    }

    @Test fun wifiValidatedAndVpnWithSimultaneousTransports() {
        val wifi = wifiQualityOf(rssi = -52, linkSpeedMbps = 866, rxLinkSpeedMbps = 780, frequencyMhz = 5180)
        assertNotNull(wifi)
        assertEquals(4, wifi!!.signal)

        val snap =
            snapshotFromCapabilities(
                ConnectivityCapabilitiesInput(
                    hasInternet = true,
                    validated = true,
                    captivePortal = false,
                    notMetered = false,
                    notVpn = false,
                    transports = listOf("wifi", "cellular", "vpn"),
                    wifi = wifi,
                ),
            )
        assertEquals(ConnectivityState.VALIDATED, snap.state)
        assertTrue(snap.connected)
        assertTrue(snap.validated)
        assertFalse(snap.captivePortal)
        assertTrue(snap.vpn)
        assertEquals(true, snap.metered)
        assertEquals("wifi", snap.transport)
        assertEquals(listOf("wifi", "cellular", "vpn"), snap.transports)
        assertEquals(wifi, snap.wifi)

        val obj = snap.toValue() as Obj
        assertEquals(Str("validated"), obj.fields["state"])
        assertEquals(TRUE, obj.fields["vpn"])
        assertEquals(TRUE, obj.fields["metered"])
        assertEquals(Lst(listOf(Str("wifi"), Str("cellular"), Str("vpn"))), obj.fields["transports"])
        val wifiObj = obj.fields["wifi"] as Obj
        assertEquals(Num(4.0), wifiObj.fields["signal"])
        assertEquals(Num(-52.0), wifiObj.fields["rssi"])
        assertEquals(Num(866.0), wifiObj.fields["linkSpeed"])
        assertEquals(Num(780.0), wifiObj.fields["rxLinkSpeed"])
        assertEquals(Num(5180.0), wifiObj.fields["frequency"])
        assertFalse("ssid" in wifiObj.fields)
        assertFalse("bssid" in wifiObj.fields)
    }

    @Test fun captivePortalIsReachableNotValidated() {
        val snap =
            snapshotFromCapabilities(
                ConnectivityCapabilitiesInput(
                    hasInternet = true,
                    validated = false,
                    captivePortal = true,
                    notMetered = true,
                    notVpn = true,
                    transports = listOf("wifi"),
                    wifi = null,
                ),
            )
        assertEquals(ConnectivityState.REACHABLE, snap.state)
        assertTrue(snap.connected)
        assertFalse(snap.validated)
        assertTrue(snap.captivePortal)
        assertEquals(false, snap.metered)
        assertNull(snap.wifi)
    }

    @Test fun invalidWifiMetricsCollapseToNull() {
        assertNull(wifiQualityOf(rssi = -127, linkSpeedMbps = -1, rxLinkSpeedMbps = 0, frequencyMhz = -1))
        val partial = wifiQualityOf(rssi = -70, linkSpeedMbps = -1, rxLinkSpeedMbps = null, frequencyMhz = 2412)
        assertNotNull(partial)
        assertEquals(2, partial!!.signal)
        assertEquals(-70, partial.rssi)
        assertNull(partial.linkSpeed)
        assertNull(partial.rxLinkSpeed)
        assertEquals(2412, partial.frequency)
    }

    @Test fun trackerDiscardsStaleNetworkEventsOnSwitch() {
        val tracker = ConnectivityTracker<String>()
        val cell =
            snapshotFromCapabilities(
                ConnectivityCapabilitiesInput(
                    hasInternet = true,
                    validated = true,
                    captivePortal = false,
                    notMetered = false,
                    notVpn = true,
                    transports = listOf("cellular"),
                    wifi = null,
                ),
            )
        val wifi =
            snapshotFromCapabilities(
                ConnectivityCapabilitiesInput(
                    hasInternet = true,
                    validated = true,
                    captivePortal = false,
                    notMetered = true,
                    notVpn = true,
                    transports = listOf("wifi"),
                    wifi = wifiQualityOf(-60, 400, 400, 5180),
                ),
            )

        assertTrue(tracker.onAvailable("cell"))
        assertEquals(cell, tracker.onCapabilitiesChanged("cell", cell))

        assertTrue(tracker.onAvailable("wifi"))
        assertNull(tracker.onLost("cell"))
        assertNull(tracker.onCapabilitiesChanged("cell", cell))
        assertNull(tracker.onBlockedChanged("cell", true))
        assertEquals(wifi, tracker.onCapabilitiesChanged("wifi", wifi))

        assertEquals(ConnectivitySnapshot.NONE, tracker.onBlockedChanged("wifi", true))
        assertEquals(ConnectivitySnapshot.NONE, tracker.onLost("wifi"))
    }
}
