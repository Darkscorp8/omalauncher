package dev.omalauncher.node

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
}
