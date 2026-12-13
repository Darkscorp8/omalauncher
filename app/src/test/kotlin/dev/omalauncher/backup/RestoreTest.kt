package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.json.JSONObject
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths
import java.util.zip.GZIPOutputStream

class RestoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var source: File
    private lateinit var backupFile: File
    private lateinit var target: File
    private lateinit var env: FakeRestoreEnv
    private var archives = 0

    private val layout = "version = 1\n[[page]]\ntiles = [ { widget = \"clock.owl\" } ]\n"
    private val oldLayout = "version = 1\n[[page]]\ntiles = [ { widget = \"old.owl\" } ]\n"
    private val clock = "widget {\n meta { owl: 12 }\n Text { text: \"12:00\" }\n}\n"
    private val oldClock = "widget {\n meta { owl: 12 }\n Text { text: \"old\" }\n}\n"
    private val secretWidget = "widget {\n meta { owl: 12 }\n state token = null secret\n Text { text: \"x\" }\n}\n"
    private val managed = "{\"widgets/clock.owl\":\"abc\"}"
    private val launcherIds =
        listOf("home-layout", "style", "widgets", "widget-values", "themes", "launcher-managed", "prefs-launcher", "prefs-widget-grid", "prefs-shortcuts")
    private val newState: Map<String, Any?> =
        mapOf(
            "home-layout" to layout,
            "style" to true,
            "widgets" to clock,
            "widget-values" to "{}",
            "themes" to "bg = \"#000\"",
            "launcher-managed" to managed,
            "prefs-launcher" to "grid",
            "prefs-widget-grid" to 2,
            "prefs-shortcuts" to "app:a",
        )
    private val oldState: Map<String, Any?> =
        mapOf(
            "home-layout" to oldLayout,
            "style" to false,
            "widgets" to oldClock,
            "widget-values" to "{\"old\":true}",
            "themes" to "bg = \"#111\"",
            "launcher-managed" to "{}",
            "prefs-launcher" to "OLD",
            "prefs-widget-grid" to 9,
            "prefs-shortcuts" to "OLD",
        )

    @Before
    fun setUp() {
        source = sourceTree()
        backupFile = capture(source)
        freshEnv()
    }

    private fun freshEnv() {
        target = tmp.newFolder()
        env = FakeRestoreEnv(target)
        write(target, "home/layout.toml", oldLayout)
        write(target, "style/style.toml", "version = 1\n")
        write(target, "widgets/clock.owl", oldClock)
        write(target, "widget-state/clock.json", "{\"old\":true}")
        write(target, "themes/dark/colors.toml", "bg = \"#111\"")
        write(target, "launcher-managed.json", "{}")
        env.stores["launcher"] = hashMapOf("layout" to "OLD", "keep" to 1)
        env.stores["widget_grid"] = hashMapOf("row" to 9)
        env.stores["shortcuts"] = hashMapOf("first" to "OLD")
    }

    private fun write(
        root: File,
        rel: String,
        text: String,
    ) {
        File(root, rel).also {
            Files.createDirectories(it.toPath().parent)
            it.writeText(text)
        }
    }

    private fun text(rel: String): String? = File(target, rel).takeIf { it.isFile }?.readText()

    private fun state(id: String): Any? =
        when (id) {
            "home-layout" -> text("home/layout.toml")
            "style" -> text("style/style.toml")?.contains("Hack")
            "widgets" -> text("widgets/clock.owl")
            "widget-values" -> text("widget-state/clock.json")
            "themes" -> text("themes/dark/colors.toml")
            "launcher-managed" -> text("launcher-managed.json")
            "prefs-launcher" -> env.stores["launcher"]?.get("layout")
            "prefs-widget-grid" -> env.stores["widget_grid"]?.get("row")
            "prefs-shortcuts" -> env.stores["shortcuts"]?.get("first")
            else -> error("no state for $id")
        }

    private fun assertSections(applied: Collection<String>) {
        for (id in launcherIds) {
            assertEquals(id, if (id in applied) newState[id] else oldState[id], state(id))
        }
    }

    private fun sourceTree(): File {
        val src = tmp.newFolder("source")
        write(src, "home/layout.toml", layout)
        write(src, "style/style.toml", "version = 1\nfont = \"Hack\"\n")
        write(src, "widgets/clock.owl", clock)
        write(src, "widget-state/clock.json", "{}")
        write(src, "widget-state/clock.secret", "sealed")
        write(src, "themes/dark/colors.toml", "bg = \"#000\"")
        write(src, "launcher-managed.json", managed)
        write(src, "voip-calls.json", "[]")
        return src
    }

    private fun capture(src: File): File {
        val prefs =
            mapOf(
                "launcher" to mapOf("setup_done" to true, "layout" to "grid", "columns" to 4, "tags" to setOf("b", "a")),
                "widget_grid" to mapOf("row" to 2),
                "shortcuts" to mapOf("first" to "app:a"),
                "calls" to mapOf("log" to "y"),
                "link" to mapOf("secret" to "x"),
            )
        val plan =
            runBlocking {
                BackupSource(src, { name -> prefs[name].orEmpty() }, { 0b110_100_100 }, 42)
                    .plan(Selection.portable(encrypted = false), linux = BackupSource.Linux.NotInstalled, created = 1_000L)
            }
        val archive = File(tmp.root, "archive-${archives++}.omabackup")
        BackupExport.create(archive, plan, passphrase = null)
        return archive
    }

    private fun pass() = "pass".toCharArray()

    private fun archive(
        vararg items: Item,
        sections: List<String> = listOf("widgets"),
        format: Int = BackupFormat.FORMAT,
        encrypted: Boolean = false,
    ): File {
        val file = File(tmp.root, "made-${archives++}.omabackup")
        val manifest = Manifest(Manifest.Source.APP, created = 2_000L, sections = sections, appVersionCode = 42, format = format)
        BackupWriter.write(file, manifest, items.toList(), passphrase = if (encrypted) pass() else null, iterations = 1_000)
        return file
    }

    private fun bytesItem(
        path: String,
        bytes: ByteArray,
        mode: Int = 0b110_100_100,
    ) = Item.Regular(path, bytes.size.toLong(), mode) { bytes.inputStream() }

    private fun item(
        path: String,
        text: String,
    ) = bytesItem(path, text.toByteArray())

    private fun prefsItem(
        name: String,
        values: Map<String, Any?>,
    ) = bytesItem("prefs/$name", PreferenceJson.encode(values))

    private fun preview(
        file: File,
        passphrase: CharArray? = null,
    ) = BackupRestore(env).preview(file, passphrase)

    private fun restore(
        file: File,
        passphrase: CharArray? = null,
    ): RestoreReport {
        val backup = BackupRestore(env)
        return backup.restore(backup.preview(file, passphrase))
    }

    private fun symlinksWork(): Boolean {
        val probe = File(tmp.root, "probe")
        return try {
            Files.createSymbolicLink(Paths.get(probe.path), Paths.get("target"))
            Files.delete(Paths.get(probe.path))
            true
        } catch (e: Exception) {
            false
        }
    }

    @Test
    fun aBackupRestoresTheLauncherSectionsThroughTheirReaders() {
        val report = restore(backupFile)

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(launcherIds, report.applied)
        assertEquals(layout, text("home/layout.toml"))
        assertEquals(clock, text("widgets/clock.owl"))
        assertEquals("{}", text("widget-state/clock.json"))
        assertFalse(File(target, "widget-state/clock.secret").exists())
        assertEquals(managed, text("launcher-managed.json"))
        assertTrue(text("style/style.toml")!!.contains("Hack"))
        assertEquals(mapOf("layout" to "grid", "columns" to 4, "tags" to setOf("a", "b")), env.stores["launcher"])
        assertEquals(mapOf("row" to 2), env.stores["widget_grid"])
        assertEquals(mapOf("first" to "app:a"), env.stores["shortcuts"])
    }

    @Test
    fun theLauncherSectionsOfABackupAreApplyInTheRegistryOrder() {
        assertEquals(launcherIds, preview(backupFile).launcherSections.map { it.id })
    }

    @Test
    fun deviceBoundThingsAreNeverRestored() {
        val file =
            archive(
                item("launcher/home/layout.toml", layout),
                item("launcher/widget-state/clock.secret", "sealed"),
                item("launcher/voip-calls.json", "[]"),
                item("launcher/arch/var/lib/omalauncher-link/host_key", "key"),
                item("launcher/rootfs-steps.json", "{}"),
                item("launcher/widgets/clock.owl", clock),
                prefsItem("calls", mapOf("log" to "y")),
                prefsItem("launcher", mapOf("setup_done" to true, "layout" to "grid")),
                sections = listOf("home-layout", "widgets", "prefs-launcher"),
            )

        val preview = preview(file)
        val report = BackupRestore(env).restore(preview)

        assertEquals(5, preview.refused[Omission.DEVICE_BOUND] ?: 0)
        assertFalse(File(target, "widget-state/clock.secret").exists())
        assertFalse(File(target, "voip-calls.json").exists())
        assertFalse(File(target, "arch").exists())
        assertFalse(File(target, "rootfs-steps.json").exists())
        assertNull(env.stores["calls"])
        assertEquals(mapOf("layout" to "grid"), env.stores["launcher"])
        assertTrue(report.failed.isEmpty())
    }

    @Test
    fun anUnreadablePreferencesFileIsLeftAloneAndReported() {
        val file =
            archive(
                item("launcher/widgets/clock.owl", clock),
                item("launcher/home/layout.toml", layout),
                item("prefs/widget_grid", "not versioned"),
                prefsItem("launcher", mapOf("layout" to "grid")),
                sections = listOf("widgets", "home-layout", "prefs-widget-grid", "prefs-launcher"),
            )

        val preview = preview(file)
        val report = BackupRestore(env).restore(preview)

        assertEquals(listOf("widget_grid"), preview.unreadable)
        assertEquals(listOf("prefs-widget-grid: not readable"), report.skipped)
        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(mapOf("row" to 9), env.stores["widget_grid"])
        assertEquals("grid", env.stores["launcher"]?.get("layout"))
        assertEquals(layout, text("home/layout.toml"))
        assertEquals(clock, text("widgets/clock.owl"))
    }

    @Test
    fun aTraversalEntryRefusesTheWholeBackupAndTouchesNothing() {
        val file = File(tmp.root, "evil.omabackup")
        craft(file, listOf(BackupFormat.MANIFEST to manifestBytes(), "launcher/../../escape" to "x".toByteArray()))

        val failure = assertThrows(BackupException::class.java) { preview(file) }

        assertEquals(Reason.UNSAFE_ENTRY, failure.reason)
        assertFalse(File(target.parentFile, "escape").exists())
        assertEquals(oldClock, text("widgets/clock.owl"))
    }

    @Test
    fun aLinkOutsideTheLinuxHomeRefusesTheWholeBackupBeforeAnyWrite() {
        val file =
            archive(
                item("launcher/home/layout.toml", layout),
                item("launcher/widgets/clock.owl", clock),
                Item.Link("launcher/widgets/evil.owl", "/etc/passwd"),
            )

        val preview = preview(file)
        val failure = assertThrows(BackupException::class.java) { BackupRestore(env).restore(preview) }

        assertEquals(Reason.UNSAFE_ENTRY, failure.reason)
        assertEquals(oldClock, text("widgets/clock.owl"))
        assertEquals(oldLayout, text("home/layout.toml"))
        assertEquals("OLD", env.stores["launcher"]?.get("layout"))
    }

    @Test
    fun aGuestFileReachedThroughALinkIsRefusedAndNothingIsWrittenOutside() {
        Assume.assumeTrue(symlinksWork())
        val outside = tmp.newFolder("outside")
        val file =
            archive(
                Item.Link("guest/home/escape", outside.absolutePath),
                item("guest/home/escape/owned.txt", "nope"),
                sections = listOf("guest-home"),
                encrypted = true,
            )

        val failure = assertThrows(BackupException::class.java) { restore(file, pass()) }

        assertEquals(Reason.UNSAFE_ENTRY, failure.reason)
        assertFalse(File(outside, "owned.txt").exists())
    }

    @Test
    fun aBackupThatNeedsMoreSpaceThanThePhoneHasIsRefusedBeforeAnyWrite() {
        env.space = 1

        val failure = assertThrows(BackupException::class.java) { restore(backupFile) }

        assertEquals(Reason.LIMIT, failure.reason)
        assertSections(emptyList())
    }

    @Test
    fun aNewerFormatIsRefusedBeforeAnythingIsRead() {
        val file = archive(item("launcher/widgets/clock.owl", clock), format = BackupFormat.FORMAT + 1)

        val failure = assertThrows(BackupException::class.java) { preview(file) }

        assertEquals(Reason.NEWER_FORMAT, failure.reason)
    }

    @Test
    fun sectionsThisLauncherDoesNotKnowAreReportedAndTheRestGoesThrough() {
        val file =
            archive(
                item("launcher/widgets/clock.owl", clock),
                sections = listOf("widgets", "future-part"),
            )

        val preview = preview(file)
        val report = BackupRestore(env).restore(preview)

        assertEquals(listOf("future-part"), preview.unknownSections)
        assertEquals(listOf("widgets"), report.applied)
        assertTrue(report.failed.isEmpty())
    }

    @Test
    fun aWidgetThatDeclaresASecretIsListedSoItsSecretsAreAskedForAgain() {
        val file = archive(item("launcher/widgets/token.owl", secretWidget), item("launcher/widgets/clock.owl", clock))

        assertEquals(listOf("token.owl"), preview(file).secretWidgets)
    }

    @Test
    fun aFailingSectionIsPutBackAndOnlyTheOnesBeforeItStayNew() {
        for ((index, id) in launcherIds.withIndex()) {
            freshEnv()
            env.failAt = "apply:$id"

            val report = restore(backupFile)

            assertEquals(launcherIds.take(index), report.applied)
            assertEquals(listOf("$id: disk gone"), report.failed)
            assertSections(launcherIds.take(index))
        }
    }

    @Test
    fun aKilledRestoreIsPutBackOnTheNextStart() {
        for ((index, id) in launcherIds.withIndex()) {
            freshEnv()
            env.failAt = "apply:$id"
            env.failWith = Error("killed")

            assertThrows(Error::class.java) { restore(backupFile) }
            env.failAt = null
            BackupRestore(env).recover()

            assertSections(launcherIds.take(index))
        }
    }

    @Test
    fun aKilledRestoreBeforeAnySectionIsAppliedLeavesEverythingAsItWas() {
        for (stage in listOf("staged", "snapshot")) {
            freshEnv()
            env.failAt = stage
            env.failWith = Error("killed")

            assertThrows(Error::class.java) { restore(backupFile) }
            env.failAt = null
            BackupRestore(env).recover()

            assertSections(emptyList())
        }
    }

    @Test
    fun undoPutsBackWhatWasThereBeforeTheLastRestore() {
        restore(backupFile)
        assertSections(launcherIds)

        val undone = BackupRestore(env).undo()

        assertTrue(undone!!.failed.toString(), undone.failed.isEmpty())
        assertSections(emptyList())
        assertFalse(BackupRestore(env).status().undoable)
    }

    @Test
    fun aSecondRestoreReplacesWhatTheFirstOneCanUndo() {
        restore(backupFile)
        val second = archive(item("launcher/widgets/clock.owl", "SECOND"), sections = listOf("widgets"))

        restore(second)
        assertEquals("SECOND", text("widgets/clock.owl"))

        BackupRestore(env).undo()

        assertEquals(clock, text("widgets/clock.owl"))
        assertEquals(layout, text("home/layout.toml"))
    }

    @Test
    fun linuxPartsWaitForLinuxAndThenApplyWithoutOverwritingWhatTheInstallManages() {
        Assume.assumeTrue(symlinksWork())
        val file =
            archive(
                item("guest/home/.bashrc", "from backup"),
                item("guest/home/.config/managed.conf", "from backup"),
                bytesItem("guest/home/bin/tool", "tool".toByteArray(), mode = 0b111_101_101),
                Item.Link("guest/home/bin/alias", "tool"),
                item("guest/system-layer/pacman-native.txt", "base\nvim\n"),
                item("guest/system-layer/pacman-foreign.txt", "yay-bin\n"),
                item("guest/system-layer/etc/hosts", "127.0.0.1 old"),
                sections = listOf("guest-home", "guest-packages"),
                encrypted = true,
            )

        val first = restore(file, pass())

        assertTrue(first.applied.isEmpty())
        assertEquals(setOf(BackupRestore.HOME_PART, BackupRestore.SYSTEM_PART), first.waiting.toSet())
        val home = tmp.newFolder("linux-home")
        File(home, ".config").mkdirs()
        File(home, ".config/managed.conf").writeText("new install")
        env.home = home
        env.managed.add(File(home, ".config/managed.conf"))

        val second = BackupRestore(env).applyPendingGuest()

        assertTrue(second!!.failed.toString(), second.failed.isEmpty())
        assertEquals("from backup", File(home, ".bashrc").readText())
        assertEquals("new install", File(home, ".config/managed.conf").readText())
        assertEquals("tool", Files.readSymbolicLink(File(home, "bin/alias").toPath()).toString())
        assertEquals("127.0.0.1 old", File(home, "restored-from-backup/etc/hosts").readText())
        assertEquals(listOf("base", "vim"), BackupRestore(env).status().packages)
        assertNull(BackupRestore(env).applyPendingGuest())

        BackupRestore(env).packagesInstalled()

        assertTrue(BackupRestore(env).status().packages.isEmpty())
    }

    @Test
    fun aGuestLinkIsCreatedAsALinkEvenWhenItsTargetIsNotInsideTheHome() {
        Assume.assumeTrue(symlinksWork())
        val home = tmp.newFolder("linux-home-2")
        env.home = home
        val file = archive(Item.Link("guest/home/out", "/definitely/not/here"), sections = listOf("guest-home"), encrypted = true)

        val report = restore(file, pass())

        assertTrue(report.failed.isEmpty())
        assertEquals(Paths.get("/definitely/not/here"), Files.readSymbolicLink(File(home, "out").toPath()))
    }

    @Test
    fun membersAreClassifiedByTheRegistry() {
        assertTrue(RestoreTargets.classify("launcher/widgets/clock.owl", encrypted = false) is Target.Launcher)
        assertTrue(RestoreTargets.classify("launcher/widget-state/clock.secret", encrypted = false) is Target.Refused)
        assertTrue(RestoreTargets.classify("prefs/link", encrypted = false) is Target.Refused)
        assertTrue(RestoreTargets.classify("prefs/link", encrypted = true) is Target.Prefs)
        assertTrue(RestoreTargets.classify("guest/home/.bashrc", encrypted = true) is Target.Guest)
        assertTrue(RestoreTargets.classify("guest/home/.cache/x", encrypted = true) is Target.Refused)
        assertTrue(RestoreTargets.classify("elsewhere/x", encrypted = true) is Target.Refused)
    }

    private fun manifestBytes() = Manifest(Manifest.Source.APP, created = 1L, sections = emptyList()).toJson()

    private fun craft(
        file: File,
        entries: List<Pair<String, ByteArray>>,
    ) {
        val payload = ByteArrayOutputStream()
        GZIPOutputStream(payload).use { gz ->
            TarArchiveOutputStream(gz, "UTF-8").use { tar ->
                for ((name, bytes) in entries) {
                    val entry = TarArchiveEntry(name, true)
                    entry.size = bytes.size.toLong()
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        val header = BackupFormat.MAGIC + byteArrayOf(BackupFormat.ENVELOPE.toByte(), 0)
        file.writeBytes(header + payload.toByteArray())
    }

    @Test
    fun aRestoreKeepsARecoveryCopyFirst() {
        restore(backupFile)
        assertEquals(listOf("before restore"), env.recoveryCopies)
    }

    @Test
    fun aRestoreStopsBeforeChangingAnythingWhenTheRecoveryCopyFails() {
        env.recoveryFailure = BackupException(Reason.LIMIT, "no space for the copy")
        assertThrows(BackupException::class.java) { restore(backupFile) }
        assertSections(emptyList())
    }

    @Test
    fun aRestoredVoiceFileIsWrittenInTheCurrentFormat() {
        val file = archive(item("launcher/voice/settings.json", "{\"agent\":\"claude\",\"rate\":1.25}"), sections = listOf("voice-settings"))
        restore(file)
        val written = JSONObject(text("voice/settings.json")!!)
        assertEquals(1, written.getInt("v"))
        assertEquals("claude", written.getJSONObject("data").getString("agent"))
    }
}
