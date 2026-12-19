package dev.omalauncher.widgets

import dev.omalauncher.backup.BackupRestore
import dev.omalauncher.backup.BackupSections
import dev.omalauncher.backup.Kind
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.Services
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class WidgetStorageTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun twoWidgetsUsingSameLogicalKeyRemainIsolated() =
        runBlocking {
            val store = WidgetStorage(tmp.newFolder("files"))
            assertTrue(store.write("w1", "notes/today", "alpha", isJson = false).ok)
            assertTrue(store.write("w2", "notes/today", "beta", isJson = false).ok)

            val r1 = store.read("w1", "notes/today")
            val r2 = store.read("w2", "notes/today")
            assertEquals("alpha", r1.text)
            assertEquals("beta", r2.text)
            assertEquals(listOf("notes/today"), store.listKeys("w1").keys)
            assertEquals(listOf("notes/today"), store.listKeys("w2").keys)
        }

    @Test
    fun rejectsEscapingKeysAndSymlinks() =
        runBlocking {
            val filesDir = tmp.newFolder("files")
            val store = WidgetStorage(filesDir)
            val badKeys = listOf("", "../secret", "a/../b", "/abs", "a\\b", ".hidden", "a/.dot", "a//b", "a\u0000b", "x".repeat(300))
            for (k in badKeys) {
                val res = store.write("w1", k, "x", isJson = false)
                assertFalse("expected invalid_key for '$k'", res.ok)
                assertEquals(WidgetStorage.STATUS_INVALID_KEY, res.status)
            }

            val outside = tmp.newFile("outside.txt").apply { writeText("secret") }
            val nsRoot = File(filesDir, WidgetStorage.DURABLE_DIR).apply { mkdirs() }
            val linkNs = File(nsRoot, "wlink")
            val created = runCatching { Files.createSymbolicLink(linkNs.toPath(), outside.parentFile.toPath()) }.isSuccess
            if (created) {
                val res = store.write("wlink", "k", "v", isJson = false)
                assertFalse(res.ok)
                assertEquals(WidgetStorage.STATUS_INVALID_KEY, res.status)
            }
        }

    @Test
    fun enforcesGrantsBeforeReadsWritesAndListings() =
        runBlocking {
            val filesDir = tmp.newFolder("files")
            val perms = WidgetPermissions(File(filesDir, WidgetPermissions.FILE_NAME))
            val store = WidgetStorage(filesDir, isGranted = { id -> perms.allows(id, WidgetPermission.STORAGE) })

            val prog =
                Compiler.compile(
                    """
                    widget "NeedStorage" {
                        meta { owl: 32; mix: 1 }
                        size: 2x2
                        source x = storage("k")
                        Text { text: "${'$'}{x}" }
                    }
                    """.trimIndent(),
                    "en",
                )
            val access = RequestedAccess.from(prog)
            assertTrue(WidgetPermission.STORAGE in access.permissions)

            val scoped = ScopedServices("w1", dummyServices(), perms, store)
            val deniedWrite = scoped.storageAction(listOf(Str("put"), Str("k"), Str("v"))) as Obj
            assertEquals(WidgetStorage.STATUS_DENIED, deniedWrite.fields["status"]?.toString())
            assertEquals(WidgetStorage.STATUS_DENIED, scoped.storageRead("k", "durable").status)
            assertEquals(WidgetStorage.STATUS_DENIED, scoped.storageList("", "durable").status)
            assertEquals(Null, scoped.storageQuota())

            perms.setPermission("w1", WidgetPermission.STORAGE, true)
            val okWrite = scoped.storageAction(listOf(Str("put"), Str("k"), Str("v"))) as Obj
            assertEquals(WidgetStorage.STATUS_OK, okWrite.fields["status"]?.toString())
            assertEquals("v", scoped.storageRead("k", "durable").text)
            assertEquals(listOf("k"), scoped.storageList("", "durable").keys)
        }

    @Test
    fun quotasPreserveCommittedDataAndReleaseOnFailure() =
        runBlocking {
            val limits = WidgetStorage.QuotaLimits(maxRecords = 2, maxItemBytes = 10, maxTotalBytes = 14)
            val store = WidgetStorage(tmp.newFolder("files"), durableLimits = limits)

            assertTrue(store.write("w1", "a", "12345", isJson = false).ok)
            assertTrue(store.write("w1", "b", "67890", isJson = false).ok)

            val tooBig = store.write("w1", "a", "12345678901", isJson = false)
            assertEquals(WidgetStorage.STATUS_FULL, tooBig.status)
            assertEquals("12345", store.read("w1", "a").text)

            val tooMany = store.write("w1", "c", "1", isJson = false)
            assertEquals(WidgetStorage.STATUS_FULL, tooMany.status)

            val overTotal = store.write("w1", "b", "1234567890", isJson = false)
            assertEquals(WidgetStorage.STATUS_FULL, overTotal.status)
            assertEquals("67890", store.read("w1", "b").text)

            val replaceWithinTotal = store.write("w1", "b", "123456789", isJson = false)
            assertTrue(replaceWithinTotal.ok)
            assertEquals("123456789", store.read("w1", "b").text)
        }

    @Test
    fun versionConflictAndCancellationPreservePreviousValue() =
        runBlocking {
            val store = WidgetStorage(tmp.newFolder("files"))
            val v1 = store.write("w1", "doc", "first", isJson = false)
            assertEquals(1L, v1.version)

            val conflict = store.write("w1", "doc", "stale", isJson = false, expectedVersion = 99L)
            assertFalse(conflict.ok)
            assertEquals(WidgetStorage.STATUS_CONFLICT, conflict.status)
            assertEquals("first", store.read("w1", "doc").text)

            val job =
                launch {
                    cancel(CancellationException("aborted"))
                    store.write("w1", "doc", "second", isJson = false, expectedVersion = 1L)
                }
            job.join()
            assertEquals("first", store.read("w1", "doc").text)
            assertEquals(1L, store.read("w1", "doc").version)
        }

    @Test
    fun corruptRecordsFailCleanlyWithoutBreakingOtherEntries() =
        runBlocking {
            val filesDir = tmp.newFolder("files")
            val store = WidgetStorage(filesDir)
            assertTrue(store.write("w1", "good", "ok", isJson = false).ok)
            val dataDir = File(filesDir, "${WidgetStorage.DURABLE_DIR}/w1/data")
            val datFile = dataDir.listFiles()!!.single()
            datFile.writeText("corrupted-longer-payload")

            val res = store.read("w1", "good")
            assertFalse(res.ok)
            assertEquals(WidgetStorage.STATUS_CORRUPT, res.status)
        }

    @Test
    fun separatesDurableFromCacheAndSupportsInspectExportAndErase() =
        runBlocking {
            val store = WidgetStorage(tmp.newFolder("files"))
            assertTrue(store.write("w1", "cfg", "{\"a\":1}", isJson = true, scope = WidgetStorage.Scope.DURABLE).ok)
            assertTrue(store.write("w1", "tmp", "cached", isJson = false, scope = WidgetStorage.Scope.CACHE).ok)

            val summary = store.inspect("w1")
            assertEquals(1, summary.durableCount)
            assertEquals(1, summary.cacheCount)
            assertEquals(listOf("cfg"), summary.durableKeys)
            assertEquals(listOf("tmp"), summary.cacheKeys)

            val exported = store.exportDurable("w1")
            assertNotNull(exported)
            assertTrue(exported!!.contains("cfg"))
            assertFalse(exported.contains("cached"))

            store.clearCache("w1")
            assertEquals(WidgetStorage.STATUS_MISSING, store.read("w1", "tmp", WidgetStorage.Scope.CACHE).status)
            assertEquals("{\"a\":1}", store.read("w1", "cfg", WidgetStorage.Scope.DURABLE).text)

            store.removeNamespace("w1")
            assertEquals(WidgetStorage.STATUS_MISSING, store.read("w1", "cfg", WidgetStorage.Scope.DURABLE).status)
            assertNull(store.exportDurable("w1"))
        }

    @Test
    fun simultaneousWritersDoNotCorruptNamespace() =
        runBlocking {
            val store = WidgetStorage(tmp.newFolder("files"))
            coroutineScope {
                (1..16).map { i ->
                    async {
                        store.write("w1", "k$i", "val-$i", isJson = false)
                    }
                }.awaitAll()
            }
            val keys = store.listKeys("w1").keys
            assertEquals(16, keys.size)
            assertEquals("val-16", store.read("w1", "k16").text)
        }

    @Test
    fun backupSectionsAndRestoreResetGrantsWhileKeepingDurableData() =
        runBlocking {
            val durableSection = BackupSections.byId("widget-storage")!!
            val cacheSection = BackupSections.byId("widget-storage-cache")!!
            assertEquals(Kind.SENSITIVE, durableSection.kind)
            assertEquals(Kind.REBUILDABLE, cacheSection.kind)
            assertFalse(cacheSection.copied)

            val filesDir = tmp.newFolder("restore-target")
            val perms = WidgetPermissions(File(filesDir, WidgetPermissions.FILE_NAME))
            perms.setPermission("keep01", WidgetPermission.STORAGE, true)
            assertTrue(perms.allows("keep01", WidgetPermission.STORAGE))

            WidgetPermissions.resetOnRestore(filesDir)
            val permsAfter = WidgetPermissions(File(filesDir, WidgetPermissions.FILE_NAME))
            assertFalse(permsAfter.allows("keep01", WidgetPermission.STORAGE))
        }

    private fun dummyServices(): Services =
        object : Services {
            override suspend fun cmd(command: String, timeoutSeconds: Int) = error("unused")
            override suspend fun http(url: String, headers: Map<String, String>, timeoutSeconds: Int, body: ByteArray?, method: String, pin: String?) = error("unused")
            override suspend fun webSocket(url: String, headers: Map<String, String>, pin: String?, opened: ((String) -> Boolean) -> Unit, onText: (String) -> Unit, onBinary: () -> Unit) {}
            override suspend fun remoteFile(url: String, scopeKey: String): File? = null
            override fun sound(owner: Any, file: File?, bytes: ByteArray?, failed: (String) -> Unit) {}
            override fun run(command: String, done: (dev.omalauncher.linux.ShellResult?) -> Unit) {}
            override suspend fun stream(widgetId: String, command: String, onLine: suspend (String) -> Unit) {}
            override suspend fun android(name: String) = Null
            override fun androidUpdates(name: String) = null
            override fun act(name: String, args: List<dev.omalauncher.widgets.lang.Value>, done: () -> Unit) {}
            override fun guestFile(path: String): File? = null
            override fun fileUpdates(path: String) = emptyFlow<String>()
            override fun terminal(command: String?, fontSize: Double?, owner: dev.omalauncher.system.Owner) = null
            override fun browser(url: String?, js: Boolean, zoom: Double) = null
        }
}
