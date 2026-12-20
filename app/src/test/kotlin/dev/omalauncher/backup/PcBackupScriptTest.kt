package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import dev.omalauncher.upgrade.strings
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

class PcBackupScriptTest {
    private lateinit var root: File
    private lateinit var device: File
    private lateinit var out: File
    private lateinit var adb: File
    private lateinit var passFile: File
    private val script = File("../scripts/pc-backup.py").canonicalFile

    private val layout = "version = 1\n[[page]]\ntiles = [ { widget = \"clock.owl\" } ]\n"
    private val clock = "widget {\n meta { owl: 12 }\n Text { text: \"12:00\" }\n}\n"

    @Before
    fun setUp() {
        assumeNotNull("needs python 3 on PATH", PY)
        root = createTempDirectory("pc-backup").toFile().canonicalFile
        device = File(root, "device").apply { mkdirs() }
        out = File(root, "out").apply { mkdirs() }
        passFile = File(root, "pass.txt").apply { writeText("correct horse\n") }
        adb = stubAdb(File(root, "tools"))
        write("files/home/layout.toml", layout)
        write("files/style/style.toml", "version = 1\nfont = \"Hack\"\n")
        write("files/style/defaults.toml", "version = 1\n")
        write("files/widgets/clock.owl", clock)
        write("files/widgets/.errors", "old")
        write("files/widget-state/clock.owl.json", "{\"v\":1,\"savedAt\":1700000000,\"values\":{\"count\":3}}\n")
        write("files/widget-state/clock.owl.secret", "key")
        write("files/launcher-managed.json", "{}")
        write("files/voice/settings.json", "{\"lang\":\"en\"}")
        write("files/voice/session.json", "{\"log\":\"private\"}")
        write("files/link/paired.json", "{\"peer\":\"x\"}")
        write("files/voip-calls.json", "[]")
        write("files/arch/root/.bashrc", "export EDITOR=vi")
        write("shared_prefs/launcher.xml", LAUNCHER_XML)
        write("shared_prefs/widget_grid.xml", "<map><int name=\"row\" value=\"2\" /></map>")
        write("shared_prefs/shortcuts.xml", "<map><string name=\"first\">app:a</string></map>")
        write("shared_prefs/app_usage.xml", "<map><int name=\"ranking\" value=\"1\" /></map>")
        write("shared_prefs/link.xml", "<map><string name=\"peer\">x</string></map>")
        write("shared_prefs/calls.xml", "<map><string name=\"log\">y</string></map>")
    }

    @Test
    fun aComputerCopyCarriesTheLauncherAndItsTypedPreferences() {
        val run = run("--name", "plain-test")

        assertEquals(run.err, 0, run.code)
        assertTrue(run.out, run.out.contains("backup written: "))
        val backup = BackupReader.open(File(out, "plain-test.omabackup"))
        assertEquals(Manifest.Source.APP_DATA_DUMP, backup.manifest.source)
        assertEquals(55, backup.manifest.appVersionCode)
        assertTrue(backup.manifest.sections.containsAll(listOf("home-layout", "style", "widgets", "widget-values", "launcher-managed", "prefs-launcher", "prefs-widget-grid", "prefs-shortcuts", "voice-settings")))
        assertFalse(backup.manifest.sections.any { it in setOf("voice", "phone-links", "prefs-links", "guest-home", "prefs-calls", "voip-calls") })
        assertTrue(backup.manifest.lost.contains("prefs-launcher: stays on this phone; set it up again if needed (gpu_device, setup_done)"))
        assertTrue(backup.manifest.lost.contains("voice: needs a passphrase to be included"))
        assertTrue(backup.manifest.lost.contains("widget-secrets: stays on this phone; set it up again if needed"))
        assertTrue(backup.manifest.lost.contains("prefs-app-usage: rebuilt by the launcher or Linux setup (ranking)"))
        assertTrue(backup.manifest.lost.any { it.startsWith("prefs-launcher: blob has a type") })
        assertTrue(backup.manifest.lost.any { it.startsWith("guest-home: not read by this copy") })
        assertTrue(backup.manifest.lost.any { it.startsWith("guest-packages: not read by this copy") })
        assertTrue(backup.manifest.notes.any { it.contains("versionCode 55") })

        val files = contents(backup)
        assertEquals(layout, files["launcher/home/layout.toml"])
        assertEquals(clock, files["launcher/widgets/clock.owl"])
        assertEquals("{\"v\":1,\"savedAt\":1700000000,\"values\":{\"count\":3}}\n", files["launcher/widget-state/clock.owl.json"])
        assertTrue(files.keys.none { it.contains(".errors") || it.endsWith(".secret") || it.endsWith("defaults.toml") || it.contains("voice/session") || it.contains("paired") || it.startsWith("guest/") })

        assertEquals(
            mapOf("layout" to "grid", "columns" to 4, "seen" to 1700000000123L, "scale" to 1.25f, "dark" to true, "hidden" to setOf("a", "b")),
            PreferenceJson.decode(files.getValue("prefs/launcher").toByteArray()),
        )
        assertEquals(mapOf("row" to 2), PreferenceJson.decode(files.getValue("prefs/widget_grid").toByteArray()))
        assertNull(files["prefs/app_usage"])
        assertNull(files["prefs/link"])
        assertNull(files["prefs/calls"])
    }

