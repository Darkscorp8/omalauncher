package dev.omalauncher.dbus

import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyRequest
import dev.omalauncher.system.NotifyUrgency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class NotificationsServiceTest {
    private class FakeBackend : NotifyBackend {
        val posted = LinkedHashMap<Int, NotifyRequest>()
        val cancelled = mutableListOf<Int>()

        override fun areNotificationsEnabled(): Boolean = true

        override fun ensureChannel(
            id: String,
            name: String,
            importance: Int,
        ): Boolean = true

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

    private fun buildNotifyCall(
        serial: UInt = 7u,
        sender: String = ":1.10",
        appName: String = "notify-send",
        replacesId: UInt = 0u,
        appIcon: String = "dialog-information",
        summary: String = "Build <b>done</b>",
        body: String = "Passed &amp; ready",
        actions: List<String> = listOf("default", "Open", "reply", "Reply"),
        urgency: Byte? = 2,
        desktopEntry: String? = "chromium",
        expireTimeout: Int = 5000,
    ): DbusMessage {
        val w = DbusWriter()
        w.writeString(appName)
        w.writeUInt32(replacesId)
        w.writeString(appIcon)
        w.writeString(summary)
        w.writeString(body)
        w.writeStringArray(actions)
        w.writeArray(8) {
            if (urgency != null) {
                writeStruct {
                    writeString("urgency")
                    writeVariant("y") { writeByte(urgency) }
                }
            }
            if (desktopEntry != null) {
                writeStruct {
                    writeString("desktop-entry")
                    writeVariant("s") { writeString(desktopEntry) }
                }
            }
        }
        w.writeInt32(expireTimeout)
        return DbusMessage(
            type = DbusType.METHOD_CALL,
            serial = serial,
            path = NotificationsHandler.NOTIFICATIONS_PATH,
            interfaceName = NotificationsHandler.NOTIFICATIONS_IFACE,
            member = "Notify",
            sender = sender,
            signature = "susssasa{sv}i",
            body = w.toByteArray(),
        )
    }

    @Test
    fun wireRoundTripPreservesNotifyMessage() {
        val msg = buildNotifyCall()
        val encoded = DbusWriter.encode(msg)
        val decoded = DbusReader.decode(ByteArrayInputStream(encoded))
        assertEquals(msg, decoded)
    }

    @Test(expected = DbusProtocolException::class)
    fun oversizeMessageRejected() {
        val badHeader =
            byteArrayOf(
                'l'.code.toByte(),
                1,
                0,
                1,
                0,
                0,
                0x40,
                0,
                1,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
            )
        DbusReader.decode(ByteArrayInputStream(badHeader))
    }

    @Test
    fun capabilitiesAndServerInfoMatchTestedFeatures() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val handler =
            NotificationsHandler(
                hub = hub,
                backend = backend,
                versionName = "1.19.0",
                busGeneration = 1,
                channelNames = Triple("Low", "Normal", "Urgent"),
            )
        val capsReply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 1u,
                    path = NotificationsHandler.NOTIFICATIONS_PATH,
                    interfaceName = NotificationsHandler.NOTIFICATIONS_IFACE,
                    member = "GetCapabilities",
                    sender = ":1.1",
                ),
            )!!
        val caps = DbusReader(capsReply.body).readStringArray()
        assertEquals(listOf("actions", "body"), caps)

        val infoReply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 2u,
                    path = NotificationsHandler.NOTIFICATIONS_PATH,
                    interfaceName = NotificationsHandler.NOTIFICATIONS_IFACE,
                    member = "GetServerInformation",
                    sender = ":1.1",
                ),
            )!!
        val r = DbusReader(infoReply.body)
        assertEquals("Omalauncher", r.readString())
        assertEquals("Omalauncher", r.readString())
        assertEquals("1.19.0", r.readString())
        assertEquals("1.2", r.readString())
    }

    @Test
    fun notifyMapsFieldsScopingActionsAndSignals() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        val signals = mutableListOf<DbusMessage>()
        val tapped = mutableListOf<NotificationTarget>()
        var currentGen = 1
        val handler =
            NotificationsHandler(
                hub = hub,
                backend = backend,
                versionName = "1.19.0",
                busGeneration = 1,
                channelNames = Triple("Low", "Normal", "Urgent"),
                isCurrentGeneration = { it == currentGen },
                onTapApp = { tapped += it },
                emitSignal = { signals += it },
            )

        val reply1 = handler.handle(buildNotifyCall(sender = ":1.10"))!!
        val id1 = DbusReader(reply1.body).readUInt32()
        assertEquals(1, backend.posted.size)
        val posted1 = backend.posted.values.first()
        assertEquals("linux-high", posted1.channel)
        assertEquals(NotifyUrgency.HIGH.importance, posted1.importance)
        assertEquals("Build done", posted1.title)
        assertEquals("Passed & ready", posted1.text)
        assertEquals(5000L, posted1.timeoutMs)
        assertEquals(listOf("reply"), posted1.actions.map { it.id })

        // Sender :1.20 cannot replace or close :1.10's notification.
        val hijackReply = handler.handle(buildNotifyCall(sender = ":1.20", replacesId = id1, summary = "Hijack"))!!
        val id2 = DbusReader(hijackReply.body).readUInt32()
        assertNotEquals(id1, id2)
        assertEquals(2, backend.posted.size)

        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 9u,
                path = NotificationsHandler.NOTIFICATIONS_PATH,
                interfaceName = NotificationsHandler.NOTIFICATIONS_IFACE,
                member = "CloseNotification",
                sender = ":1.20",
                signature = "u",
                body = DbusWriter().apply { writeUInt32(id1) }.toByteArray(),
            ),
        )
        assertEquals(2, backend.posted.size)

        // Action invoked on id1 emits ActionInvoked(id1, "reply").
        val androidId1 = hub.idForKey(NotificationsHandler.notifyKey(1, ":1.10", id1))!!
        hub.dispatchAction(backend, androidId1, "reply", autoCancel = true)
        assertEquals(1, signals.size)
        assertEquals("ActionInvoked", signals[0].member)
        val sr = DbusReader(signals[0].body)
        assertEquals(id1, sr.readUInt32())
        assertEquals("reply", sr.readString())

        // CloseNotification by owner :1.20 cancels id2 and emits NotificationClosed(id2, 3).
        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 10u,
                path = NotificationsHandler.NOTIFICATIONS_PATH,
                interfaceName = NotificationsHandler.NOTIFICATIONS_IFACE,
                member = "CloseNotification",
                sender = ":1.20",
                signature = "u",
                body = DbusWriter().apply { writeUInt32(id2) }.toByteArray(),
            ),
        )
        assertTrue(backend.posted.isEmpty())
        assertEquals("NotificationClosed", signals[1].member)
        val cr = DbusReader(signals[1].body)
        assertEquals(id2, cr.readUInt32())
        assertEquals(NotificationsHandler.REASON_CLOSED, cr.readUInt32())

        // Stale bus generation must not emit signals.
        val reply3 = handler.handle(buildNotifyCall(sender = ":1.10"))!!
        val id3 = DbusReader(reply3.body).readUInt32()
        val androidId3 = hub.idForKey(NotificationsHandler.notifyKey(1, ":1.10", id3))!!
        currentGen = 2
        hub.dispatchDismiss(androidId3)
        assertEquals(2, signals.size)
    }

    @Test
    fun muteAndRateLimitSuppressPostingWhileReturningId() {
        val hub = NotifyHub()
        val backend = FakeBackend()
        var now = 1000L
        val handler =
            NotificationsHandler(
                hub = hub,
                backend = backend,
                versionName = "1.19.0",
                busGeneration = 1,
                channelNames = Triple("Low", "Normal", "Urgent"),
                isMuted = { app, entry -> entry == "muted-app" || app == "Muted" },
                clockMs = { now },
            )
        val mutedReply = handler.handle(buildNotifyCall(appName = "Muted", desktopEntry = "muted-app"))!!
        assertTrue(DbusReader(mutedReply.body).readUInt32() > 0u)
        assertTrue(backend.posted.isEmpty())

        // Coalesce after SENDER_MAX_PER_WINDOW.
        val ids =
            (1..7).map { i ->
                val rep = handler.handle(buildNotifyCall(serial = i.toUInt(), summary = "Msg $i"))!!
                DbusReader(rep.body).readUInt32()
            }
        assertEquals(5, backend.posted.size)
        assertEquals(ids[4], ids[5])
        assertEquals(ids[4], ids[6])
        assertNotNull(backend.posted.values.last().onlyAlertOnce)
        assertFalse(backend.posted.isEmpty())
    }
}
