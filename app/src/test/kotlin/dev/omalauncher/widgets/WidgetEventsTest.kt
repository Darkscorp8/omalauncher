package dev.omalauncher.widgets

import dev.omalauncher.backup.BackupRestore
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.DropReason
import dev.omalauncher.widgets.runtime.PermissionChecker
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetEventBroker
import dev.omalauncher.widgets.runtime.WidgetInstance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WidgetEventsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun testServices(onEmit: (String, String, Value, Int, Set<String>) -> Unit): Services =
        object : Services {
            override suspend fun cmd(command: String, timeoutSeconds: Int) = error("unused")
            override suspend fun http(
                url: String,
                headers: Map<String, String>,
                timeoutSeconds: Int,
                body: ByteArray?,
                method: String,
                pin: String?,
            ) = error("unused")
            override suspend fun stream(widgetId: String, command: String, onLine: suspend (String) -> Unit) = error("unused")
            override fun run(command: String, done: (dev.omalauncher.linux.ShellResult?) -> Unit) {}
            override suspend fun android(name: String): Value = dev.omalauncher.widgets.lang.Null
            override suspend fun webSocket(
                url: String,
                headers: Map<String, String>,
                pin: String?,
                opened: ((String) -> Boolean) -> Unit,
                onText: (String) -> Unit,
                onBinary: () -> Unit,
            ) = error("unused")
            override fun act(name: String, args: List<Value>, done: () -> Unit) {}
            override fun guestFile(path: String): File? = null
            override fun fileUpdates(path: String) = kotlinx.coroutines.flow.emptyFlow<String>()
            override fun terminal(command: String?, fontSize: Double?, owner: dev.omalauncher.system.Owner) = null
            override fun browser(url: String?, js: Boolean, zoom: Double) = null
            override fun emitEvent(widgetId: String, port: String, value: Value, hop: Int, permissions: Set<String>) {
                onEmit(widgetId, port, value, hop, permissions)
            }
        }

    @Test
    fun `delivers ordered events after atomic commit and stops on disconnect`() {
        val dir = temp.newFolder()
        val connections = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        val perms = WidgetPermissions(File(dir, WidgetPermissions.FILE_NAME))
        lateinit var broker: WidgetEventBroker
        broker = WidgetEventBroker(connections, PermissionChecker { id, req -> req.all { perms.allows(id, it) } })
        val svc = testServices { id, port, v, hop, p -> broker.publish(id, port, v, hop, p) }

        val senderProg =
            Compiler.compile(
                """
                widget "sender" {
                  meta { owl: 32; mix: 1 }
                  output out: text
                  state s = 0
                  onTap: {
                    atomic {
                      s = s + 1
                      emit(out, "first")
                      emit(out, "second")
                    }
                  }
                  Text { text: "${'$'}{s}" }
                }
                """.trimIndent(),
                "en",
            )
        val receiverProg =
            Compiler.compile(
                """
                widget "receiver" {
                  meta { owl: 32; mix: 1 }
                  input incoming: text
                  state log = []
                  on incoming each { log = log + [value] }
                  Text { text: incoming ?? "none" }
                }
                """.trimIndent(),
                "en",
            )
        val thirdProg =
            Compiler.compile(
                """
                widget "third" {
                  meta { owl: 32; mix: 1 }
                  input out: text
                  Text { text: out ?? "none" }
                }
                """.trimIndent(),
                "en",
            )

        val sender = WidgetInstance(senderProg, svc, {}, owner = dev.omalauncher.system.Owner("w-sender", 1L))
        val receiver = WidgetInstance(receiverProg, svc, {}, owner = dev.omalauncher.system.Owner("w-receiver", 1L))
        val third = WidgetInstance(thirdProg, svc, {}, owner = dev.omalauncher.system.Owner("w-third", 1L))
        broker.register(sender)
        broker.register(receiver)
        broker.register(third)

        val conn = connections.connect("w-sender", "out", "w-receiver", "incoming")
        senderProg.onTap!!.run(sender.root, emptyList())

        val logSlot = receiverProg.globals.indexOfFirst { it.name == "log" }
        assertEquals(listOf(Str("first"), Str("second")), (receiver.read(logSlot) as dev.omalauncher.widgets.lang.Lst).items)
        val inSlot = thirdProg.inputs.single().slot
        assertEquals(dev.omalauncher.widgets.lang.Null, third.read(inSlot))

        connections.disconnect(conn.id)
        broker.onConnectionsChanged()
        senderProg.onTap!!.run(sender.root, emptyList())
        assertEquals(2, (receiver.read(logSlot) as dev.omalauncher.widgets.lang.Lst).items.size)
        assertEquals(DropReason.NO_CONNECTIONS, broker.recentDrops().last().reason)
    }

    @Test
    fun `aborted atomic transaction emits nothing`() {
        val dir = temp.newFolder()
        val connections = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        lateinit var broker: WidgetEventBroker
        broker = WidgetEventBroker(connections, PermissionChecker { _, _ -> true })
        val svc = testServices { id, port, v, hop, p -> broker.publish(id, port, v, hop, p) }

        val senderProg =
            Compiler.compile(
                """
                widget "sender" {
                  meta { owl: 32; mix: 1 }
                  output out: number
                  state x = 1
                  onTap: {
                    atomic {
                      emit(out, 42)
                      x = fmtNum(1, "bad")
                    }
                  }
                  Text { text: "ok" }
                }
                """.trimIndent(),
                "en",
            )
        val receiverProg =
            Compiler.compile(
                """
                widget "receiver" {
                  meta { owl: 32; mix: 1 }
                  input incoming: number
                  Text { text: "${'$'}{incoming ?? 0}" }
                }
                """.trimIndent(),
                "en",
            )
        val sender = WidgetInstance(senderProg, svc, {}, owner = dev.omalauncher.system.Owner("s", 1L))
        val receiver = WidgetInstance(receiverProg, svc, {}, owner = dev.omalauncher.system.Owner("r", 1L))
        broker.register(sender)
        broker.register(receiver)
        connections.connect("s", "out", "r", "incoming")

        runCatching { senderProg.onTap!!.run(sender.root, emptyList()) }
        assertEquals(dev.omalauncher.widgets.lang.Null, receiver.read(receiverProg.inputs.single().slot))
        assertEquals(0L, broker.stats().delivered)
    }

    @Test
    fun `terminates feedback loops at hop limit`() {
        val dir = temp.newFolder()
        val connections = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        lateinit var broker: WidgetEventBroker
        broker = WidgetEventBroker(connections, PermissionChecker { _, _ -> true }, maxHops = 3)
        val svc = testServices { id, port, v, hop, p -> broker.publish(id, port, v, hop, p) }

        val loopSrc =
            """
            widget "loop" {
              meta { owl: 32; mix: 1 }
              input ping: number
              output pong: number
              state count = 0
              on ping each {
                count = count + 1
                emit(pong, value + 1)
              }
              onTap: emit(pong, 1)
              Text { text: "${'$'}{count}" }
            }
            """.trimIndent()
        val progA = Compiler.compile(loopSrc, "en")
        val progB = Compiler.compile(loopSrc, "en")
        val a = WidgetInstance(progA, svc, {}, owner = dev.omalauncher.system.Owner("a", 1L))
        val b = WidgetInstance(progB, svc, {}, owner = dev.omalauncher.system.Owner("b", 1L))
        broker.register(a)
        broker.register(b)
        connections.connect("a", "pong", "b", "ping")
        connections.connect("b", "pong", "a", "ping")

        progA.onTap!!.run(a.root, emptyList())
        assertEquals(3L, broker.stats().delivered)
        assertEquals(DropReason.HOP_LIMIT, broker.recentDrops().last().reason)
    }

    @Test
    fun `blocks unauthorized forwarding and revokes on permission loss`() {
        val dir = temp.newFolder()
        val connections = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        val perms = WidgetPermissions(File(dir, WidgetPermissions.FILE_NAME))
        lateinit var broker: WidgetEventBroker
        broker = WidgetEventBroker(connections, PermissionChecker { id, req -> req.all { perms.allows(id, it) } })
        val svc = testServices { id, port, v, hop, p -> broker.publish(id, port, v, hop, p) }

        val progA =
            Compiler.compile(
                """
                widget "a" {
                  meta { owl: 32; mix: 1 }
                  output out: text requires notifications
                  onTap: emit(out, "secret-notif")
                  Text { text: "a" }
                }
                """.trimIndent(),
                "en",
            )
        val progB =
            Compiler.compile(
                """
                widget "b" {
                  meta { owl: 32; mix: 1 }
                  input inp: text
                  output out: text
                  on inp each { emit(out, value) }
                  Text { text: "b" }
                }
                """.trimIndent(),
                "en",
            )
        val progC =
            Compiler.compile(
                """
                widget "c" {
                  meta { owl: 32; mix: 1 }
                  input inp: text
                  Text { text: inp ?? "none" }
                }
                """.trimIndent(),
                "en",
            )
        perms.approveInstall("a", WidgetOrigin.LOCAL, RequestedAccess(setOf(WidgetPermission.NOTIFICATIONS)))
        perms.approveInstall("b", WidgetOrigin.LOCAL, RequestedAccess(setOf(WidgetPermission.NOTIFICATIONS)))
        perms.approveInstall("c", WidgetOrigin.LOCAL, RequestedAccess.EMPTY)

        val a = WidgetInstance(progA, svc, {}, owner = dev.omalauncher.system.Owner("a", 1L))
        val b = WidgetInstance(progB, svc, {}, owner = dev.omalauncher.system.Owner("b", 1L))
        val c = WidgetInstance(progC, svc, {}, owner = dev.omalauncher.system.Owner("c", 1L))
        broker.register(a)
        broker.register(b)
        broker.register(c)
        connections.connect("a", "out", "b", "inp")
        connections.connect("b", "out", "c", "inp")

        progA.onTap!!.run(a.root, emptyList())
        assertEquals(Str("secret-notif"), b.read(progB.inputs.single().slot))
        assertEquals(dev.omalauncher.widgets.lang.Null, c.read(progC.inputs.single().slot))
        assertEquals(DropReason.UNAUTHORIZED, broker.recentDrops().last().reason)

        perms.revokeAll("b")
        broker.onPermissionsChanged()
        progA.onTap!!.run(a.root, emptyList())
        assertEquals(1L, broker.stats().delivered)
    }

    @Test
    fun `drops events for paused receiver and oversized payloads`() {
        val dir = temp.newFolder()
        val connections = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        lateinit var broker: WidgetEventBroker
        broker = WidgetEventBroker(connections, PermissionChecker { _, _ -> true }, maxPayloadBytes = 32)
        val svc = testServices { id, port, v, hop, p -> broker.publish(id, port, v, hop, p) }

        val sProg =
            Compiler.compile(
                """
                widget "s" {
                  meta { owl: 32; mix: 1 }
                  output out: text
                  onTap: emit(out, "ok")
                  Text { text: "s" }
                }
                """.trimIndent(),
                "en",
            )
        val rProg =
            Compiler.compile(
                """
                widget "r" {
                  meta { owl: 32; mix: 1 }
                  input inp: text
                  Text { text: inp ?? "" }
                }
                """.trimIndent(),
                "en",
            )
        var paused = true
        val s = WidgetInstance(sProg, svc, {}, owner = dev.omalauncher.system.Owner("s", 1L))
        val r = WidgetInstance(rProg, svc, {}, owner = dev.omalauncher.system.Owner("r", 1L), eventAccepting = { !paused })
        broker.register(s)
        broker.register(r)
        connections.connect("s", "out", "r", "inp")

        sProg.onTap!!.run(s.root, emptyList())
        assertEquals(DropReason.RECEIVER_PAUSED, broker.recentDrops().last().reason)

        paused = false
        broker.publish("s", "out", Str("x".repeat(100)))
        assertEquals(DropReason.PAYLOAD_TOO_LARGE, broker.recentDrops().last().reason)
    }

    @Test
    fun `disables restored connections until reauthorized`() {
        val dir = temp.newFolder()
        val store = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        val c = store.connect("a", "out", "b", "inp")
        assertTrue(c.enabled)

        WidgetConnections.disableOnRestore(dir)
        val reloaded = WidgetConnections(File(dir, WidgetConnections.FILE_NAME))
        val restored = reloaded.all().single()
        assertFalse(restored.enabled)
        assertEquals(WidgetConnections.REASON_RESTORED, restored.disabledReason)

        reloaded.reauthorize(restored.id)
        assertTrue(reloaded.all().single().enabled)
    }
}
