package dev.omalauncher.widgets.runtime

import android.graphics.Bitmap
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Owner
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.RequestedAccess
import dev.omalauncher.widgets.ScopedServices
import dev.omalauncher.widgets.WidgetOrigin
import dev.omalauncher.widgets.WidgetPermission
import dev.omalauncher.widgets.WidgetPermissions
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotificationFeedTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun record(
        key: String,
        postTimeMs: Long = 100_000L,
        ongoing: Boolean = false,
        foreground: Boolean = false,
        summary: Boolean = false,
        title: String = "Title $key",
        text: String = "Body $key",
        rank: Int? = null,
        progress: NotificationProgressRecord? = null,
        messages: List<NotificationMessageRecord> = emptyList(),
        imageLoader: (() -> Bitmap?)? = null,
    ) = NotificationRecord(
        key = key,
        id = key.hashCode(),
        tag = null,
        packageName = "com.example.app",
        appName = "Example",
        profile = null,
        title = title,
        text = text,
        postTimeMs = postTimeMs,
        whenMs = postTimeMs,
        clearable = !ongoing && !foreground,
        ongoing = ongoing,
        foreground = foreground,
        summary = summary,
        groupKey = "grp",
        group = "chat",
        sortKey = "01",
        category = "msg",
        channel = "messages",
        shortcut = "alice",
        rank = rank,
        importance = "high",
        silent = false,
        badge = !summary,
        subText = "work",
        summaryText = "2 new",
        bigText = "Expanded $key",
        lines = listOf("line 1", "line 2"),
        messages = messages,
        progress = progress,
        actions =
            listOf(
                NotificationActionRecord(
                    index = 0,
                    id = "$postTimeMs:0:Reply:true",
                    title = "Reply",
                    reply = true,
                    inputMode = "both",
                    inputs = listOf(NotificationInputRecord("in", "Reply", true, listOf("Yes", "No"))),
                    choices = listOf("Yes", "No"),
                    semantic = "reply",
                    contextual = false,
                ),
            ),
        imageLoader = imageLoader,
    )

    @Test
    fun distinguishesDeniedDisconnectedEmptyAndOkStates() {
        val store = NotificationSnapshotStore()
        val opts = NotificationFeedOptions()

        store.update(granted = false, connected = false, records = emptyList())
        val denied = store.feed(opts) as Obj
        assertEquals(FALSE, denied.fields["available"])
        assertEquals(Str("denied"), denied.fields["status"])

        store.update(granted = true, connected = false, records = emptyList())
        val disconnected = store.feed(opts) as Obj
        assertEquals(FALSE, disconnected.fields["available"])
        assertEquals(Str("disconnected"), disconnected.fields["status"])

        store.update(granted = true, connected = true, records = emptyList())
        val empty = store.feed(opts) as Obj
        assertEquals(TRUE, empty.fields["available"])
        assertEquals(Str("empty"), empty.fields["status"])
        assertEquals(Num(0.0), empty.fields["total"])

        store.update(granted = true, connected = true, records = listOf(record("k1")))
        val ok = store.feed(opts) as Obj
        assertEquals(TRUE, ok.fields["available"])
        assertEquals(Str("ok"), ok.fields["status"])
        assertEquals(Num(1.0), ok.fields["total"])
        assertEquals(TRUE, ok.fields["complete"])
    }

    @Test
    fun reachesOngoingSummaryUntitledAndPaginatesConsistentlyAcrossUpdates() {
        val store = NotificationSnapshotStore()
        val records =
            (1..120).map { i ->
                record(
                    key = "k$i",
                    postTimeMs = i * 1000L,
                    ongoing = i == 120,
                    foreground = i == 119,
                    summary = i == 118,
                    title = if (i == 117) "" else "T$i",
                    text = if (i == 117) "" else "B$i",
                    progress = if (i == 120) NotificationProgressRecord(40, 100, false) else null,
                )
            }
        val rev1 = store.update(granted = true, connected = true, records = records)
        val first = store.feed(NotificationFeedOptions(limit = 50)) as Obj
        assertEquals(Num(120.0), first.fields["total"])
        assertEquals(FALSE, first.fields["complete"])
        assertEquals(Num(rev1.toDouble()), first.fields["revision"])
        val firstItems = (first.fields["items"] as Lst).items
        assertEquals(50, firstItems.size)
        assertEquals(Str("k120"), (firstItems[0] as Obj).fields["key"])
        assertEquals(TRUE, (firstItems[0] as Obj).fields["ongoing"])
        assertEquals(TRUE, (firstItems[1] as Obj).fields["foreground"])
        assertEquals(TRUE, (firstItems[2] as Obj).fields["summary"])
        assertEquals(Str("k117"), (firstItems[3] as Obj).fields["key"])

        val cursor1 = (first.fields["cursor"] as Str).v
        store.update(granted = true, connected = true, records = records.drop(10) + record("k121", postTimeMs = 121_000L))

        val second = store.page(cursor1, 50) as Obj
        assertEquals(Str("ok"), second.fields["status"])
        assertEquals(Num(rev1.toDouble()), second.fields["revision"])
        assertEquals(FALSE, second.fields["complete"])
        val secondItems = (second.fields["items"] as Lst).items
        assertEquals(50, secondItems.size)
        assertEquals(Str("k70"), (secondItems[0] as Obj).fields["key"])

        val third = store.page((second.fields["cursor"] as Str).v, 50) as Obj
        assertEquals(TRUE, third.fields["complete"])
        assertEquals(Null, third.fields["cursor"])
        assertEquals(20, (third.fields["items"] as Lst).items.size)

        repeat(7) { idx -> store.update(granted = true, connected = true, records = listOf(record("new$idx"))) }
        val stale = store.page(cursor1, 50) as Obj
        assertEquals(Str("stale"), stale.fields["status"])
    }

    @Test
    fun detailReturnsMessagesAndMissingStatus() {
        val store = NotificationSnapshotStore()
        val msg = NotificationMessageRecord("Alice", "Hey", 100.0, false)
        store.update(
            granted = true,
            connected = true,
            records = listOf(record("chat1", messages = listOf(msg))),
        )
        val detail = store.detail("chat1") { "notif:1" } as Obj
        assertEquals(TRUE, detail.fields["available"])
        assertEquals(Str("Expanded chat1"), detail.fields["bigText"])
        assertEquals(Str("notif:1"), detail.fields["image"])
        assertEquals(1, (detail.fields["messages"] as Lst).items.size)

        val missing = store.detail("gone") { null } as Obj
        assertEquals(FALSE, missing.fields["available"])
        assertEquals(Str("missing"), missing.fields["status"])
    }

    @Test
    fun imageCacheEvictsAndRevokesByKeyProfileAndClear() {
        val cache = NotificationImageCache<ByteArray>(maxEntries = 2, maxBytes = 1024L) { it.size.toLong() }
        val bytes = ByteArray(16)
        val h1 = cache.put("k1", null, 1L, bytes)
        val h2 = cache.put("k2", "work", 2L, bytes)
        assertNotNull(cache.get(h1))
        assertNotNull(cache.get(h2))

        val h3 = cache.put("k3", "work", 3L, bytes)
        assertNull(cache.get(h1))
        assertNotNull(cache.get(h3))

        cache.revokeKey("k2")
        assertNull(cache.get(h2))

        cache.revokeProfile("work")
        assertNull(cache.get(h3))

        val h4 = cache.put("k4", null, 4L, bytes)
        cache.clear()
        assertNull(cache.get(h4))
    }

    @Test
    fun scopedServicesGateExtendedReadsActionsAndNotificationImages() {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val program =
            Compiler.compile(
                """
                widget "notif" {
                  meta { owl: 32; mix: 1 }
                  source n = android.notifications(all: true)
                  Text { text: n.status }
                }
                """.trimIndent(),
            )
        val req = RequestedAccess.from(program)
        perms.approveInstall("w1", WidgetOrigin.STORE, req)
        perms.sync(mapOf("w2" to ("b.owl" to req)), bundled = emptySet())

        var imageLookups = 0
        val delegate =
            object : Services {
                override suspend fun cmd(command: String, timeoutSeconds: Int) = ShellResult("", "", 0)
                override suspend fun http(url: String, headers: Map<String, String>, timeoutSeconds: Int, body: ByteArray?, method: String, pin: String?) = ShellResult("", "", 200)
                override fun run(command: String, done: (ShellResult?) -> Unit) = done(null)
                override suspend fun stream(widgetId: String, command: String, onLine: suspend (String) -> Unit) {}
                override suspend fun android(name: String): Value = Null
                override fun android(name: String, arg: Value?): Value = Obj(mapOf("available" to TRUE, "status" to Str("ok")))
                override fun androidUpdates(name: String): Flow<Value>? = emptyFlow()
                override fun androidImage(src: String): Bitmap? {
                    imageLookups++
                    return null
                }
                override fun notificationsRead(args: List<Value>): Value = Obj(mapOf("available" to TRUE, "status" to Str("ok")))
                override fun notificationControl(args: List<Value>): Value = Obj(mapOf("ok" to TRUE, "status" to Str("dispatched")))
                override fun act(name: String, args: List<Value>, done: () -> Unit) = done()
                override fun terminal(command: String?, fontSize: Double?, owner: Owner): EmbeddedTerminal? = null
                override fun browser(url: String?, js: Boolean, zoom: Double): EmbeddedBrowser? = null
                override fun guestFile(path: String): File? = null
                override fun fileUpdates(path: String): Flow<String> = emptyFlow()
            }

        val allowed = ScopedServices("w1", delegate, perms)
        val denied = ScopedServices("w2", delegate, perms)

        assertEquals(Str("ok"), (allowed.android("notifications", Obj(mapOf("all" to TRUE))) as Obj).fields["status"])
        assertEquals(Str("denied"), (denied.android("notifications", Obj(mapOf("all" to TRUE))) as Obj).fields["status"])
        assertEquals(Str("ok"), (allowed.notificationsRead(listOf(Str("detail"), Str("k"))) as Obj).fields["status"])
        assertEquals(Str("denied"), (denied.notificationsRead(listOf(Str("detail"), Str("k"))) as Obj).fields["status"])
        assertEquals(Str("dispatched"), (allowed.notificationControl(listOf(Str("dismiss"), Str("k"))) as Obj).fields["status"])
        assertEquals(Str("denied"), (denied.notificationControl(listOf(Str("dismiss"), Str("k"))) as Obj).fields["reason"])
        allowed.androidImage("notif:1")
        assertEquals(1, imageLookups)
        assertNull(denied.androidImage("notif:1"))
        assertEquals(1, imageLookups)

        perms.setPermission("w1", WidgetPermission.NOTIFICATIONS, false)
        assertNull(allowed.androidImage("notif:1"))
        assertEquals(1, imageLookups)
        assertEquals(Str("denied"), (allowed.notificationsRead(listOf(Str("detail"), Str("k"))) as Obj).fields["status"])
    }
}
