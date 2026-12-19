package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.CLASSIC_COLUMNS
import dev.omalauncher.widgets.HomeAuthority
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeHistory
import dev.omalauncher.widgets.HomeSeed
import dev.omalauncher.widgets.SavedCopies
import dev.omalauncher.widgets.HomeStore
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetIdentity
import dev.omalauncher.widgets.lang.sha256Hex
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
        listOf("home-layout", "home-history", "style", "widgets", "widget-values", "themes", "launcher-managed", "prefs-launcher", "prefs-widget-grid", "prefs-shortcuts")
    private val newState: Map<String, Any?> =
        mapOf(
            "home-layout" to layout,
            "home-history" to 0,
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
            "home-history" to 1,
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
        HomeHistory(File(target, "home-history"), File(target, "widgets")).record(oldLayout)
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
            "home-history" -> HomeHistory(File(target, "home-history"), File(target, "widgets")).list.size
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
                item("launcher/always-allow.json", "{\"v\":1,\"data\":{\"scopes\":[{\"agent\":\"claude\",\"project\":\"\",\"keys\":[\"Write\"]}]}}"),
                item("launcher/widgets/clock.owl", clock),
                prefsItem("calls", mapOf("log" to "y")),
                prefsItem("launcher", mapOf("setup_done" to true, "layout" to "grid")),
                sections = listOf("home-layout", "widgets", "prefs-launcher"),
            )

        val preview = preview(file)
        val report = BackupRestore(env).restore(preview)

        assertEquals(6, preview.refused[Omission.DEVICE_BOUND] ?: 0)
        assertFalse(File(target, "widget-state/clock.secret").exists())
        assertFalse(File(target, "voip-calls.json").exists())
        assertFalse(File(target, "always-allow.json").exists())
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

            val incomplete = incompleteGroupIds(index)
            val expected = launcherIds.take(index).filterNot { it in incomplete }
            assertEquals(expected, report.applied)
            assertEquals(listOf("$id: disk gone"), report.failed)
            assertSections(expected)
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

            val incomplete = incompleteGroupIds(index)
            assertSections(launcherIds.take(index).filterNot { it in incomplete })
        }
    }

    private fun incompleteGroupIds(failedIndex: Int): Set<String> {
        val remaining = launcherIds.drop(failedIndex)
        val out = HashSet<String>()
        for (remId in remaining) {
            val s = BackupSections.byId(remId) ?: continue
            BackupSections.carriedBy(s).forEach { out += it.id }
            BackupSections.carriersOf(s).forEach { out += it.id }
            out += s.id
        }
        return out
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

    @Test
    fun aBackupFromAfterTheTakeoverRestoresTheFileWithItsFlagAndStartsFromTheFile() {
        val file = homeBackup(v2Home, launcher = takenOver(v2Home), grid = savedGrid, shortcuts = savedShortcuts)
        blankEnv()

        assertTrue(restore(file).failed.isEmpty())

        assertEquals(v2Home, text("home/layout.toml"))
        assertEquals(true, env.stores["launcher"]?.get(HomeAuthority.TOOK_OVER))
        val (start, seed) = restart()
        assertEquals(HomeAuthority.Start.Current, start)
        assertEquals(shapeOf(HomeSeed.fromText(v2Home)), shapeOf(seed))
    }

    @Test
    fun aBackupFromAfterTheTakeoverReplacesAnInstallThatTookOverBefore() {
        val file = homeBackup(v2Home, launcher = takenOver(v2Home), grid = savedGrid, shortcuts = savedShortcuts)
        write(target, "home/layout.toml", v2Home.replace("Mail", "Old mail"))
        env.stores["launcher"] = hashMapOf(HomeAuthority.TOOK_OVER to true, HomeStore.WRITTEN to "stale")

        assertTrue(restore(file).failed.isEmpty())

        assertEquals(v2Home, text("home/layout.toml"))
        val (start, seed) = restart()
        assertEquals(HomeAuthority.Start.Current, start)
        assertEquals(shapeOf(HomeSeed.fromText(v2Home)), shapeOf(seed))
    }

    @Test
    fun aBackupFromBeforeTheTakeoverStartsFromItsSavedCopiesAndTakesOverOnce() {
        val file = homeBackup(v1Home, launcher = unTakenOver(v1Home), grid = savedGrid, shortcuts = savedShortcuts)
        blankEnv()

        assertTrue(restore(file).failed.isEmpty())

        assertEquals(v1Home, text("home/layout.toml"))
        assertEquals(null, env.stores["launcher"]?.get(HomeAuthority.TOOK_OVER))
        val (start, seed) = restart()
        assertEquals(HomeAuthority.Start.Legacy(edited = false), start)
        assertEquals(mapOf("50-memory.owl" to 1, MAIL to 1), seed.pages[Screen.MAIN])
        assertEquals(listOf(MAIL), seed.items.map { it.item.key })
    }

    @Test
    fun aBackupFromBeforeTheTakeoverDropsTheFlagOfAnInstallThatTookOverBefore() {
        val file = homeBackup(v1Home, launcher = unTakenOver(v1Home), grid = savedGrid, shortcuts = savedShortcuts)
        env.stores["launcher"] = hashMapOf(HomeAuthority.TOOK_OVER to true, HomeStore.WRITTEN to "stale")
        write(target, "home/layout.toml", v2Home)

        assertTrue(restore(file).failed.isEmpty())

        assertEquals(v1Home, text("home/layout.toml"))
        assertEquals(null, env.stores["launcher"]?.get(HomeAuthority.TOOK_OVER))
        val (start, seed) = restart()
        assertEquals(HomeAuthority.Start.Legacy(edited = false), start)
        assertEquals(listOf(MAIL), seed.items.map { it.item.key })
    }

    @Test
    fun aBackupFromBeforeTheTakeoverWithNoLayoutFileOverATakenOverInstallStartsFromItsSavedCopies() {
        val file = homeBackup(null, launcher = mapOf("columns" to 6), grid = savedGrid, shortcuts = savedShortcuts)
        env.stores["launcher"] = hashMapOf(HomeAuthority.TOOK_OVER to true, HomeStore.WRITTEN to "stale")
        write(target, "home/layout.toml", v2Home)

        assertTrue(restore(file).failed.isEmpty())

        assertFalse(File(target, "home/layout.toml").exists())
        val (start, seed) = restart()
        assertEquals(HomeAuthority.Start.Fresh, start)
        assertEquals(listOf(MAIL), seed.items.map { it.item.key })
    }

    @Test
    fun anUnreadableLauncherPrefsHoldsBackTheHomeFileItCarries() {
        val file =
            archive(
                item("launcher/home/layout.toml", v1Home),
                item("prefs/launcher", "not versioned"),
                sections = listOf("home-layout", "prefs-launcher"),
            )
        write(target, "home/layout.toml", v2Home)
        env.stores["launcher"] = hashMapOf(HomeAuthority.TOOK_OVER to true)

        val preview = preview(file)
        val report = BackupRestore(env).restore(preview)

        assertEquals(listOf("launcher"), preview.unreadable)
        assertEquals(
            listOf("home-layout: prefs-launcher not readable", "home-history: prefs-launcher not readable", "prefs-launcher: not readable"),
            report.skipped,
        )
        assertTrue(report.applied.toString(), report.applied.isEmpty())
        assertEquals(v2Home, text("home/layout.toml"))
        assertEquals(hashMapOf(HomeAuthority.TOOK_OVER to true), env.stores["launcher"])
    }

    @Test
    fun aRestartWritesNothingAndABackupOfTheRestoredHomeRestoresTheSameLayout() {
        val first = homeBackup(v2Home, launcher = takenOver(v2Home), grid = savedGrid, shortcuts = savedShortcuts)
        blankEnv()
        assertTrue(restore(first).failed.isEmpty())
        val restored = text("home/layout.toml")!!
        assertEquals(restored, rendered(restored))

        val before = snapshotOf()
        val (_, once) = restart()
        val (start, twice) = restart()
        assertEquals(before, snapshotOf())
        assertEquals(HomeAuthority.Start.Current, start)
        assertEquals(shapeOf(once), shapeOf(twice))

        val second = homeBackup(text("home/layout.toml"), launcher = env.stores.getValue("launcher").mapValues { it.value!! }, grid = savedGrid, shortcuts = savedShortcuts)
        blankEnv()
        assertTrue(restore(second).failed.isEmpty())
        assertEquals(restored, text("home/layout.toml"))
        assertEquals(shapeOf(once), shapeOf(restart().second))
    }

    private val v1Home = "version = 1\ncolumns = 6\n[[page]]\ntiles = [ { widget = \"50-memory.owl\", x = 0, y = 0, w = 3, h = 4 }, { app = \"com.mail\", x = 3, y = 0 } ]\n"
    private val v2Source =
        """
        version = 2
        columns = 6
        [[page]]
        face = "terminal.owl"
        [[page]]
        tiles = [ { widget = "50-memory.owl", x = 0, y = 0, w = 3, h = 4 }, { app = "com.mail", x = 3, y = 0 }, { folder = "Work", apps = [ "app:com.slack/.Main@10" ], x = 4, y = 0 } ]
        [[item]]
        key = "app:com.mail/.Main"
        label = "Mail"
        component = "com.mail/.Main"
        [[item]]
        key = "app:com.slack/.Main@10"
        label = "Slack"
        component = "com.slack/.Main"
        profile = 10

        """.trimIndent() + "\n"
    private val v2Home = rendered(v2Source)
    private val savedGrid =
        "{\"v\":1,\"data\":{\"columns\":6,\"cells\":{\"50-memory.owl\":{\"x\":0,\"y\":0,\"w\":3,\"h\":4},\"app:com.mail/.Main\":{\"x\":3,\"y\":0,\"w\":1,\"h\":1}},\"pages\":{\"50-memory.owl\":1,\"app:com.mail/.Main\":1}}}"
    private val savedShortcuts =
        "{\"v\":1,\"data\":[{\"key\":\"app:com.mail/.Main\",\"label\":\"Mail\",\"component\":\"com.mail/.Main\",\"page\":1}]}"

    private fun blankEnv() {
        target = tmp.newFolder()
        env = FakeRestoreEnv(target)
    }

    private fun sha(text: String) = sha256Hex(text.toByteArray())

    private fun takenOver(home: String): Map<String, Any> = mapOf(HomeAuthority.TOOK_OVER to true, HomeStore.WRITTEN to sha(home))

    private fun unTakenOver(home: String): Map<String, Any> = mapOf(HomeStore.WRITTEN to sha(home))

    @Test
    fun anEncryptedBackupFromAfterTheHistoryRestoresItWithItsLayout() {
        val made = File(tmp.root, "made-history")
        HomeHistory(made, File(tmp.root, "made-widgets")).record(v2Home)
        val entries = made.listFiles().orEmpty().filter { it.isFile }.map { item("launcher/home-history/${it.name}", it.readText()) }
        val file = archive(item("launcher/home/layout.toml", v2Home), *entries.toTypedArray(), sections = listOf("home-layout", "home-history"), encrypted = true)
        blankEnv()

        assertTrue(restore(file, pass()).failed.isEmpty())

        assertEquals(v2Home, text("home/layout.toml"))
        val restored = HomeHistory(File(target, "home-history"), File(target, "widgets"))
        assertEquals(HomeHistory(made, File(tmp.root, "made-widgets")).list.map { it.digest }, restored.list.map { it.digest })
        assertEquals(0, restored.current)
    }

    @Test
    fun aBackupFromBeforeTheHistoryReplacesTheHistoryOfAnInstallThatHasOne() {
        val file = archive(item("launcher/home/layout.toml", v1Home), sections = listOf("home-layout"))
        blankEnv()
        HomeHistory(File(target, "home-history"), File(target, "widgets")).record(v2Home)
        assertEquals(1, HomeHistory(File(target, "home-history"), File(target, "widgets")).list.size)

        assertTrue(restore(file).failed.isEmpty())

        assertEquals(v1Home, text("home/layout.toml"))
        assertEquals(emptyList<HomeHistory.Entry>(), HomeHistory(File(target, "home-history"), File(target, "widgets")).list)
    }

    private fun homeBackup(
        home: String?,
        launcher: Map<String, Any>,
        grid: String,
        shortcuts: String,
    ): File {
        val src = tmp.newFolder()
        if (home != null) write(src, "home/layout.toml", home)
        return backupOf(src, launcher, mapOf("layout" to grid), mapOf("items" to shortcuts))
    }

    private fun backupOf(
        src: File,
        launcher: Map<String, Any>,
        grid: Map<String, Any>,
        shortcuts: Map<String, Any>,
    ): File {
        val prefs = mapOf("launcher" to launcher, "widget_grid" to grid, "shortcuts" to shortcuts)
        val plan =
            runBlocking {
                BackupSource(src, { name -> prefs[name].orEmpty() }, { 0b110_100_100 }, 42)
                    .plan(Selection.portable(encrypted = false), linux = BackupSource.Linux.NotInstalled, created = 1_000L)
            }
        val archive = File(tmp.root, "home-${archives++}.omabackup")
        BackupExport.create(archive, plan, passphrase = null)
        return archive
    }

    private fun restart(): Pair<HomeAuthority.Start, HomeSeed> {
        val launcher = env.stores["launcher"].orEmpty()
        val file = text("home/layout.toml")
        val start = HomeAuthority.decide(file, launcher[HomeAuthority.TOOK_OVER] == true, launcher[HomeStore.WRITTEN] as String?)
        val saved =
            SavedCopies(
                layout = env.stores["widget_grid"]?.get("layout") as String?,
                items = env.stores["shortcuts"]?.get("items") as String?,
                folders = env.stores["shortcuts"]?.get("folders") as String?,
            )
        return start to HomeSeed.start(start, file, saved)
    }

    private fun snapshotOf() = (listOf(text("home/layout.toml")) + env.stores.values.map { it.toMap() })

    private fun rendered(text: String): String {
        val table = Toml.parse(text)
        val decoded = HomeFile.decode(table, CLASSIC_COLUMNS)
        return Toml.write(HomeFile.encode(table, decoded.layout, decoded.screens, decoded.items), HomeFile.HEADER)
    }

    private fun shapeOf(seed: HomeSeed) = listOf(seed.mainColumns, seed.pages, seed.cells, seed.items, seed.folders)

    private companion object {
        const val MAIL = "app:com.mail/.Main"
    }

    private val identityStore = "{\"v\":1,\"data\":{\"widgets\":[{\"id\":\"keep01\",\"file\":\"clock.owl\"}]}}"

    private fun identityOf(
        listed: Set<String>,
    ) = WidgetIdentity(File(target, WidgetIdentity.FILE_NAME), File(target, "widget-state"), File(target, "widget-revisions")).reconcile(listed)

    @Test
    fun aBackupFromAfterTheIdentityChangeRestoresEachWidgetsIdentityAndValues() {
        val archive =
            archive(
                item("launcher/widget-identity.json", identityStore),
                item("launcher/widget-state/keep01.json", "{\"v\":1,\"values\":{\"n\":2}}"),
                item("launcher/widgets/clock.owl", clock),
                sections = listOf("widgets", "widget-identity", "widget-values"),
            )

        val report = restore(archive)
        val outcome = identityOf(setOf("clock.owl"))

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals("keep01", outcome.ids["clock.owl"])
        assertEquals("{\"v\":1,\"values\":{\"n\":2}}", text("widget-state/keep01.json"))
        assertTrue(outcome.renames.isEmpty() && outcome.orphaned.isEmpty())
    }

    @Test
    fun aBackupFromBeforeTheIdentityChangeGivesEachWidgetAnIdentityAndItsValues() {
        val archive =
            archive(
                item("launcher/widgets/clock.owl", clock),
                item("launcher/widget-state/clock.owl.json", "{\"v\":1,\"values\":{\"n\":3}}"),
                sections = listOf("widgets", "widget-values"),
            )

        val report = restore(archive)
        val first = identityOf(setOf("clock.owl"))
        val second = identityOf(setOf("clock.owl"))

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        val id = first.ids.getValue("clock.owl")
        assertEquals(id, second.ids.getValue("clock.owl"))
        assertEquals("{\"v\":1,\"values\":{\"n\":3}}", text("widget-state/$id.json"))
        assertFalse(File(target, "widget-state/clock.owl.json").exists())
    }

    @Test
    fun aBackupFromBeforeTheIdentityChangeOverAnInstallThatHasOneReplacesItsValuesUnderTheSameIdentity() {
        write(target, WidgetIdentity.FILE_NAME, identityStore)
        write(target, "widget-state/keep01.json", "{\"old\":true}")
        val archive =
            archive(
                item("launcher/widgets/clock.owl", clock),
                item("launcher/widget-state/clock.owl.json", "{\"v\":1,\"values\":{\"n\":4}}"),
                sections = listOf("widgets", "widget-values"),
            )

        val report = restore(archive)
        val outcome = identityOf(setOf("clock.owl"))

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals("keep01", outcome.ids["clock.owl"])
        assertEquals("{\"v\":1,\"values\":{\"n\":4}}", text("widget-state/keep01.json"))
    }

    @Test
    fun aRestoredIdentityKeepsThisPhonesSecretAndTakesTheArchivesValues() {
        write(target, WidgetIdentity.FILE_NAME, identityStore)
        write(target, "widget-state/keep01.secret", "this phone's")
        val archive =
            archive(
                item("launcher/widget-identity.json", identityStore),
                item("launcher/widget-state/keep01.json", "{\"v\":1,\"values\":{\"n\":5}}"),
                item("launcher/widgets/clock.owl", clock),
                sections = listOf("widgets", "widget-identity", "widget-values"),
            )

        val report = restore(archive)

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals("this phone's", text("widget-state/keep01.secret"))
        assertEquals("{\"v\":1,\"values\":{\"n\":5}}", text("widget-state/keep01.json"))
        assertEquals("keep01", identityOf(setOf("clock.owl")).ids["clock.owl"])
    }

    @Test
    fun review_layoutAndMigrationFlagStayTogetherWhenKilledBeforeStyle() {
        env.stores["launcher"] = hashMapOf(HomeAuthority.TOOK_OVER to true, HomeStore.WRITTEN to "stale")
        write(target, "home/layout.toml", v2Home)
        env.failAt = "apply:style"
        env.failWith = Error("killed")
        assertThrows(Error::class.java) { restore(backupFile) }
        env.failAt = null
        BackupRestore(env).recover()
        assertEquals("Layout and preferences must have the same generation",
            env.stores["launcher"]?.get(HomeAuthority.TOOK_OVER) == true,
            text("home/layout.toml") == v2Home)
    }

    @Test
    fun review_interruptedRestoreMustNotGiveTheImportedWidgetExistingGrants() {
        val id = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val grants = File(target, dev.omalauncher.widgets.WidgetPermissions.FILE_NAME)
        val perm = dev.omalauncher.widgets.WidgetPermission.GUEST
        dev.omalauncher.widgets.WidgetPermissions(grants).approveInstall(
            id, dev.omalauncher.widgets.WidgetOrigin.LOCAL,
            dev.omalauncher.widgets.RequestedAccess(permissions = setOf(perm)),
        )
        env.failAt = "apply:widget-values"
        env.failWith = Error("killed")
        assertThrows(Error::class.java) { restore(backupFile) }
        env.failAt = null
        BackupRestore(env).recover()
        if (text("widgets/clock.owl") == oldClock) return
        assertEquals(clock, text("widgets/clock.owl"))
        val restoredId = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val afterRestart = dev.omalauncher.widgets.WidgetPermissions(grants)
        afterRestart.sync(mapOf(restoredId to ("clock.owl" to dev.omalauncher.widgets.RequestedAccess())), emptySet())
        assertFalse("The imported widget has the old guest grant", afterRestart.allows(restoredId, perm))
    }

    @Test
    fun review_restoreInvalidatesTheRunningEnginesPermissions() {
        val id = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val grants = File(target, dev.omalauncher.widgets.WidgetPermissions.FILE_NAME)
        val live = dev.omalauncher.widgets.WidgetPermissions(grants)
        val perm = dev.omalauncher.widgets.WidgetPermission.GUEST
        val request = dev.omalauncher.widgets.RequestedAccess(permissions = setOf(perm, dev.omalauncher.widgets.WidgetPermission.FILES))
        live.sync(mapOf(id to ("clock.owl" to request)), emptySet())
        live.approveInstall(id, dev.omalauncher.widgets.WidgetOrigin.LOCAL, request)
        val imported = clock.replace(" Text", " source probe = cmd(\"echo hello\") every 1h\n Text")
        val report = restore(archive(item("launcher/widgets/clock.owl", imported)))
        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(imported, text("widgets/clock.owl"))
        assertFalse(dev.omalauncher.widgets.WidgetPermissions(grants).allows(id, perm))
        val loaded = dev.omalauncher.widgets.lang.Compiler.compile(imported)
        val access = dev.omalauncher.widgets.RequestedAccess.from(loaded)
        assertTrue(perm in access.permissions)
        live.sync(mapOf(id to ("clock.owl" to access)), emptySet())
        val retained = live.allows(id, perm)
        val persisted = dev.omalauncher.widgets.WidgetPermissions(grants).allows(id, perm)
        assertFalse("GUEST after restore: live=$retained, reopened=$persisted", retained || persisted)
    }

    @Test
    fun review_restoringWidgetsMustDisableConnectionsInTheRunningEngine() {
        val id = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val file = File(target, dev.omalauncher.widgets.WidgetConnections.FILE_NAME)
        val live = dev.omalauncher.widgets.WidgetConnections(file)
        live.connect(id, "notifications", "panel", "notifications")
        val report = restore(archive(item("launcher/widgets/clock.owl", clock)))
        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(clock, text("widgets/clock.owl"))
        assertFalse(dev.omalauncher.widgets.WidgetConnections(file).all().any { it.enabled })
        assertFalse("Live connection survived restore", live.outgoing(id, "notifications").any { it.enabled })
    }

    @Test
    fun review_undoDoesNotTransferAReplacementWidgetsGrantToPreviousCode() {
        val id = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val grants = File(target, dev.omalauncher.widgets.WidgetPermissions.FILE_NAME)
        val perm = dev.omalauncher.widgets.WidgetPermission.GUEST
        val before = oldClock.replace(" Text", " source old = cmd(\"echo old\") every 1h\n Text")
        val after = clock.replace(" Text", " source other = cmd(\"echo new\") every 1h\n Text")
        write(target, "widgets/clock.owl", before)
        val report = restore(archive(item("launcher/widgets/clock.owl", after)))
        assertTrue(report.failed.isEmpty())
        assertEquals(after, text("widgets/clock.owl"))
        val restored = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        dev.omalauncher.widgets.WidgetPermissions(grants).approveInstall(restored, dev.omalauncher.widgets.WidgetOrigin.LOCAL,
            dev.omalauncher.widgets.RequestedAccess(permissions = setOf(perm)))
        assertTrue(BackupRestore(env).undo()!!.failed.isEmpty())
        assertEquals(before, text("widgets/clock.owl"))
        assertEquals(id, identityOf(setOf("clock.owl")).ids.getValue("clock.owl"))
        assertFalse("Old code inherited a grant after undo", dev.omalauncher.widgets.WidgetPermissions(grants).allows(id, perm))
    }

    @Test
    fun review_undoLauncherKeepsGuestHomeWaitingForLinux() {
        val file = archive(item("launcher/widgets/clock.owl", clock), item("guest/home/.bashrc", "saved"),
            sections = listOf("widgets", "guest-home"), encrypted = true)
        val backup = BackupRestore(env)
        val first = restore(file, pass())
        assertEquals(listOf(BackupRestore.HOME_PART), first.waiting)
        assertTrue(backup.undo()!!.failed.isEmpty())
        assertEquals(oldClock, text("widgets/clock.owl"))
        val restarted = BackupRestore(env)
        restarted.recover()
        assertEquals("Pending Linux home disappeared", first.waiting, restarted.status().waiting)
        env.home = tmp.newFolder("pending-home")
        assertTrue(restarted.applyPendingGuest()!!.failed.isEmpty())
        assertEquals("saved", File(env.home, ".bashrc").readText())
        assertNull("Second applyPendingGuest must do nothing", restarted.applyPendingGuest())
    }

    @Test
    fun review_undoLauncherKeepsGuestHomeSystemLayerAndPackagesWaiting() {
        val file =
            archive(
                item("guest/home/.bashrc", "saved"),
                item("guest/system-layer/etc/motd", "welcome"),
                item("guest/system-layer/pacman-native.txt", "htop\nripgrep\n"),
                item("launcher/widgets/clock.owl", clock),
                sections = listOf("widgets", "guest-home", "system-layer"),
                encrypted = true,
            )
        val backup = BackupRestore(env)
        val first = restore(file, pass())
        assertEquals(listOf(BackupRestore.HOME_PART, BackupRestore.SYSTEM_PART), first.waiting)
        assertTrue(backup.undo()!!.failed.isEmpty())
        assertEquals(oldClock, text("widgets/clock.owl"))
        val restarted = BackupRestore(env)
        assertFalse(restarted.recover())
        assertEquals(listOf(BackupRestore.HOME_PART, BackupRestore.SYSTEM_PART), restarted.status().waiting)
        env.home = tmp.newFolder("pending-home-sys")
        assertTrue(restarted.applyPendingGuest()!!.failed.isEmpty())
        assertEquals("saved", File(env.home, ".bashrc").readText())
        assertEquals(listOf("htop", "ripgrep"), restarted.packageList())
        assertNull(restarted.applyPendingGuest())
    }

    @Test
    fun review_noOldGrantsWhileImportedWidgetsAreVisible() {
        val id = identityOf(setOf("clock.owl")).ids.getValue("clock.owl")
        val file = File(target, dev.omalauncher.widgets.WidgetPermissions.FILE_NAME)
        val live = dev.omalauncher.widgets.WidgetPermissions(file)
        val guest = dev.omalauncher.widgets.WidgetPermission.GUEST
        val request = dev.omalauncher.widgets.RequestedAccess(permissions = setOf(guest))
        live.sync(mapOf(id to ("clock.owl" to request)), emptySet())
        live.approveInstall(id, dev.omalauncher.widgets.WidgetOrigin.LOCAL, request)
        val connFile = File(target, dev.omalauncher.widgets.WidgetConnections.FILE_NAME)
        val liveConn = dev.omalauncher.widgets.WidgetConnections(connFile)
        val conn = liveConn.connect(id, "out", "other", "in")
        assertTrue(conn.enabled)
        val imported = clock.replace(" Text", " source probe = cmd(\"echo hello\") every 1h\n Text")
        val backup = archive(item("launcher/widgets/clock.owl", imported), item("launcher/widget-state/clock.json", "{}"),
            sections = listOf("widgets", "widget-values"))
        var inherited = false
        var freshAllowed = false
        var connStillEnabled = false
        val observing = object : RestoreEnv by env {
            override fun checkpoint(stage: String) {
                if (stage == "apply:widget-values" && text("widgets/clock.owl") == imported) {
                    val req = dev.omalauncher.widgets.RequestedAccess.from(dev.omalauncher.widgets.lang.Compiler.compile(imported))
                    assertTrue(guest in req.permissions)
                    live.sync(mapOf(id to ("clock.owl" to req)), emptySet())
                    inherited = live.allows(id, guest)
                    freshAllowed = dev.omalauncher.widgets.WidgetPermissions(file).allows(id, guest)
                    connStillEnabled = liveConn.outgoing(id, "out").any { it.enabled }
                }
            }
        }
        assertTrue(BackupRestore(observing).restore(preview(backup)).failed.isEmpty())
        assertFalse("Imported code was visible with GUEST before restore finished", inherited)
        assertFalse("Fresh reader saw GUEST before restore finished", freshAllowed)
        assertFalse("Live connection stayed enabled while imported code was visible", connStillEnabled)
    }

    @Test
    fun review_interruptedUndoMustNotKeepWidgetGrants() {
        val names = setOf("clock.owl", "other.owl")
        write(target, "widgets/other.owl", oldClock)
        val ids = identityOf(names).ids
        val grants = File(target, dev.omalauncher.widgets.WidgetPermissions.FILE_NAME)
        val guest = dev.omalauncher.widgets.WidgetPermission.GUEST
        val archive = archive(item("launcher/widgets/clock.owl", clock), item("launcher/widgets/other.owl", clock))
        assertTrue(restore(archive).failed.isEmpty())
        val live = dev.omalauncher.widgets.WidgetPermissions(grants)
        for (name in names) {
            live.approveInstall(ids.getValue(name), dev.omalauncher.widgets.WidgetOrigin.LOCAL,
                dev.omalauncher.widgets.RequestedAccess(permissions = setOf(guest)))
        }
        val interrupted = object : RestoreEnv by env {
            override val filesDir: File
                get() {
                    if (names.count { text("widgets/" + it) == oldClock } == 1) throw Error("killed")
                    return target
                }
        }
        assertThrows(Error::class.java) { BackupRestore(interrupted).undo() }
        val replaced = names.single { text("widgets/" + it) == oldClock }
        assertTrue(BackupRestore(env).recover())
        assertFalse(BackupRestore(env).recover())
        for (name in names) {
            assertEquals(oldClock, text("widgets/$name"))
            assertFalse("Interrupted undo retained GUEST for $name", dev.omalauncher.widgets.WidgetPermissions(grants).allows(ids.getValue(name), guest))
        }
    }

    @Test
    fun review_undoRecoveryKeepsCodeIdentityAndValuesTogether() {
        val names = setOf("clock.owl", "other.owl")
        write(target, "widgets/other.owl", oldClock)
        val initial = identityOf(names).ids.getValue("clock.owl")
        write(target, "widget-state/$initial.json", "{\"n\":1}")
        val file = archive(
            item("launcher/widgets/clock.owl", clock),
            item("launcher/widgets/other.owl", clock),
            item("launcher/widget-identity.json", identityStore),
            item("launcher/widget-state/keep01.json", "{\"n\":2}"),
            sections = listOf("widgets", "widget-identity", "widget-values"),
        )
        assertTrue(restore(file).failed.isEmpty())
        assertEquals("keep01", identityOf(names).ids.getValue("clock.owl"))
        val interrupted = object : RestoreEnv by env {
            override val filesDir: File
                get() {
                    if (names.count { text("widgets/" + it) == oldClock } == 1) throw Error("killed")
                    return target
                }
        }
        assertThrows(Error::class.java) { BackupRestore(interrupted).undo() }
        BackupRestore(env).recover()
        BackupRestore(env).recover()
        val current = identityOf(names).ids.getValue("clock.owl")
        val value = text("widget-state/$current.json")
        val original = names.all { text("widgets/" + it) == oldClock } && current == initial && value == "{\"n\":1}"
        val imported = names.all { text("widgets/" + it) == clock } && current == "keep01" && value == "{\"n\":2}"
        assertTrue("Old code=" + (text("widgets/clock.owl") == oldClock) + " id=$current value=$value", original || imported)
    }

    @Test
    fun review_pendingSystemLayerFilesRemainAfterUndoAndTwoRestarts() {
        val file = archive(
            item("guest/home/.bashrc", "saved"),
            item("guest/system-layer/etc/motd", "welcome"),
            item("guest/system-layer/pacman-native.txt", "htop\nripgrep\n"),
            item("launcher/widgets/clock.owl", clock),
            sections = listOf("widgets", "guest-home", "system-layer"), encrypted = true,
        )
        assertTrue(restore(file, pass()).failed.isEmpty())
        assertTrue(BackupRestore(env).undo()!!.failed.isEmpty())
        repeat(2) { BackupRestore(env).recover() }
        val home = tmp.newFolder("pending-again")
        env.home = home
        val restarted = BackupRestore(env)
        assertTrue(restarted.applyPendingGuest()!!.failed.isEmpty())
        assertEquals("saved", File(home, ".bashrc").readText())
        assertEquals("welcome", File(home, "restored-from-backup/etc/motd").readText())
        assertEquals(listOf("htop", "ripgrep"), restarted.packageList())
        assertNull(restarted.applyPendingGuest())
    }

    @Test
    fun review_interruptedRestoreReleasesWidgetEngineAfterRecovery() {
        env.failAt = "apply:style"
        env.failWith = Error("killed")
        assertThrows(Error::class.java) { restore(backupFile) }
        env.failAt = null
        repeat(2) { BackupRestore(env).recover() }
        assertFalse("Recovered RESTORE still blocks widgets", BackupRestore(env).hasPendingInvalidation())
    }

    @Test
    fun review_handledRestoreFailureReleasesWidgetEngineAfterRecovery() {
        env.failAt = "apply:style"
        env.failWith = IOException("temporary failure")
        assertTrue(restore(backupFile).failed.isNotEmpty())
        env.failAt = null
        repeat(2) { BackupRestore(env).recover() }
        assertFalse("Recovered RESTORE still blocks widgets", BackupRestore(env).hasPendingInvalidation())
    }

    @Test
    fun review_crashAfterInitialRestoreJournalDoesNotBlockWidgets() {
        val file = File(target, BackupRestore.ROOT + "/journal.json")
        val interrupted = object : RestoreEnv by env {
            override val filesDir: File
                get() {
                    if (file.isFile) throw Error("killed after initial journal")
                    return target
                }
        }
        val engine = BackupRestore(interrupted)
        val preview = engine.preview(backupFile, null)
        val error = assertThrows(Error::class.java) { engine.restore(preview) }
        assertEquals("killed after initial journal", error.message)
        val journal = Journal.read(file)!!
        assertEquals(Journal.Operation.RESTORE, journal.operation)
        assertNull(journal.current)
        assertTrue(journal.launcher.isNotEmpty() && journal.launcher.values.all { it == Journal.State.PENDING })
        repeat(2) { BackupRestore(env).recover() }
        assertEquals(oldClock, text("widgets/clock.owl"))
        assertFalse("Untouched restore still blocks widget loading", BackupRestore(env).hasPendingInvalidation())
    }
}
