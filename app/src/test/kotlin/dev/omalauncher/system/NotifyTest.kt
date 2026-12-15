package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyTest {
    private class FakeBackend(
        var enabled: Boolean = true,
        var blockedChannel: String? = null,
    ) : NotifyBackend {
        val channels = LinkedHashMap<String, Pair<String, Int>>()
        val posted = LinkedHashMap<Int, NotifyRequest>()
        val cancelled = mutableListOf<Int>()

        override fun areNotificationsEnabled(): Boolean = enabled

        override fun ensureChannel(
            id: String,
            name: String,
            importance: Int,
        ): Boolean {
            channels[id] = name to importance
            return id != blockedChannel
        }

        override fun post(
            id: Int,
            request: NotifyRequest,
        ) {
            posted[id] = request
        }

        override fun cancel(id: Int) {
            posted.remove(id)
            cancelled += id
        }
    }

    @Test
    fun disabledOrBlockedChannelReturnsNull() {
        val hub = NotifyHub()
        val disabled = FakeBackend(enabled = false)
        assertNull(hub.post(disabled, NotifyRequest("c", "C", "Title")))
        assertTrue(disabled.posted.isEmpty())

        val blocked = FakeBackend(blockedChannel = "c")
        assertNull(hub.post(blocked, NotifyRequest("c", "C", "Title")))
        assertTrue(blocked.posted.isEmpty())
    }

    @Test
    fun stableKeyReusesIdAndCancelByKeyClearsIt() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val first = hub.post(backend, NotifyRequest("linux", "Linux", "One", key = "dbus:1"))
        val second = hub.post(backend, NotifyRequest("linux", "Linux", "Two", key = "dbus:1"))
        val other = hub.post(backend, NotifyRequest("linux", "Linux", "Other", key = "dbus:2"))
        assertNotNull(first)
        assertEquals(first, second)
        assertNotEquals(first, other)
        assertEquals("Two", backend.posted[first]?.title)
        assertEquals(first, hub.idForKey("dbus:1"))

        hub.cancelByKey(backend, "dbus:1")
        assertNull(hub.idForKey("dbus:1"))
        assertEquals(listOf(first!!), backend.cancelled)
        assertNull(backend.posted[first])
    }

    @Test
    fun actionTapAndDismissCallbacksRouteAndCleanUp() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val events = mutableListOf<String>()
        val id =
            hub.post(
                backend,
                NotifyRequest(
                    channel = "linux-high",
                    channelName = "Linux (urgent)",
                    title = "Allow?",
                    text = "Run tool",
                    importance = NotifyUrgency.HIGH.importance,
                    key = "consent:1",
                    group = "consent",
                    timeoutMs = 5_000L,
                    actions = listOf(NotifyAction("allow", "Allow"), NotifyAction("deny", "Deny")),
                    onAction = { events += "action:$it" },
                    onTap = { events += "tap" },
                    onDismiss = { events += "dismiss" },
                ),
            )!!
        assertEquals(NotifyUrgency.HIGH.importance, backend.channels["linux-high"]?.second)
        assertEquals(2, backend.posted[id]?.actions?.size)

        hub.dispatchAction(backend, id, "allow", autoCancel = true)
        assertEquals(listOf("action:allow"), events)
        assertEquals(listOf(id), backend.cancelled)
        assertNull(hub.idForKey("consent:1"))

        hub.dispatchAction(backend, id, "deny", autoCancel = true)
        assertEquals(listOf("action:allow"), events)

        val id2 =
            hub.post(
                backend,
                NotifyRequest(
                    channel = "linux",
                    channelName = "Linux",
                    title = "Chat",
                    key = "dbus:9",
                    onTap = { events += "tap2" },
                    onDismiss = { events += "dismiss2" },
                ),
            )!!
        hub.dispatchDismiss(id2)
        assertEquals(listOf("action:allow", "dismiss2"), events)
        assertNull(hub.idForKey("dbus:9"))
    }

    @Test
    fun scopedProducersSeparateIdsAndInvalidReplacementKeepsPrevious() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val widgetProducer = NotifyProducer(NotifyProducerKind.WIDGET, "w1")
        val taskProducer = NotifyProducer(NotifyProducerKind.TASK, "w1")

        val wRes = hub.postWithResult(backend, NotifyRequest("widgets", "Widgets", "Widget", producer = widgetProducer, logicalId = "same"))
        val tRes = hub.postWithResult(backend, NotifyRequest("tasks", "Tasks", "Task", producer = taskProducer, logicalId = "same"))
        assertTrue(wRes.ok)
        assertTrue(tRes.ok)
        assertNotEquals(wRes.androidId, tRes.androidId)

        val badUpdate = hub.postWithResult(backend, NotifyRequest("widgets", "Widgets", "   ", producer = widgetProducer, logicalId = "same"))
        assertEquals(false, badUpdate.ok)
        assertEquals("invalidTitle", badUpdate.reason)
        assertEquals("Widget", backend.posted[wRes.androidId]?.title)

        assertTrue(hub.cancelByScope(backend, widgetProducer, "same"))
        assertNull(backend.posted[wRes.androidId])
        assertNotNull(backend.posted[tRes.androidId])
    }

    @Test
    fun replyCallbackRoutesTextAndConsumesOnAutoCancel() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        var got: Triple<String, String, String?>? = null
        val res =
            hub.postWithResult(
                backend,
                NotifyRequest(
                    channel = "widgets",
                    channelName = "Widgets",
                    title = "Chat",
                    actions = listOf(NotifyAction("reply", "Reply", reply = true, inputKey = "msg")),
                    onReply = { actionId, text, inputKey -> got = Triple(actionId, text, inputKey) },
                ),
            )
        assertTrue(res.ok)
        hub.dispatchReply(backend, res.androidId!!, "reply", "On my way", "msg", autoCancel = true)
        assertEquals(Triple("reply", "On my way", "msg"), got)
        assertNull(backend.posted[res.androidId])
    }
}