    @Test
    fun anEncryptedCopyNeedsItsPassphraseAndCarriesTheSecretSections() {
        assumeTrue("needs the python cryptography module", hasCrypto())

        val run = run("--passphrase-file", passFile.path, "--name", "enc-test")

        assertEquals(run.err, 0, run.code)
        val file = File(out, "enc-test.omabackup")
        assertEquals(Reason.PASSPHRASE_NEEDED, assertThrows(BackupException::class.java) { BackupReader.open(file) }.reason)
        val backup = BackupReader.open(file, "correct horse".toCharArray())
        assertTrue(backup.encrypted)
        assertTrue(backup.manifest.sections.containsAll(listOf("voice", "phone-links", "prefs-links")))
        assertFalse(backup.manifest.lost.any { it.startsWith("voice: ") })
        val files = contents(backup)
        assertEquals("{\"log\":\"private\"}", files["launcher/voice/session.json"])
        assertEquals(mapOf("peer" to "x"), PreferenceJson.decode(files.getValue("prefs/link").toByteArray()))
        assertFalse(files.keys.any { it.startsWith("prefs/calls") })
    }

    @Test
    fun theRestoreAcceptsTheComputerCopy() {
        assertEquals(0, run("--name", "restore-test").code)
        val file = File(out, "restore-test.omabackup")
        val target = File(root, "target").apply { mkdirs() }
        val env = FakeRestoreEnv(target).apply { home = File(root, "linux-home").apply { mkdirs() } }
        val restore = BackupRestore(env)

        val preview = restore.preview(file, null)
        assertTrue(preview.unknownSections.toString(), preview.unknownSections.isEmpty())
        val report = restore.restore(preview)

        assertTrue(report.failed.toString(), report.failed.isEmpty())
        assertEquals(layout, File(target, "home/layout.toml").readText())
        assertEquals(clock, File(target, "widgets/clock.owl").readText())
        assertEquals("grid", env.stores["launcher"]?.get("layout"))
        assertEquals(2, env.stores["widget_grid"]?.get("row"))
        assertNull(env.stores["launcher"]?.get("gpu_device"))
    }

