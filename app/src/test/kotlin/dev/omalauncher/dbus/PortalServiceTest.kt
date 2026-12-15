package dev.omalauncher.dbus

import dev.omalauncher.system.NotifyAction
import dev.omalauncher.system.NotifyBackend
import dev.omalauncher.system.NotifyHub
import dev.omalauncher.system.NotifyRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class PortalServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeBackend : NotifyBackend {
        val posted = LinkedHashMap<String, NotifyRequest>()
        private val idToKey = HashMap<Int, String>()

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
            val k = request.key ?: id.toString()
            idToKey[id] = k
            posted[k] = request
        }

        override fun cancel(id: Int) {
            idToKey.remove(id)?.let { posted.remove(it) }
        }
    }

    @Test
    fun settingsReadAllAndThemeChangeSignal() {
        var snapshot = PortalSettingsSnapshot.fromHex("#ff0080", dark = true)
        val signals = ArrayList<DbusMessage>()
        val handler =
            PortalHandler(
                currentSettings = { snapshot },
                emitSignal = { signals += it },
            )

        val readAllBody = DbusWriter().apply { writeStringArray(listOf("org.freedesktop.*")) }.toByteArray()
        val reply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 1u,
                    path = PortalHandler.PORTAL_PATH,
                    interfaceName = PortalHandler.SETTINGS_IFACE,
                    member = "ReadAll",
                    signature = "as",
                    body = readAllBody,
                ),
            )!!
        assertEquals(DbusType.METHOD_RETURN, reply.type)
        val all = DbusReader(reply.body).readValue("a{sa{sv}}") as List<*>
        assertEquals(1, all.size)

        val readBody =
            DbusWriter().apply {
                writeString(PortalHandler.APPEARANCE_NS)
                writeString("color-scheme")
            }.toByteArray()
        val readReply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 2u,
                    path = PortalHandler.PORTAL_PATH,
                    interfaceName = PortalHandler.SETTINGS_IFACE,
                    member = "Read",
                    signature = "ss",
                    body = readBody,
                ),
            )!!
        assertEquals(PortalSettingsSnapshot.COLOR_SCHEME_DARK, DbusReader(readReply.body).readValue("v"))

        handler.notifySettingsChanged()
        assertEquals(2, signals.size)
        signals.clear()

        snapshot = PortalSettingsSnapshot.fromHex("#ff0080", dark = false)
        handler.notifySettingsChanged()
        assertEquals(1, signals.size)
        assertEquals("SettingChanged", signals[0].member)
    }

    @Test
    fun fileChooserOpenFileStagesVerifiedCopiesAndEnforcesSizeCap() {
        val hostRoot = tmp.newFolder("portal-files")
        val files = PortalFiles(hostRoot, "/run/user/0/portal-files", maxFileBytes = 16L, maxTotalBytes = 24L, watchSaveFile = false)
        val handler =
            PortalHandler(
                currentSettings = { PortalSettingsSnapshot.fromHex(null, true) },
                files = files,
                pickOpenFiles = { _, _, _ ->
                    listOf(
                        PortalIncomingFile("a.txt", 5L) { ByteArrayInputStream("hello".toByteArray()) },
                        PortalIncomingFile("../a.txt", 5L) { ByteArrayInputStream("world".toByteArray()) },
                    )
                },
            )
        val body =
            DbusWriter().apply {
                writeObjectPath("/org/freedesktop/portal/desktop/request/1")
                writeString("org.gnome.App")
                writeString("")
                writeString("Open")
                writeDict { writeStringVariantEntry("multiple", "b") { writeBoolean(true) } }
            }.toByteArray()
        val reply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 10u,
                    path = PortalHandler.PORTAL_PATH,
                    interfaceName = PortalHandler.FILE_CHOOSER_IFACE,
                    member = "OpenFile",
                    signature = "osssa{sv}",
                    body = body,
                ),
            )!!
        val reader = DbusReader(reply.body)
        assertEquals(PortalHandler.RESPONSE_SUCCESS, reader.readUInt32())
        val results = reader.readHintsDict()
        @Suppress("UNCHECKED_CAST")
        val uris = results["uris"] as List<String>
        assertEquals(2, uris.size)
        assertEquals("file:///run/user/0/portal-files/1/a.txt", uris[0])
        assertEquals("file:///run/user/0/portal-files/1/a (1).txt", uris[1])
        assertEquals("hello", File(hostRoot, "1/a.txt").readText())
        assertEquals("world", File(hostRoot, "1/a (1).txt").readText())

        val tooBig = files.stageOpen("2", listOf(PortalIncomingFile("big.bin", 32L) { ByteArrayInputStream(ByteArray(32)) }))
        assertTrue(tooBig is PortalStageResult.TooLarge)
        assertFalse(File(hostRoot, "2").exists())
    }

    @Test
    fun fileChooserSaveFileHandlesWriteBackConflictAndRevokedAccess() {
        val hostRoot = tmp.newFolder("portal-save")
        val issues = ArrayList<Pair<File, Boolean>>()
        val files =
            PortalFiles(
                hostRoot = hostRoot,
                guestRoot = "/run/user/0/portal-files",
                onSaveIssue = { file, conflict -> issues += file to conflict },
                watchSaveFile = false,
            )
        var meta = PortalSaveMeta("out.txt", 100L)
        var allowWrite = true
        val writtenBytes = ArrayList<ByteArray>()
        val dest =
            object : PortalSaveDestination {
                override fun readMeta() = meta

                override fun writeFrom(file: File): Boolean {
                    if (!allowWrite) return false
                    writtenBytes += file.readBytes()
                    return true
                }
            }
        val handler =
            PortalHandler(
                currentSettings = { PortalSettingsSnapshot.fromHex(null, true) },
                files = files,
                pickSaveDestination = { _, _, _ -> dest },
            )
        val body =
            DbusWriter().apply {
                writeObjectPath("/org/freedesktop/portal/desktop/request/save1")
                writeString("org.gnome.App")
                writeString("")
                writeString("Save")
                writeDict { writeStringVariantEntry("current_name", "s") { writeString("out.txt") } }
            }.toByteArray()
        val reply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 11u,
                    path = PortalHandler.PORTAL_PATH,
                    interfaceName = PortalHandler.FILE_CHOOSER_IFACE,
                    member = "SaveFile",
                    signature = "osssa{sv}",
                    body = body,
                ),
            )!!
        assertEquals(PortalHandler.RESPONSE_SUCCESS, DbusReader(reply.body).readUInt32())
        File(hostRoot, "save1/out.txt").writeText("saved-data")
        assertEquals(PortalSaveFlushResult.Written, files.flushSave("save1"))
        assertEquals("saved-data", writtenBytes.single().decodeToString())
        assertFalse(File(hostRoot, "save1").exists())

        files.prepareSave("save2", "conflict.txt", dest)
        File(hostRoot, "save2/conflict.txt").writeText("keep-me")
        meta = PortalSaveMeta("conflict.txt", 200L)
        val conflictResult = files.flushSave("save2")
        assertTrue(conflictResult is PortalSaveFlushResult.Conflict)
        assertTrue(File(hostRoot, "save2/conflict.txt").isFile)
        assertTrue(issues.last().second)

        meta = PortalSaveMeta("revoked.txt", 200L)
        allowWrite = false
        files.prepareSave("save3", "revoked.txt", dest)
        File(hostRoot, "save3/revoked.txt").writeText("keep-me-too")
        val failedResult = files.flushSave("save3")
        assertTrue(failedResult is PortalSaveFlushResult.Failed)
        assertTrue(File(hostRoot, "save3/revoked.txt").isFile)
        assertFalse(issues.last().second)
    }

    @Test
    fun openUriNotificationAndInhibitWorkAndCleanUp() {
        val opened = ArrayList<String>()
        val signals = ArrayList<DbusMessage>()
        var inhibited = false
        val hub = NotifyHub()
        val backend = FakeBackend()
        val handler =
            PortalHandler(
                currentSettings = { PortalSettingsSnapshot.fromHex(null, true) },
                onOpenUri = { url ->
                    opened += url
                    true
                },
                hub = hub,
                backend = backend,
                busGeneration = 3,
                onInhibitChanged = { inhibited = it },
                emitSignal = { signals += it },
            )

        val uriBody =
            DbusWriter().apply {
                writeObjectPath("/org/freedesktop/portal/desktop/request/u1")
                writeString("")
                writeString("https://example.org")
                writeDict {}
            }.toByteArray()
        val uriReply =
            handler.handle(
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = 20u,
                    path = PortalHandler.PORTAL_PATH,
                    interfaceName = PortalHandler.OPEN_URI_IFACE,
                    member = "OpenURI",
                    signature = "ossa{sv}",
                    body = uriBody,
                ),
            )!!
        assertEquals(PortalHandler.RESPONSE_SUCCESS, DbusReader(uriReply.body).readUInt32())
        assertEquals(listOf("https://example.org"), opened)

        val inhibitBody =
            DbusWriter().apply {
                writeObjectPath("/org/freedesktop/portal/desktop/request/inh1")
                writeString("mpv")
                writeString("")
                writeUInt32(PortalHandler.INHIBIT_IDLE)
                writeDict {}
            }.toByteArray()
        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 21u,
                path = PortalHandler.PORTAL_PATH,
                interfaceName = PortalHandler.INHIBIT_IFACE,
                member = "Inhibit",
                signature = "ossua{sv}",
                body = inhibitBody,
            ),
        )
        assertTrue(inhibited)

        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 22u,
                path = "/org/freedesktop/portal/desktop/request/inh1",
                interfaceName = PortalHandler.REQUEST_IFACE,
                member = "Close",
            ),
        )
        assertFalse(inhibited)

        val notifyBody =
            DbusWriter().apply {
                writeString("org.gnome.App")
                writeString("n1")
                writeDict {
                    writeStringVariantEntry("title", "s") { writeString("Build finished") }
                    writeStringVariantEntry("body", "s") { writeString("Ready") }
                    writeStringVariantEntry("priority", "s") { writeString("high") }
                    writeStringVariantEntry("buttons", "aa{sv}") {
                        writeArray(4) {
                            writeDict {
                                writeStringVariantEntry("label", "s") { writeString("Open") }
                                writeStringVariantEntry("action", "s") { writeString("open") }
                            }
                        }
                    }
                }
            }.toByteArray()
        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 23u,
                path = PortalHandler.PORTAL_PATH,
                interfaceName = PortalHandler.NOTIFICATION_IFACE,
                member = "AddNotification",
                signature = "ssa{sv}",
                body = notifyBody,
            ),
        )
        val key = PortalHandler.portalNotifyKey(3, "org.gnome.App", "n1")
        val posted = backend.posted[key]
        assertNotNull(posted)
        assertEquals(listOf(NotifyAction("open", "Open")), posted!!.actions)

        handler.handle(
            DbusMessage(
                type = DbusType.METHOD_CALL,
                serial = 24u,
                path = PortalHandler.PORTAL_PATH,
                interfaceName = PortalHandler.NOTIFICATION_IFACE,
                member = "RemoveNotification",
                signature = "ss",
                body = DbusWriter().apply {
                    writeString("org.gnome.App")
                    writeString("n1")
                }.toByteArray(),
            ),
        )
        assertFalse(key in backend.posted)
    }

    @Test
    fun desktopPortalStorePersistsSettings() {
        val file = tmp.newFile("desktop-portal.json")
        val store = DesktopPortalStore(file)
        assertFalse(store.enabled)
        assertTrue(store.shareInSheet)

        store.setEnabled(true)
        store.setShareInSheet(false)

        val reloaded = DesktopPortalStore(file)
        assertTrue(reloaded.enabled)
        assertFalse(reloaded.shareInSheet)
    }
}
