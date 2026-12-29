package dev.omalauncher.node

import dev.omalauncher.widgets.MarketSource
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class NodeDeviceTest {
    @Test fun theListOfTheNodesLibraryIsReadAsItWritesIt() {
        val first = "7a".repeat(32)
        val second = "62".repeat(32)
        assertEquals(
            listOf(NodeDevice(first, "Knob", emptyList(), true), NodeDevice(second, "Home \"desk\"", listOf("192.168.1.20:47100"), false)),
            NodeDevice.list("""[{"id":"$first","name":"Knob","addresses":[],"bluetooth":true},{"id":"$second","name":"Home \"desk\"","addresses":["192.168.1.20:47100"],"bluetooth":false}]"""),
        )
        assertEquals(emptyList<NodeDevice>(), NodeDevice.list("[]"))
    }

    @Test fun theNodeIsToldTheSourcesThatAreOn() {
        val told =
            JSONArray(
                NodeBridge.widgetSources(
                    listOf(
                        MarketSource("https://store.example"),
                        MarketSource("https://signed.example", key = "MFkw", seen = mapOf("index.json" to "1")),
                        MarketSource("https://off.example", on = false),
                    ),
                ),
            )
        assertEquals(2, told.length())
        assertEquals(setOf("at"), told.getJSONObject(0).keys().asSequence().toSet())
        assertEquals("https://signed.example", told.getJSONObject(1).getString("at"))
        assertEquals("MFkw", told.getJSONObject(1).getString("key"))
        assertEquals(setOf("at", "key"), told.getJSONObject(1).keys().asSequence().toSet())
    }
}
