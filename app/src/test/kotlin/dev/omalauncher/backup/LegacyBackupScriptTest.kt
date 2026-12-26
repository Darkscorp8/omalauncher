package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

class LegacyBackupScriptTest {
    private lateinit var root: File
    private lateinit var home: File
    private lateinit var tmp: File
    private lateinit var tools: File
    private lateinit var downloads: File
    private lateinit var phone: File
    private lateinit var passFile: File
    private val script = File("../scripts/legacy-backup.sh").canonicalFile

    private val layout = "version = 1\n[[page]]\ntiles = [ { widget = \"clock.owl\" } ]\n"
    private val clock = "widget {\n meta { owl: 12 }\n Text { text: \"12:00\" }\n}\n"
    private val bashrc = "export EDITOR=vi"

    @Before
    fun setUp() {
        assumeTrue("needs sh (Git Bash on Windows)", SH != null)
        root = createTempDirectory("legacy-backup").toFile().canonicalFile
        home = File(root, "home").apply { mkdirs() }
        tmp = File(root, "tmp").apply { mkdirs() }
        downloads = File(root, "downloads").apply { mkdirs() }
        phone = File(root, "phone-download").apply { mkdirs() }
        passFile = File(root, "pass.txt").apply { writeText("correct horse\n") }
        tools = File(root, "tools")
        script(tools, "omalauncher", omalauncher(phone))
        script(tools, "pacman", PACMAN)
        write(home, ".config/omalauncher/widgets/clock.owl", clock)
        write(home, ".config/omalauncher/widgets/other.owl", clock)
        write(home, ".config/omalauncher/widgets/.errors", "old")
        write(home, ".config/omalauncher/style/style.toml", "version = 1\nfont = \"Hack\"\n")
        write(home, ".config/omalauncher/style/defaults.toml", "version = 1\n")
        write(home, ".config/omalauncher/home/layout.toml", layout)
        write(home, ".config/omarchy/themes/dark/colors.toml", "bg = \"#000\"")
        write(home, ".config/omarchy/backgrounds/wall.png", "png")
        write(home, ".local/share/omarchy/release.txt", "release")
        write(home, ".cache/junk", "junk")
        write(home, ".bashrc", bashrc)
        write(home, "projects/notes.txt", "notes")
        write(home, ".claude/credentials.json", "{\"token\":\"x\"}")
    }

    @Test
    fun aPlainBackupCarriesWhatTheGuestCanReachAndTheReaderReadsIt() {
        val run = run("--name", "plain-test")

        assertEquals(run.err, 0, run.code)
        val backup = BackupReader.open(File(downloads, "plain-test.omabackup"))
        assertEquals(Manifest.Source.LEGACY_SCRIPT, backup.manifest.source)
        assertEquals(55, backup.manifest.appVersionCode)
        assertEquals(setOf("home-layout", "style", "widgets", "widget-values", "themes", "backgrounds", "guest-packages"), backup.manifest.sections.toSet())
        assertTrue(backup.manifest.lost.any { it.startsWith("guest-home: ") && it.contains("agents' logins") })
        assertTrue(backup.manifest.lost.any { it.startsWith("prefs-launcher: ") })
        assertTrue(backup.manifest.lost.any { it.startsWith("widget-values: other.owl unknown (") && it.contains("isn't synced") })
        assertTrue(backup.manifest.notes.any { it.contains("versionCode 55") })

        val files = contents(backup)
        assertEquals(layout, files["launcher/home/layout.toml"])
        assertEquals(clock, files["launcher/widgets/clock.owl"])
        assertEquals("{\"v\":1,\"savedAt\":1700000000,\"values\":{\"count\":3}}\n", files["launcher/widget-state/clock.owl.json"])
        assertEquals("bash\nlinux\n", files["guest/system-layer/pacman-native.txt"])
        assertEquals("", files["guest/system-layer/pacman-foreign.txt"])
        assertTrue(files.keys.none { it.contains(".errors") || it.endsWith("defaults.toml") || it.startsWith("guest/home") })
        assertTrue(files.keys.none { it.contains("omarchy/release") || it.contains("junk") })
    }

    @Test
    fun anEncryptedBackupNeedsItsPassphraseAndCarriesTheLinuxHome() {
        val run = run("--passphrase-file", posix(passFile), "--name", "enc-test")

        assertEquals(run.err, 0, run.code)
        val file = File(downloads, "enc-test.omabackup")
        assertEquals(Reason.PASSPHRASE_NEEDED, assertThrows(BackupException::class.java) { BackupReader.open(file) }.reason)
        assertEquals(Reason.PASSPHRASE_WRONG, assertThrows(BackupException::class.java) { BackupReader.open(file, "wrong".toCharArray()) }.reason)
        val backup = BackupReader.open(file, "correct horse".toCharArray())
        assertTrue(backup.encrypted)
        assertTrue(backup.manifest.sections.contains("guest-home"))
        assertFalse(backup.manifest.lost.any { it.startsWith("guest-home: ") })
        assertTrue(backup.manifest.lost.any { it.startsWith("guest-caches: ") })

        val files = contents(backup)
        assertEquals(bashrc, files["guest/home/.bashrc"])
        assertEquals("notes", files["guest/home/projects/notes.txt"])
        assertEquals("{\"token\":\"x\"}", files["guest/home/.claude/credentials.json"])
        assertTrue(files.keys.none { it.startsWith("guest/home/.cache") || it.startsWith("guest/home/.config/omalauncher") || it.startsWith("guest/home/.config/omarchy") || it.startsWith("guest/home/.local/share/omarchy") })
        assertEquals(clock, files["launcher/widgets/clock.owl"])
    }

