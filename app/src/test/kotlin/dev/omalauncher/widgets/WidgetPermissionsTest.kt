package dev.omalauncher.widgets

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Owner
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetPermissionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun twoCopiesWithOppositeGrantsDoNotCrossData() = runTest {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val program = Compiler.compile(
            """
            widget "loc" {
                meta { owl: 30 }
                source loc = android.location
                Text { text: loc.lat ?? "none" }
            }
            """.trimIndent(),
        )
        val req = RequestedAccess.from(program)
        perms.approveInstall("w1", WidgetOrigin.STORE, req)
        perms.sync(mapOf("w2" to ("b.owl" to req)), bundled = emptySet())

        val sharedLocation = MutableSharedFlow<Value>(replay = 1)
        sharedLocation.emit(Obj(mapOf("granted" to dev.omalauncher.widgets.lang.TRUE, "available" to dev.omalauncher.widgets.lang.TRUE, "lat" to dev.omalauncher.widgets.lang.Num(52.5))))
        var subscriptions = 0
        val base = fakeServices(
            androidRead = { if (it == "location") Obj(mapOf("granted" to dev.omalauncher.widgets.lang.TRUE, "lat" to dev.omalauncher.widgets.lang.Num(52.5))) else Null },
            androidFlow = {
                if (it == "location") {
                    subscriptions++
                    sharedLocation
                } else {
                    emptyFlow()
                }
            },
        )

        val s1 = ScopedServices("w1", base, perms)
        val s2 = ScopedServices("w2", base, perms)

        assertEquals(dev.omalauncher.widgets.lang.Num(52.5), s1.androidUpdates("location")!!.first().let { (it as Obj).fields["lat"] })
        assertEquals(1, subscriptions)

        val v2 = s2.androidUpdates("location")!!.first() as Obj
        assertEquals(FALSE, v2.fields["granted"])
        assertEquals(Null, v2.fields["lat"])
        assertEquals(1, subscriptions)
        assertEquals(FALSE, (s2.android("location") as Obj).fields["granted"])
    }

    @Test
    fun revocationMidReadStopsDeliveryAndClearsStaleDisplay() = runTest(UnconfinedTestDispatcher()) {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val program = Compiler.compile(
            """
            widget "notif" {
                meta { owl: 30 }
                source n = android.notifications
                Text { text: n.count }
            }
            """.trimIndent(),
        )
        val req = RequestedAccess.from(program)
        perms.approveInstall("w1", WidgetOrigin.STORE, req)

        val sharedNotif = MutableSharedFlow<Value>(replay = 1)
        sharedNotif.emit(Obj(mapOf("available" to dev.omalauncher.widgets.lang.TRUE, "count" to dev.omalauncher.widgets.lang.Num(3.0))))
        val base = fakeServices(androidFlow = { if (it == "notifications") sharedNotif else emptyFlow() })
        val scoped = ScopedServices("w1", base, perms)

        val received = mutableListOf<Value>()
        val job = launch { scoped.androidUpdates("notifications")!!.collect { received += it } }
        assertEquals(1, received.size)
        assertEquals(dev.omalauncher.widgets.lang.Num(3.0), (received.last() as Obj).fields["count"])

        perms.setPermission("w1", WidgetPermission.NOTIFICATIONS, false)
        assertEquals(2, received.size)
        assertEquals(FALSE, (received.last() as Obj).fields["available"])
        assertEquals(dev.omalauncher.widgets.lang.Num(0.0), (received.last() as Obj).fields["count"])

        sharedNotif.emit(Obj(mapOf("available" to dev.omalauncher.widgets.lang.TRUE, "count" to dev.omalauncher.widgets.lang.Num(9.0))))
        assertEquals(2, received.size)
        job.cancel()

        val inst = WidgetInstance(program, scoped, {})
        inst.write(0, Obj(mapOf("available" to dev.omalauncher.widgets.lang.TRUE, "count" to dev.omalauncher.widgets.lang.Num(3.0))))
        val genBefore = inst.permissionGeneration
        inst.revoke(setOf(WidgetPermission.NOTIFICATIONS))
        assertEquals(FALSE, (inst.read(0) as Obj).fields["available"])
        assertEquals(genBefore + 1, inst.permissionGeneration)
    }

    @Test
    fun changedOriginAndIncreasedScopeRequireFreshApproval() = runTest {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val p1 = Compiler.compile(
            """
            widget "net" {
                meta { owl: 30 }
                source data = http("https://api.example.com/v1")
                Text { text: data }
            }
            """.trimIndent(),
        )
        perms.approveInstall("w1", WidgetOrigin.STORE, RequestedAccess.from(p1))
        assertTrue(perms.allowsUrl("w1", "https://api.example.com/v2"))
        assertFalse(perms.allowsUrl("w1", "https://other.example.net/v1"))

        val p2 = Compiler.compile(
            """
            widget "net" {
                meta { owl: 30 }
                source data = http("https://api.example.com/v1")
                source extra = http("https://other.example.net/v1")
                source loc = android.location
                Text { text: data }
            }
            """.trimIndent(),
        )
        perms.sync(mapOf("w1" to ("net.owl" to RequestedAccess.from(p2))), bundled = emptySet())
        assertTrue(perms.allowsUrl("w1", "https://api.example.com/v1"))
        assertFalse(perms.allowsUrl("w1", "https://other.example.net/v1"))
        assertFalse(perms.allows("w1", WidgetPermission.LOCATION))

        val pending = perms.decision("w1")!!.pending()
        assertTrue(WidgetPermission.LOCATION in pending.permissions)
        assertTrue("https://other.example.net" in pending.origins)
    }

    @Test
    fun migrationPreservesExistingWithReviewWhileRestoreAndImportRequireApproval() {
        val file = tmp.newFile("widget-permissions.json").apply { delete() }
        val perms = WidgetPermissions(file)
        val program = Compiler.compile(
            """
            widget "sh" {
                source out = cmd("echo hi")
                Text { text: out }
            }
            """.trimIndent(),
        )
        val req = RequestedAccess.from(program)
        perms.sync(
            mapOf(
                "existing" to ("old.owl" to req),
                "imported" to ("new.owl" to req),
            ),
            bundled = emptySet(),
            existingBeforeMigration = setOf("existing"),
        )
        assertTrue(perms.allows("existing", WidgetPermission.GUEST))
        assertTrue(perms.decision("existing")!!.needsReview)
        assertEquals(WidgetOrigin.MIGRATED, perms.decision("existing")!!.origin)

        assertFalse(perms.allows("imported", WidgetPermission.GUEST))
        assertTrue(perms.decision("imported")!!.needsReview)

        WidgetPermissions.resetOnRestore(file.parentFile)
        val afterRestore = WidgetPermissions(file)
        afterRestore.sync(
            mapOf("existing" to ("controls.owl" to req)),
            bundled = setOf("controls.owl"),
            existingBeforeMigration = setOf("existing"),
        )
        assertFalse("An edited restored widget must require review", afterRestore.allows("existing", WidgetPermission.GUEST))
    }

    @Test
    fun aShippedFileLeftAwaitingReviewIsTrustedOnceItIsVerified() {
        val file = tmp.newFile("widget-permissions.json").apply { delete() }
        val program = Compiler.compile(
            """
            widget "sh" {
                source out = cmd("echo hi")
                Text { text: out }
            }
            """.trimIndent(),
        )
        val req = RequestedAccess.from(program)
        WidgetPermissions.resetOnRestore(file.parentFile)
        val perms = WidgetPermissions(file)
        perms.sync(mapOf("stock" to (".stock-drawer.owl" to req)), bundled = emptySet())
        assertFalse(perms.allows("stock", WidgetPermission.GUEST))

        perms.sync(mapOf("stock" to (".stock-drawer.owl" to req)), bundled = setOf(".stock-drawer.owl"), verifiedBundled = setOf(".stock-drawer.owl"))
        assertTrue(perms.allows("stock", WidgetPermission.GUEST))
        assertEquals(WidgetOrigin.BUNDLED, perms.decision("stock")!!.origin)
    }

    @Test
    fun remoteFilesAreIsolatedPerWidgetAndInvalidatedOnRevoke() = runTest {
        val cacheDir = tmp.newFolder("owl-files")
        var fetches = 0
        val rf = RemoteFiles(cacheDir, { 1000L }, { 1000L }) {
            fetches++
            "ok-$fetches".toByteArray()
        }
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val p = Compiler.compile(
            """
            widget "img" {
                meta { owl: 30 }
                Image { src: "https://cdn.example.com/a.png" }
            }
            """.trimIndent(),
        )
        perms.approveInstall("w1", WidgetOrigin.STORE, RequestedAccess.from(p))
        perms.sync(mapOf("w2" to ("w2.owl" to RequestedAccess.from(p))), bundled = emptySet())

        val base = fakeServices(remoteFile = { url, scope -> rf.get(url, scope) }, invalidateRemote = { rf.invalidate(it) })
        val s1 = ScopedServices("w1", base, perms)
        val s2 = ScopedServices("w2", base, perms)

        val f1 = s1.remoteFile("https://cdn.example.com/a.png")
        assertTrue(f1 != null && f1.isFile)
        assertNull(s2.remoteFile("https://cdn.example.com/a.png"))

        perms.setPermission("w1", WidgetPermission.NETWORK, false)
        s1.invalidateRemoteFiles("w1")
        assertFalse(f1!!.exists())
    }


    @Test
    fun scopedRemotePublicationRechecksTheActualGrantAfterFetch() = runTest {
        val cacheDir = tmp.newFolder("owl-files")
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val rf = RemoteFiles(cacheDir, { 1000L }, { 1000L }) {
            started.complete(Unit)
            finish.await()
            "protected".toByteArray()
        }
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val p = Compiler.compile(
            """
            widget "img" {
                meta { owl: 30 }
                Image { src: "https://cdn.example.com/a.png" }
            }
            """.trimIndent(),
        )
        perms.approveInstall("w1", WidgetOrigin.STORE, RequestedAccess.from(p))
        val unguarded = fakeServices(remoteFile = { _, _ -> error("scoped publication must receive the grant callback") })
        val base = object : Services by unguarded, ScopedRemoteFileAccess {
            override suspend fun remoteFileScoped(url: String, scopeKey: String, allowed: () -> Boolean): File? =
                rf.get(url, scopeKey, allowed)
        }
        val scoped = ScopedServices("w1", base, perms)
        val pending = async { scoped.remoteFile("https://cdn.example.com/a.png") }
        started.await()
        perms.setPermission("w1", WidgetPermission.NETWORK, false)
        finish.complete(Unit)
        assertNull(pending.await())
        assertFalse(cacheDir.resolve("w1").exists())
    }

    @Test
    fun aWidgetShowsItsImagesFromLinuxWithoutFilesButReadsNoFileWithoutIt() = runTest {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val icon = tmp.newFile("airplane.svg")
        val base = fakeServices(guestFile = { icon }, fileUpdates = { flowOf("secret") })
        val scoped = ScopedServices("w1", base, perms)
        assertEquals(icon, scoped.guestFile("~/.config/omalauncher/widgets/icons/airplane.svg"))
        assertEquals("", scoped.fileUpdates("~/notes.txt").first())
        perms.setPermission("w1", WidgetPermission.FILES, true)
        assertEquals("secret", scoped.fileUpdates("~/notes.txt").first())
    }

    @Test
    fun backgroundPermissionDialogAndDelayedCallbacksAreBlocked() = runTest {
        val perms = WidgetPermissions(tmp.newFile("perms.json"))
        val p = Compiler.compile(
            """
            widget "act" {
                meta { owl: 30 }
                source l = android.location
                Button { text: "go"; onTap: { location("request"); run("echo 1") } }
            }
            """.trimIndent(),
        )
        perms.approveInstall("w1", WidgetOrigin.STORE, RequestedAccess.from(p))

        var actCalled = 0
        var pendingRunCallback: ((ShellResult?) -> Unit)? = null
        val base = fakeServices(
            actCall = { _, _, done -> actCalled++; done() },
            runCall = { _, done -> pendingRunCallback = done },
        )
        var isFg = false
        val scoped = ScopedServices("w1", base, perms) { isFg }

        scoped.act("location", listOf(Str("request"))) {}
        assertEquals(0, actCalled)

        isFg = true
        scoped.act("location", listOf(Str("request"))) {}
        assertEquals(1, actCalled)

        var delivered: ShellResult? = null
        scoped.run("echo 1") { delivered = it }
        perms.setPermission("w1", WidgetPermission.GUEST, false)
        pendingRunCallback?.invoke(ShellResult("1", "", 0))
        assertEquals(-1, delivered!!.code)
    }

    private fun fakeServices(
        androidRead: (String) -> Value = { Null },
        androidFlow: (String) -> Flow<Value>? = { emptyFlow() },
        remoteFile: suspend (String, String) -> File? = { _, _ -> null },
        invalidateRemote: (String) -> Unit = {},
        actCall: (String, List<Value>, () -> Unit) -> Unit = { _, _, d -> d() },
        runCall: (String, (ShellResult?) -> Unit) -> Unit = { _, d -> d(ShellResult("", "", 0)) },
        guestFile: (String) -> File? = { null },
        fileUpdates: (String) -> Flow<String> = { emptyFlow() },
    ): Services =
        object : Services {
            override suspend fun cmd(command: String, timeoutSeconds: Int) = ShellResult("", "", 0)

            override suspend fun http(url: String, headers: Map<String, String>, timeoutSeconds: Int, body: ByteArray?, method: String, pin: String?) =
                ShellResult("", "", 0)

            override fun run(command: String, done: (ShellResult?) -> Unit) = runCall(command, done)

            override suspend fun stream(widgetId: String, command: String, onLine: suspend (String) -> Unit) {}

            override suspend fun android(name: String) = androidRead(name)

            override fun androidUpdates(name: String) = androidFlow(name)

            override fun act(name: String, args: List<Value>, done: () -> Unit) = actCall(name, args, done)

            override fun guestFile(path: String): File? = guestFile(path)

            override fun fileUpdates(path: String): Flow<String> = fileUpdates(path)

            override fun terminal(command: String?, fontSize: Double?, owner: Owner): EmbeddedTerminal? = null

            override fun browser(url: String?, js: Boolean, zoom: Double): EmbeddedBrowser? = null

            override suspend fun remoteFile(url: String, scopeKey: String): File? = remoteFile(url, scopeKey)

            override fun invalidateRemoteFiles(scopeKey: String) = invalidateRemote(scopeKey)
        }
}
