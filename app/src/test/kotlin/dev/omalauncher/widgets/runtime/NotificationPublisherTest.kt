package dev.omalauncher.widgets.runtime

import dev.omalauncher.system.ChannelState
import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyProducer
import dev.omalauncher.system.NotifyProducerKind
import dev.omalauncher.system.NotifyRequest
import dev.omalauncher.widgets.WidgetConnections
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Fn
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class NotificationPublisherTest {
    private class FakeBackend(
        var enabled: Boolean = true,
        var blockedChannel: String? = null,
    ) : NotifyBackend {
        val posted = LinkedHashMap<Int, NotifyRequest>()
        val cancelled = mutableListOf<Int>()

        override fun areNotificationsEnabled(): Boolean = enabled

        override fun ensureChannel(
            id: String,
            name: String,
            importance: Int,
        ): Boolean = id != blockedChannel

        override fun checkChannel(
            id: String,
            name: String,
            importance: Int,
        ): ChannelState = if (id == blockedChannel) ChannelState.BLOCKED else ChannelState.OK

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
    fun downloadProgressUpdatesInPlaceAndScopesPrivateData() {
        val dir = createTempDirectory("notif-pub").toFile()
        try {
            val connections = WidgetConnections(File(dir, "connections.json"))
            connections.connect("owner-1", "notifications", "panel-1", "notifications")

            val hub = NotifyHub()
            val backend = FakeBackend()
            var now = 1_000L
            val events = mutableListOf<Pair<String, Obj>>()
            val store =
                PublishedNotificationStore(
                    hub = hub,
                    backend = backend,
                    channelTitle = "Widgets",
                    sdkInt = 35,
                    clockMs = { now },
                    wallClockMs = { now },
                    onOwnerEvent = { producer, ev -> events += producer.id to (ev as Obj) },
                )

            val owner1 = NotifyProducer(NotifyProducerKind.WIDGET, "owner-1")
            val owner2 = NotifyProducer(NotifyProducerKind.WIDGET, "owner-2")

            val r1 =
                store.publish(
                    owner1,
                    listOf(
                        Obj(
                            mapOf(
                                "id" to Str("dl-1"),
                                "title" to Str("Model download"),
                                "text" to Str("Starting..."),
                                "mode" to Str("both"),
                                "progress" to Obj(mapOf("indeterminate" to Bool(true))),
                                "expose" to Lst(listOf(Str("speed"), Str("eta"))),
                                "data" to Obj(mapOf("speed" to Str("0 B/s"), "eta" to Str("?"), "secretNote" to Str("hidden"))),
                            ),
                        ),
                    ),
                ) as Obj
            assertTrue((r1.fields["ok"] as Bool).v)
            assertEquals(1.0, (r1.fields["revision"] as Num).v, 0.0)
            assertEquals(1, backend.posted.size)

            now += 500L
            val r2 =
                store.publish(
                    owner1,
                    listOf(
                        Obj(
                            mapOf(
                                "id" to Str("dl-1"),
                                "title" to Str("Model download"),
                                "text" to Str("45%"),
                                "mode" to Str("both"),
                                "progress" to Num(45.0),
                                "max" to Num(100.0),
                                "data" to Obj(mapOf("speed" to Str("4.2 MB/s"), "eta" to Str("12s"), "secretNote" to Str("hidden"))),
                            ),
                        ),
                    ),
                ) as Obj
            assertTrue((r2.fields["ok"] as Bool).v)
            assertEquals(2.0, (r2.fields["revision"] as Num).v, 0.0)
            assertEquals(1, backend.posted.size)

            store.publish(
                owner2,
                listOf(Obj(mapOf("id" to Str("dl-1"), "title" to Str("Other widget"), "mode" to Str("internal")))),
            )

            val panelRecords = store.internalRecords("panel-1", canReadNotifications = true, connections = connections, matchedAndroidIds = emptySet())
            val panelItem = panelRecords.first { it.logicalId == "dl-1" && it.privateData != Null }
            val panelData = panelItem.privateData as Obj
            assertEquals("4.2 MB/s", (panelData.fields["speed"] as Str).v)
            assertEquals("12s", (panelData.fields["eta"] as Str).v)
            assertNull(panelData.fields["secretNote"])

            val unlinkedRecords = store.internalRecords("other-panel", canReadNotifications = true, connections = connections, matchedAndroidIds = emptySet())
            assertTrue(unlinkedRecords.all { it.privateData == Null })

            val ownerRecords = store.internalRecords("owner-1", canReadNotifications = true, connections = connections, matchedAndroidIds = emptySet())
            val ownerData = ownerRecords.first { it.logicalId == "dl-1" }.privateData as Obj
            assertEquals("hidden", (ownerData.fields["secretNote"] as Str).v)

            store.cancel(owner1, "dl-1")
            val remaining = store.internalRecords("owner-2", canReadNotifications = true, connections = connections, matchedAndroidIds = emptySet())
            assertEquals(1, remaining.size)
            assertEquals("Other widget", remaining[0].title)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun internalWorksWithoutAndroidPermissionAndBothReportsBlockedAndroid() {
        val hub = NotifyHub()
        val backend = FakeBackend(enabled = false)
        val store = PublishedNotificationStore(hub, backend, "Widgets")
        val owner = NotifyProducer(NotifyProducerKind.WIDGET, "w1")

        val androidOnly = store.publish(owner, listOf(Obj(mapOf("id" to Str("a1"), "title" to Str("Android only"), "mode" to Str("android"))))) as Obj
        assertFalse((androidOnly.fields["ok"] as Bool).v)
        assertEquals("denied", ((androidOnly.fields["android"] as Obj).fields["status"] as Str).v)
        assertEquals(Null, androidOnly.fields["internal"])
        assertFalse(store.hasInternalRecords())

        val internalOnly = store.publish(owner, listOf(Obj(mapOf("id" to Str("i1"), "title" to Str("Internal"), "mode" to Str("internal"))))) as Obj
        assertTrue((internalOnly.fields["ok"] as Bool).v)
        assertEquals(Null, internalOnly.fields["android"])
        assertEquals("sent", ((internalOnly.fields["internal"] as Obj).fields["status"] as Str).v)
        assertTrue(store.hasInternalRecords())

        val both = store.publish(owner, listOf(Obj(mapOf("id" to Str("b1"), "title" to Str("Both"), "mode" to Str("both"))))) as Obj
        assertTrue((both.fields["ok"] as Bool).v)
        assertEquals("denied", ((both.fields["android"] as Obj).fields["status"] as Str).v)
        assertEquals("sent", ((both.fields["internal"] as Obj).fields["status"] as Str).v)
    }

    @Test
    fun invalidDataAndLateCallbacksAreRejectedWithoutLosingRecord() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val events = mutableListOf<Obj>()
        val store =
            PublishedNotificationStore(
                hub,
                backend,
                "Widgets",
                onOwnerEvent = { _, ev -> events += ev as Obj },
            )
        val owner = NotifyProducer(NotifyProducerKind.WIDGET, "w1")

        val v1 =
            store.publish(
                owner,
                listOf(
                    Obj(
                        mapOf(
                            "id" to Str("k1"),
                            "title" to Str("Valid"),
                            "mode" to Str("both"),
                            "actions" to Lst(listOf(Obj(mapOf("id" to Str("ok"), "label" to Str("OK"))))),
                        ),
                    ),
                ),
            ) as Obj
        assertTrue((v1.fields["ok"] as Bool).v)

        var deep: Obj = Obj(mapOf("leaf" to Str("x")))
        repeat(10) { deep = Obj(mapOf("nest" to deep)) }
        val badDeep = store.publish(owner, listOf(Obj(mapOf("id" to Str("k1"), "title" to Str("Bad"), "mode" to Str("both"), "data" to deep)))) as Obj
        assertFalse((badDeep.fields["ok"] as Bool).v)

        val badFn = store.publish(owner, listOf(Obj(mapOf("id" to Str("k1"), "title" to Str("Bad"), "mode" to Str("both"), "data" to Fn { Null })))) as Obj
        assertFalse((badFn.fields["ok"] as Bool).v)

        val records = store.internalRecords("w1", canReadNotifications = true, connections = null, matchedAndroidIds = emptySet())
        assertEquals(1, records.size)
        assertEquals("Valid", records[0].title)
        assertEquals(1L, records[0].revision)

        val androidId = backend.posted.keys.first()
        store.publish(owner, listOf(Obj(mapOf("id" to Str("k1"), "title" to Str("Updated"), "mode" to Str("both")))))
        store.dispatchOwnerEvent(owner.scopedKey("k1"), revision = 1L, generation = 1L, kind = "action", actionId = "ok", replyText = null, inputKey = null, consume = true)
        assertTrue(events.isEmpty())
        assertNotNull(backend.posted[androidId])
    }

    @Test
    fun styleFallbackAndTaskApprovalBlockAndForgetProducer() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val store = PublishedNotificationStore(hub, backend, "Widgets", sdkInt = 35)
        val widgetOwner = NotifyProducer(NotifyProducerKind.WIDGET, "w1")
        val taskOwner = NotifyProducer(NotifyProducerKind.TASK, "t1")

        val liveRes =
            store.publish(
                widgetOwner,
                listOf(Obj(mapOf("id" to Str("lu"), "title" to Str("Live"), "style" to Str("liveUpdate"), "progress" to Num(20.0)))),
            ) as Obj
        assertTrue((liveRes.fields["ok"] as Bool).v)
        assertEquals("ineligibleProducer", ((liveRes.fields["android"] as Obj).fields["fallback"] as Str).v)

        store.publish(
            taskOwner,
            listOf(
                Obj(
                    mapOf(
                        "id" to Str("approve-1"),
                        "title" to Str("Approve?"),
                        "mode" to Str("internal"),
                        "actions" to Lst(listOf(Obj(mapOf("id" to Str("yes"), "label" to Str("Yes"))))),
                    ),
                ),
            ),
        )
        val blocked = store.dispatchControl(taskOwner.scopedKey("approve-1"), null, "action", Str("yes"), null, null) as Obj
        assertFalse((blocked.fields["ok"] as Bool).v)
        assertEquals("taskApprovalBlocked", (blocked.fields["reason"] as Str).v)

        store.forgetProducer(NotifyProducerKind.WIDGET, "w1")
        assertTrue(backend.posted.isEmpty())
    }

    @Test
    fun review_emptyExposureDoesNotPublishScalarToPanel() {
        val dir = createTempDirectory("notif-scope").toFile()
        try {
            val connections = WidgetConnections(File(dir, "connections.json"))
            connections.connect("owner", "notifications", "panel", "notifications")
            val store = PublishedNotificationStore(
                hub = NotifyHub(),
                backend = FakeBackend(),
                channelTitle = "Widgets",
                sdkInt = 35,
                clockMs = { 1000L },
                wallClockMs = { 1000L },
            )
            val owner = NotifyProducer(NotifyProducerKind.WIDGET, "owner")
            val fields = mapOf("id" to Str("notice"), "title" to Str("Update"), "mode" to Str("internal"),
                "data" to Str("private"), "expose" to Lst(emptyList()))
            store.publish(owner, listOf(Obj(fields)))
            val records = store.internalRecords("panel", true, connections, emptySet())
            assertTrue(records.all { it.privateData == Null })
        } finally {
            dir.deleteRecursively()
        }
    }
}
