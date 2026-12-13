package dev.omalauncher.backup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class BackupSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var files: File

    private val prefs =
        mapOf(
            "launcher" to
                mapOf(
                    "setup_done" to true,
                    "layout" to "grid",
                    "columns" to 4,
                    "ratio" to 1.5f,
                    "stamp" to 123_456_789_012L,
                    "tags" to setOf("b", "a"),
                ),
            "widget_grid" to mapOf("row" to 2),
            "link" to mapOf("secret" to "x"),
            "calls" to mapOf("log" to "y"),
            "themes" to mapOf("picked" to "dark", "rendered_by" to "old"),
            "github" to mapOf("etag" to "z"),
            "app_usage" to mapOf("count" to 3),
        )

    private val running =
        BackupSource.Linux.Running { command ->
            when (command) {
                "timeout 60 pacman -Qqen" -> GuestAnswer(0, "base\nfirefox\n")
                "timeout 60 pacman -Qqem" -> GuestAnswer(1, "")
                else -> GuestAnswer(127, "")
            }
        }

    @Before
    fun fixture() {
        files = File(tmp.root, "files").apply { mkdirs() }
        write("home/layout.toml", "home")
        write("style/style.toml", "style")
        write("style/defaults.toml", "defaults")
        write("widgets/clock.owl", "owl")
        write("widgets/.errors/clock.txt", "error")
        write("widget-state/clock.json", "{}")
        write("widget-state/clock.secret", "secret")
        write("voice/settings.json", "{}")
        write("voice/clip.bin", "audio")
        write("voip-calls.json", "[]")
        write("link/key.pem", "pem")
        write("arch/root/notes.txt", "notes")
        write("arch/root/.cache/big.bin", "cache")
        write("arch/root/.ssh/id_ed25519", "key")
        write("arch/root/.local/share/mise/tool", "tool")
        write("arch/etc/hosts", "hosts")
        write("arch/var/lib/omalauncher-link/host_key", "host")
        write("omarchy/release/readme", "release")
    }

    private fun write(
        rel: String,
        text: String,
    ) {
        File(files, rel).apply {
            parentFile.mkdirs()
            writeText(text)
        }
    }

    private fun source(modeOf: (Path) -> Int = { 0x1A4 }) =
        BackupSource(filesDir = files, preferences = { name -> prefs[name].orEmpty() }, modeOf = modeOf, appVersionCode = 42)

    private fun plan(
        includeSensitive: Boolean,
        linux: BackupSource.Linux = running,
        modeOf: (Path) -> Int = { 0x1A4 },
    ): Plan = runBlocking { source(modeOf).plan(Selection.portable(includeSensitive), linux, created = 1_700_000_000_000L) }

    private fun Plan.paths() = entries.map { it.item.path }

    private fun Plan.contents(path: String): ByteArray = (entries.single { it.item.path == path }.item as Item.Regular).open().use { it.readBytes() }

    @Test
    fun withoutAPassphraseSensitiveDataIsLeftOutAndSaidSo() {
        val plan = plan(includeSensitive = false)

        assertTrue("launcher/home/layout.toml" in plan.paths())
        assertTrue("launcher/widgets/clock.owl" in plan.paths())
        assertFalse("launcher/voice/clip.bin" in plan.paths())
        assertTrue("launcher/voice/settings.json" in plan.paths())
        assertFalse(plan.paths().any { it.startsWith("launcher/link/") })
        assertFalse(plan.paths().any { it.startsWith("guest/home") })
        assertTrue("guest/system-layer/pacman-native.txt" in plan.paths())
        assertTrue(plan.left.any { it.section == "voice" && it.omission == Omission.PASSPHRASE })
        assertTrue(plan.left.any { it.section == "phone-links" && it.omission == Omission.PASSPHRASE })
        assertTrue(plan.left.any { it.section == "guest-home" && it.omission == Omission.PASSPHRASE })
        assertTrue(plan.left.any { it.section == "prefs-links" && it.omission == Omission.PASSPHRASE && it.detail == "secret" })
    }

    @Test
    fun deviceBoundDataIsNeverIncludedEvenWithAPassphrase() {
        val plan = plan(includeSensitive = true)

        assertFalse(plan.paths().any { it.endsWith(".secret") })
        assertFalse("launcher/voip-calls.json" in plan.paths())
        assertFalse(plan.paths().any { it.contains("host_key") })
        assertFalse("prefs/calls" in plan.paths())
        assertTrue(plan.left.any { it.section == "widget-secrets" && it.omission == Omission.DEVICE_BOUND })
        assertTrue(plan.left.any { it.section == "voip-calls" && it.omission == Omission.DEVICE_BOUND })
        assertTrue(plan.left.any { it.section == "prefs-calls" && it.omission == Omission.DEVICE_BOUND })
        assertTrue(plan.left.any { it.section == "guest-host-key" && it.omission == Omission.DEVICE_BOUND })
        assertTrue(plan.left.any { it.section == "prefs-launcher" && it.omission == Omission.DEVICE_BOUND && it.detail == "setup_done" })
    }

    @Test
    fun rebuildableAndTransientDataIsListedAsRebuiltNotCopied() {
        val plan = plan(includeSensitive = true)

        assertFalse(plan.paths().any { it.startsWith("launcher/widgets/.errors") })
        assertFalse(plan.paths().any { it.startsWith("launcher/omarchy") })
        assertFalse("launcher/style/defaults.toml" in plan.paths())
        assertFalse(plan.paths().any { it.startsWith("guest/home/.cache") })
        assertFalse(plan.paths().any { it.startsWith("guest/home/.local/share/mise") })
        assertFalse("prefs/github" in plan.paths())
        assertFalse("prefs/app_usage" in plan.paths())
        assertTrue(plan.left.any { it.section == "widget-caches" && it.omission == Omission.REBUILT })
        assertTrue(plan.left.any { it.section == "omarchy-release" && it.omission == Omission.REBUILT })
        assertTrue(plan.left.any { it.section == "guest-caches" && it.omission == Omission.REBUILT })
        assertTrue(plan.left.any { it.section == "guest-system" && it.omission == Omission.REBUILT })
        assertTrue(plan.left.any { it.section == "prefs-themes" && it.omission == Omission.REBUILT && it.detail == "rendered_by" })
    }

    @Test
    fun includedSectionsAreTheOnesWithDataInThem() {
        val plan = plan(includeSensitive = true)

        assertTrue("home-layout" in plan.sections)
        assertTrue("guest-home" in plan.sections)
        assertTrue("guest-packages" in plan.sections)
        assertTrue("prefs-launcher" in plan.sections)
        assertFalse("voip-calls" in plan.sections)
        assertFalse("setup-records" in plan.sections)
        assertTrue(Area.HOME in plan.areas)
        assertFalse(Area.CALLS in plan.areas)
    }

    @Test
    fun sensitiveSectionsAreIncludedWithAPassphraseAndKeepTheirModes() {
        val plan = plan(includeSensitive = true, modeOf = { path -> if (path.fileName.toString() == "id_ed25519") 0x180 else 0x1A4 })

        assertTrue("launcher/voice/clip.bin" in plan.paths())
        assertTrue("launcher/voice/settings.json" in plan.paths())
        assertTrue("launcher/link/key.pem" in plan.paths())
        assertTrue("guest/home/notes.txt" in plan.paths())
        assertTrue("guest/home" in plan.paths())
        val key = plan.entries.single { it.item.path == "guest/home/.ssh/id_ed25519" }.item as Item.Regular
        assertEquals(0x180, key.mode)
    }

    @Test
    fun preferencesBecomeTypedJsonWithoutTheDeviceBoundKeys() {
        val decoded = PreferenceJson.decode(plan(includeSensitive = false).contents("prefs/launcher"))

        assertEquals(
            mapOf<String, Any?>("layout" to "grid", "columns" to 4, "ratio" to 1.5f, "stamp" to 123_456_789_012L, "tags" to setOf("a", "b")),
            decoded,
        )
    }

    @Test
    fun linuxNotRunningMarksThePackageListUnknown() {
        val plan = plan(includeSensitive = true, linux = BackupSource.Linux.NotRunning)

        assertFalse(plan.paths().any { it.startsWith("guest/system-layer/") })
        assertTrue(plan.left.any { it.section == BackupSections.PACKAGES && it.omission == Omission.NOT_RUNNING })
    }

    @Test
    fun aMissingLinuxInstallHasNoGuestPartsAndSaysWhy() {
        val plan = plan(includeSensitive = true, linux = BackupSource.Linux.NotInstalled)

        assertFalse(plan.paths().any { it.startsWith("guest/") })
        assertFalse(plan.left.any { it.section == "guest-home" || it.section == BackupSections.PACKAGES })
        assertTrue(plan.notes.any { it.startsWith("Linux is not installed") })
    }

    @Test
    fun thePackageListsComeFromTheGuest() {
        val plan = plan(includeSensitive = true)

        assertEquals("base\nfirefox\n", String(plan.contents("guest/system-layer/pacman-native.txt"), Charsets.UTF_8))
        assertEquals("", String(plan.contents("guest/system-layer/pacman-foreign.txt"), Charsets.UTF_8))
    }

    @Test
    fun aPackageQueryThatFailsIsLeftOutWithItsCause() {
        val failing = BackupSource.Linux.Running { GuestAnswer(2, "") }
        val plan = plan(includeSensitive = true, linux = failing)

        assertFalse(plan.paths().any { it.startsWith("guest/system-layer/") })
        assertEquals(2, plan.left.count { it.section == BackupSections.PACKAGES && it.omission == Omission.UNREADABLE })
        assertTrue(plan.left.any { it.detail == "pacman exited with 2" })
    }

    @Test
    fun aGuestThatCannotAnswerIsUnreadableNotAFailure() {
        val broken = BackupSource.Linux.Running { throw IOException("Linux is stopped") }
        val plan = plan(includeSensitive = true, linux = broken)

        assertTrue(plan.left.any { it.section == BackupSections.PACKAGES && it.omission == Omission.UNREADABLE && it.detail == "Linux is stopped" })
    }

    @Test
    fun symbolicLinksAreKeptAsLinks() {
        val link = File(files, "arch/root/link").toPath()
        try {
            Files.createSymbolicLink(link, Path.of("/usr/bin/env"))
        } catch (e: IOException) {
            Assume.assumeNoException(e)
        } catch (e: UnsupportedOperationException) {
            Assume.assumeNoException(e)
        }
        val plan = plan(includeSensitive = true)

        val item = plan.entries.single { it.item.path == "guest/home/link" }.item as Item.Link
        assertEquals(Files.readSymbolicLink(link).toString(), item.target)
    }

    @Test
    fun aCaptureWrittenAndReadBackKeepsItsMembersContentAndManifest() {
        val plan = plan(includeSensitive = true)
        val archive = File(tmp.root, "capture.omabackup")
        val written = BackupExport.create(archive, plan, passphrase = null)

        val backup = BackupExport.check(archive, passphrase = null)

        assertEquals(written.manifest().sections, backup.manifest.sections)
        assertEquals(42, backup.manifest.appVersionCode)
        assertEquals(written.manifest().lost, backup.manifest.lost)
        assertEquals(written.entries.map { it.item.path }.toSet(), backup.members.map { it.path }.toSet())
        val seen = HashMap<String, ByteArray>()
        backup.read { member, input -> seen[member.path] = input.readBytes() }
        assertArrayEquals("home".toByteArray(), seen.getValue("launcher/home/layout.toml"))
        assertArrayEquals("notes".toByteArray(), seen.getValue("guest/home/notes.txt"))
        assertEquals(prefs.getValue("widget_grid"), PreferenceJson.decode(seen.getValue("prefs/widget_grid")))
    }

    @Test
    fun aPreferenceDocumentSurvivesAReEncode() {
        val decoded = PreferenceJson.decode(plan(includeSensitive = false).contents("prefs/launcher"))!!
        assertEquals(decoded, PreferenceJson.decode(PreferenceJson.encode(decoded)))
    }
}