    @Test
    fun aRefusedRunAsStopsWithAMessageAndWritesNothing() {
        val run = run("--name", "refused-test", refuse = true)

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("run-as refused dev.omalauncher") && run.err.contains("not debuggable"))
        assertTrue(run.err, run.err.contains("legacy-backup.sh"))
        assertTrue(out.list().orEmpty().isEmpty())
    }

    @Test
    fun aMissingAdbSaysSoAndWritesNothing() {
        val run = run("--name", "no-adb-test", adbPath = File(root, "no-such-adb").path)

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("set ADB"))
        assertTrue(out.list().orEmpty().isEmpty())
    }

    @Test
    fun encryptingWithoutTheCryptographyModuleWritesNothing() {
        val noCrypto = File(root, "no-crypto").apply { mkdirs() }
        File(noCrypto, "cryptography.py").writeText("raise ImportError('no module')\n")

        val run = run("--passphrase-file", passFile.path, "--name", "no-crypto-test", pythonPath = noCrypto.path)

        assertEquals(1, run.code)
        assertTrue(run.err, run.err.contains("cryptography"))
        assertTrue(out.list().orEmpty().isEmpty())
    }

    @Test
    fun aNameThatIsAlreadyTakenIsRefusedAndTheFileIsLeftAlone() {
        File(out, "taken.omabackup").writeText("mine")

        val run = run("--name", "taken")

        assertEquals(run.err, 1, run.code)
        assertTrue(run.err, run.err.contains("already exists"))
        assertEquals("mine", File(out, "taken.omabackup").readText())
    }

    @Test
    fun theSectionsTheScriptCopiesAreTheRegistry() {
        val run = run("--sections")

        assertEquals(run.err, 0, run.code)
        val listed = JSONArray(run.out)
        val byId = (0 until listed.length()).map { listed.getJSONObject(it) }.associateBy { it.getString("id") }
        assertEquals(BackupSections.all.map { it.id }.toSet(), byId.keys)
        for (section in BackupSections.all) {
            val json = byId.getValue(section.id)
            assertEquals(section.id, section.kind.name, json.getString("kind"))
            assertEquals(section.id, section.paths.toList(), json.getJSONArray("paths").strings())
            assertEquals(section.id, section.except, json.getJSONArray("except").strings())
            val keys = json.getJSONObject("keys")
            assertEquals(section.id, section.keys.mapValues { it.value.name }, keys.keys().asSequence().associateWith { keys.getString(it) })
        }
    }

    private class Run(
        val code: Int,
        val out: String,
        val err: String,
    )

    private fun run(
        vararg args: String,
        refuse: Boolean = false,
        adbPath: String = adb.path,
        pythonPath: String? = null,
    ): Run {
        val stdout = File(root, "stdout.txt")
        val stderr = File(root, "stderr.txt")
        val full = if ("--sections" in args) args.toList() else listOf("--out", out.path) + args
        val process =
            ProcessBuilder(listOf(PY!!, script.path) + full)
                .directory(root)
                .redirectOutput(stdout)
                .redirectError(stderr)
                .apply {
                    environment()["ADB"] = adbPath
                    environment()["STUB_ROOT"] = device.path
                    if (refuse) environment()["STUB_REFUSE"] = "1"
                    pythonPath?.let { environment()["PYTHONPATH"] = it }
                }.start()
        assertTrue("pc-backup ${args.joinToString(" ")} hung", process.waitFor(300, TimeUnit.SECONDS))
        return Run(process.exitValue(), stdout.readText(), stderr.readText())
    }

    private fun stubAdb(dir: File): File {
        dir.mkdirs()
        val stub = File(dir, "stub.py").apply { writeText(STUB) }
        val python = PY!!
        return if (File.separatorChar == '\\') {
            File(dir, "adb.bat").apply { writeText("@echo off\r\n\"$python\" \"${stub.path}\" %*\r\n") }
        } else {
            File(dir, "adb").apply {
                writeText("#!/bin/sh\nexec \"$python\" \"${stub.path}\" \"\$@\"\n")
                setExecutable(true)
            }
        }
    }

    private fun hasCrypto(): Boolean =
        runCatching {
            ProcessBuilder(PY!!, "-c", "import cryptography.hazmat.primitives.ciphers.aead").start().let { it.waitFor(30, TimeUnit.SECONDS) && it.exitValue() == 0 }
        }.getOrDefault(false)

    private fun contents(backup: BackupArchive): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        backup.read { member, input ->
            if (member.type == Member.Type.FILE) out[member.path] = input.readBytes().toString(Charsets.UTF_8)
        }
        return out
    }

    private fun write(
        rel: String,
        text: String,
    ) {
        val file = File(device, rel)
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    private companion object {
        val PY: String? =
            listOf("python3", "python").firstOrNull { candidate ->
                runCatching {
                    val p = ProcessBuilder(candidate, "-c", "import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)").start()
                    p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0
                }.getOrDefault(false)
            }

        val LAUNCHER_XML =
            """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <string name="layout">grid</string>
                <int name="columns" value="4" />
                <long name="seen" value="1700000000123" />
                <float name="scale" value="1.25" />
                <boolean name="dark" value="true" />
                <set name="hidden"><string>b</string><string>a</string></set>
                <boolean name="setup_done" value="true" />
                <string name="gpu_device">Mali</string>
                <bytes name="blob" value="AAE=" />
            </map>
            """.trimIndent()

        val STUB =
            """
            import os
            import shlex
            import sys

            PACKAGE = "dev.omalauncher"
            root = os.environ["STUB_ROOT"]
            tokens = shlex.split(sys.argv[2]) if len(sys.argv) > 2 else []


            def fail(text, code=1):
                sys.stderr.write(text + "\n")
                sys.exit(code)


            if tokens[:1] == ["dumpsys"]:
                sys.stdout.write("    versionCode=55 minSdk=29\n    versionName=1.19.0\n")
                sys.exit(0)
            if tokens[:2] != ["run-as", PACKAGE]:
                fail("stub: unexpected command " + " ".join(tokens), 2)
            if os.environ.get("STUB_REFUSE") == "1":
                fail("run-as: package '" + PACKAGE + "' is not debuggable")
            rest = tokens[2:]
            if rest == ["id"]:
                sys.stdout.write("uid=10123(u0_a123) gid=10123(u0_a123)\n")
            elif rest[:1] == ["find"]:
                path = os.path.join(root, rest[1])
                if not os.path.exists(path):
                    fail("find: " + rest[1] + ": No such file or directory")
                if os.path.isfile(path):
                    sys.stdout.write(rest[1] + "\n")
                for dirpath, _, names in os.walk(path):
                    for name in names:
                        sys.stdout.write(os.path.relpath(os.path.join(dirpath, name), root).replace(os.sep, "/") + "\n")
            elif rest[:1] == ["cat"]:
                path = os.path.join(root, rest[1])
                if not os.path.isfile(path):
                    fail("cat: " + rest[1] + ": No such file or directory")
                sys.stdout.buffer.write(open(path, "rb").read())
            else:
                fail("stub: unexpected run-as command " + " ".join(rest), 2)
            """.trimIndent() + "\n"
    }
}