    @Test
    fun theRestoreReadsTheScriptsArchiveThroughItsReaders() {
        assertEquals(0, run("--passphrase-file", posix(passFile), "--name", "restore-test").code)
        val file = File(downloads, "restore-test.omabackup")
        val target = File(root, "target").apply { mkdirs() }
        val linux = File(root, "linux-home").apply { mkdirs() }
        val env = FakeRestoreEnv(target).apply { home = linux }
        val restore = BackupRestore(env)

        val preview = restore.preview(file, "correct horse".toCharArray())
        assertTrue(preview.unknownSections.isEmpty())
        assertEquals(2, preview.packageCount)
        val report = restore.restore(preview)

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(layout, File(target, "home/layout.toml").readText())
        assertEquals(clock, File(target, "widgets/clock.owl").readText())
        assertEquals("{\"v\":1,\"savedAt\":1700000000,\"values\":{\"count\":3}}\n", File(target, "widget-state/clock.owl.json").readText())
        assertEquals(bashrc, File(linux, ".bashrc").readText())
        assertEquals("notes", File(linux, "projects/notes.txt").readText())
    }

    @Test
    fun aMissingPassphraseFileStopsBeforeAnythingIsWritten() {
        val run = run("--passphrase-file", posix(File(root, "missing.txt")))

        assertEquals(1, run.code)
        assertTrue(run.err, run.err.contains("cannot read the passphrase file"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    @Test
    fun encryptingWithoutThePythonCryptographyModuleStopsAndWritesNothing() {
        val noCrypto = File(root, "no-crypto")
        script(noCrypto, "python3", "#!/bin/sh\nexit 1\n")

        val run = run("--passphrase-file", posix(passFile), tools = listOf(noCrypto, tools))

        assertEquals(1, run.code)
        assertTrue(run.err, run.err.contains("cryptography"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    @Test
    fun withoutTheLaunchersCommandTheBackupSaysWhatIsUnknown() {
        val bare = File(root, "bare")
        script(bare, "pacman", PACMAN)

        val run = run("--name", "bare-test", tools = listOf(bare))

        assertEquals(run.err, 0, run.code)
        val backup = BackupReader.open(File(downloads, "bare-test.omabackup"))
        assertTrue(backup.manifest.lost.contains("widget-values: unknown, this guest has no omalauncher command"))
        assertNull(backup.manifest.appVersionCode)
        assertTrue(backup.manifest.sections.contains("guest-packages"))
        assertFalse(backup.manifest.sections.contains("widget-values"))
    }

    @Test
    fun withoutSharedStorageTheBackupGoesThroughTheLauncherIntoTheDownloadFolder() {
        val run = run("--name", "put-test", env = mapOf("OMABACKUP_DOWNLOAD" to posix(File(root, "no-sdcard"))))

        assertEquals(run.err, 0, run.code)
        assertTrue(run.out, run.out.contains("backup written: Download/put-test.omabackup"))
        assertNotNull(BackupReader.open(File(phone, "put-test.omabackup")))
    }

    @Test
    fun aNameWithABackslashStopsTheBackupBeforeItIsWritten() {
        assumeFalse("file names cannot hold a backslash on Windows", File.separatorChar == '\\')
        write(home, "projects/bad\\name.txt", "x")

        val run = run("--passphrase-file", posix(passFile), "--name", "unsafe-test")

        assertEquals(1, run.code)
        assertTrue(run.err, run.err.contains("backslash"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    @Test
    fun aSymbolicLinkInTheHomeIsCarriedAsALink() {
        assumeFalse("the read-back creates the link with the Windows tar, which needs the symlink privilege", File.separatorChar == '\\')
        Files.createSymbolicLink(File(home, "projects/link.txt").toPath(), Paths.get("notes.txt"))

        assertEquals(0, run("--passphrase-file", posix(passFile), "--name", "link-test").code)

        val members = BackupReader.open(File(downloads, "link-test.omabackup"), "correct horse".toCharArray()).members
        val link = members.single { it.path == "guest/home/projects/link.txt" }
        assertEquals(Member.Type.LINK, link.type)
        assertEquals("notes.txt", link.target)
    }

    @Test
    fun aNameThatIsAlreadyTakenIsRefusedAndTheFileIsLeftAlone() {
        File(downloads, "taken.omabackup").writeText("mine")

        val run = run("--name", "taken")

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("already exists"))
        assertEquals("mine", File(downloads, "taken.omabackup").readText())
    }

    @Test
    fun aMissingToolIsNamedBeforeAnythingIsWritten() {
        val run = run("--name", "missing-test", inheritPath = false)

        assertEquals(1, run.code)
        assertTrue(run.err, run.err.contains("this guest lacks:") && run.err.contains(" sha256sum"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    @Test
    fun aSourceFileChangingWhileTheArchiveIsWrittenStopsTheBackup() {
        val changing = File(root, "changing")
        script(
            changing,
            "tar",
            """
            #!/bin/sh
            case $* in
              *--no-recursion*) printf x >>"${'$'}HOME/.config/omalauncher/style/style.toml" ;;
            esac
            command -p tar "$@"
            """.trimIndent(),
        )

        val run = run("--name", "moving-test", tools = listOf(changing, tools))

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("launcher/style/style.toml changed while the backup was made"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    @Test
    fun aBackupThatFailsItsReadBackCopiesNothingOut() {
        val damaged = File(root, "damaged")
        script(
            damaged,
            "gzip",
            """
            #!/bin/sh
            case $* in
              *-dc*) command -p gzip "$@" | { printf X; tail -c +2; } ;;
              *) command -p gzip "$@" ;;
            esac
            """.trimIndent(),
        )

        val run = run("--name", "readback-test", tools = listOf(damaged, tools))

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("failed its read-back check"))
        assertTrue(downloads.list().orEmpty().isEmpty())
    }

    private class Run(
        val code: Int,
        val out: String,
        val err: String,
    )

    private fun run(
        vararg args: String,
        tools: List<File> = listOf(this.tools),
        env: Map<String, String> = emptyMap(),
        inheritPath: Boolean = true,
    ): Run {
        val process =
            ProcessBuilder(SH!!, posix(script), *args)
                .directory(root)
                .apply {
                    environment()["HOME"] = posix(home)
                    val pathKey = environment().keys.firstOrNull { it.equals("PATH", ignoreCase = File.separatorChar == '\\') } ?: "PATH"
                    environment()[pathKey] = (tools.map { posix(it) } + if (inheritPath) systemPath() else emptyList()).joinToString(":")
                    environment()["TMPDIR"] = posix(tmp)
                    environment()["OMABACKUP_DOWNLOAD"] = posix(downloads)
                    env.forEach { (key, value) -> environment()[key] = value }
                }.start()
        assertTrue("legacy-backup ${args.joinToString(" ")} hung", process.waitFor(300, TimeUnit.SECONDS))
        return Run(process.exitValue(), process.inputStream.bufferedReader().readText(), process.errorStream.bufferedReader().readText())
    }

    private fun contents(backup: BackupArchive): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        backup.read { member, input ->
            if (member.type == Member.Type.FILE) out[member.path] = input.readBytes().toString(Charsets.UTF_8)
        }
        return out
    }

    private fun write(
        dir: File,
        rel: String,
        text: String,
    ) {
        File(dir, rel).apply {
            parentFile.mkdirs()
            writeText(text)
        }
    }

    private fun script(
        dir: File,
        name: String,
        text: String,
    ) {
        dir.mkdirs()
        File(dir, name).apply {
            writeText(text)
            setExecutable(true)
        }
    }

    private companion object {
        val SH: String? =
            listOf("sh", "bash", "C:\\Program Files\\Git\\usr\\bin\\sh.exe", "C:\\Program Files\\Git\\bin\\bash.exe").firstOrNull { candidate ->
                runCatching {
                    val p = ProcessBuilder(candidate, "-c", "exit 0").start()
                    p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0
                }.getOrDefault(false)
            }

        const val STATE = "{\"savedAt\":1700000000,\"values\":{\"count\":3}}"

        val PACMAN =
            """
            #!/bin/sh
            case $1 in
              -Qqen) printf 'bash\nlinux\n' ;;
              -Qqem) ;;
            esac
            """.trimIndent()

        fun omalauncher(phone: File) =
            """
            #!/bin/sh
            case $1 in
              version) echo '{"version":"1.19.0","versionCode":55,"commands":["folders","put","get"]}' ;;
              folders) echo '[{"name":"Download"}]' ;;
              link)
                case $5 in
                  clock.owl) echo '$STATE' ;;
                  *) echo "omalauncher: $5 isn't synced with this device" >&2; exit 3 ;;
                esac
                ;;
              put) cp "$2" "${posix(phone)}/" && echo '{"written":[],"kept":[]}' ;;
              get) cp "${posix(phone)}/$(basename "$2")" "$3/" && echo ok ;;
            esac
            """.trimIndent()

        fun posix(file: File): String = posix(file.path)

        fun posix(path: String): String {
            if (File.separatorChar == '/') return path
            val slashed = path.replace('\\', '/')
            val drive = DRIVE.find(slashed) ?: return slashed
            return "/" + drive.groupValues[1].lowercase() + slashed.substring(2)
        }

        val DRIVE = Regex("^([A-Za-z]):")

        fun systemPath(): List<String> =
            listOf("/usr/bin", "/bin") + (System.getenv("PATH") ?: "").split(File.pathSeparator).filter { it.isNotBlank() }.map { posix(it) }
    }
}
