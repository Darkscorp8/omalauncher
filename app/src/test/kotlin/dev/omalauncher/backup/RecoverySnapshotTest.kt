package dev.omalauncher.backup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecoverySnapshotTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var dir: File
    private var now = 1_000L
    private var free = Long.MAX_VALUE

    private val prefs =
        mapOf(
            "launcher" to mapOf("setup_done" to true, "layout" to "grid"),
            "app_usage" to mapOf("usage" to "{\"v\":1}"),
        )

    @Before
    fun fixture() {
        filesDir = File(tmp.root, "data/files").apply { mkdirs() }
        dir = File(tmp.root, "data/no_backup/recovery")
        write("home/layout.toml", "home")
        write("style/style.toml", "style")
        write("style/defaults.toml", "defaults")
        write("widgets/clock.owl", "owl")
        write("widgets/.errors/clock.txt", "error")
        write("widget-state/clock.secret", "secret")
        write("voice/settings.json", "{}")
        write("voip-calls.json", "[]")
        write("arch/root/notes.txt", "notes")
        write("arch/root/.cache/big.bin", "cache")
        write("arch/root/.ssh/id_ed25519", "key")
        write("arch/etc/hosts", "hosts")
        write("arch/var/lib/omalauncher-link/host_key", "host")
        write("omarchy/release/readme", "release")
    }

    private fun write(
        rel: String,
        text: String,
    ) {
        File(filesDir, rel).apply {
            parentFile.mkdirs()
            writeText(text)
        }
    }

    private fun recovery(
        version: Int,
        clock: () -> Long = { now++ },
        homeEdits: List<String> = emptyList(),
    ) = RecoverySnapshot(
        source = BackupSource(filesDir, { name -> prefs[name].orEmpty() }, { 0x1A4 }, appVersionCode = 42),
        filesDir = filesDir,
        dir = dir,
        versionCode = version,
        pendingHomeEdits = { homeEdits },
        freeBytes = { free },
        clock = clock,
    )

    private fun copies(): List<File> = dir.listFiles().orEmpty().filter { it.name.endsWith(".omabackup") && it.name != "pending.omabackup" }.sortedBy { it.name }

    private fun members(file: File): List<String> = BackupReader.open(file).members.map { it.path }

    @Test
    fun anUnversionedInstallIsCopiedOnceAndANewVersionCopiesAgain() {
        recovery(1).atStart()
        assertEquals(1, copies().size)
        recovery(1).atStart()
        assertEquals(1, copies().size)
        recovery(2).atStart()
        assertEquals(2, copies().size)
    }

    @Test
    fun theCopyHoldsTheDataAsItWasAndIsCheckedByReadingItBack() {
        recovery(1).atStart()
        val paths = members(copies().single())
        assertTrue("launcher/home/layout.toml" in paths)
        assertTrue("launcher/style/defaults.toml" in paths)
        assertTrue("launcher/widget-state/clock.secret" in paths)
        assertTrue("launcher/voip-calls.json" in paths)
        assertTrue("prefs/launcher" in paths)
        assertTrue("prefs/app_usage" in paths)
        assertFalse(paths.any { it.contains(".cache") || it.contains("omarchy") || it.contains("etc/hosts") || it.contains(".errors") })
        assertTrue(BackupReader.open(copies().single()).manifest.lost.any { it.startsWith("guest-host-key: ") })
        assertTrue(BackupReader.open(copies().single()).manifest.notes.any { it == "recovery copy update from an earlier version" })
    }

    @Test
    fun theCopyBeforeAnUpdateHoldsOnlyTheHomeFilesAStepNotYetRunWillRewrite() {
        write("arch/root/.config/mise/config.toml", "[tools]")
        recovery(1, homeEdits = listOf(".config/mise/config.toml", ".config/absent.toml")).atStart()
        val copy = BackupReader.open(copies().single())
        val home = copy.members.map { it.path }.filter { it.startsWith("guest/") }
        assertEquals(listOf("guest/home/.config/mise/config.toml"), home)
        assertTrue(copy.manifest.lost.contains("guest-home: ${Omission.NOT_UPDATED.english}"))
    }

    @Test
    fun theCopyBeforeARestoreHoldsTheWholeLinuxHome() {
        val copy = recovery(1).take("before restore")
        val paths = members(copy)
        assertTrue("guest/home/.ssh/id_ed25519" in paths)
        assertTrue("guest/home/notes.txt" in paths)
        assertFalse(paths.any { it.contains(".cache") })
    }

    @Test
    fun aFreshInstallHasNothingToCopy() {
        filesDir.deleteRecursively()
        filesDir.mkdirs()
        recovery(1).atStart()
        recovery(1).atStart()
        assertTrue(copies().isEmpty())
    }

    @Test
    fun aStartKilledHalfwayLeavesNoPartialCopyAndTheNextStartTakesItAgain() {
        recovery(1).atStart()
        File(dir, "pending.omabackup").writeText("partial")
        File(dir, ".pending.omabackup.123.tmp").writeText("partial")
        recovery(2).atStart()
        assertEquals(2, copies().size)
        assertFalse(File(dir, "pending.omabackup").exists())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun aStartThatDiesWhileCopyingRecordsNothingSoTheNextStartTakesTheCopy() {
        recovery(1).atStart()
        var calls = 0
        val dying = recovery(2, clock = { if (++calls > 1) throw Error("killed") else now++ })
        assertThrows(Error::class.java) { dying.atStart() }
        assertEquals(1, copies().size)
        assertFalse(File(dir, "pending.omabackup").exists())
        recovery(2).atStart()
        assertEquals(2, copies().size)
    }

    @Test
    fun aCopyInterruptedTwiceIsGivenUpSoTheLauncherStarts() {
        recovery(1).atStart()
        repeat(2) {
            var calls = 0
            val dying = recovery(2, clock = { if (++calls > 1) throw Error("killed") else now++ })
            assertTrue(dying.due())
            assertThrows(Error::class.java) { dying.atStart() }
        }
        recovery(2).atStart()
        assertEquals(1, copies().size)
        assertFalse(recovery(2).due())
        assertFalse(File(dir, "attempts").exists())
        recovery(3).atStart()
        assertEquals(2, copies().size)
    }

    @Test
    fun withoutSpaceNothingIsWrittenNothingIsDroppedAndTheStartIsNotRetried() {
        recovery(1).atStart()
        val kept = copies()
        free = 1L
        recovery(2).atStart()
        assertEquals(kept, copies())
        assertFalse(File(dir, "pending.omabackup").exists())
        assertTrue(File(filesDir, "home/layout.toml").isFile)
        free = Long.MAX_VALUE
        recovery(2).atStart()
        assertEquals(kept, copies())
    }

    @Test
    fun keepsTheTwoNewestCopies() {
        recovery(1).atStart()
        recovery(2).atStart()
        recovery(3).atStart()
        val notes = copies().map { file -> BackupReader.open(file).manifest.notes.single { it.startsWith("recovery copy") } }
        assertEquals(listOf("recovery copy update from version 1", "recovery copy update from version 2"), notes)
    }

    @Test
    fun theCopyIsNeverPartOfAPortableBackup() {
        recovery(1).atStart()
        val portable =
            runBlocking {
                BackupSource(filesDir, { name -> prefs[name].orEmpty() }, { 0x1A4 }, appVersionCode = 42)
                    .plan(Selection.portable(encrypted = true), BackupSource.Linux.NotInstalled, created = 1L)
            }
        assertTrue(portable.entries.none { it.item.path.contains("recovery") || it.item.path.endsWith(".omabackup") })
        assertFalse(dir.canonicalPath.startsWith(filesDir.canonicalPath))
    }
}
