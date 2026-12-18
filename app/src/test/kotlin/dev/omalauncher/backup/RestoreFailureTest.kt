package dev.omalauncher.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

class RestoreFailureTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun preview(engine: BackupRestore): RestorePreview {
        val file = tmp.newFile()
        val item = Item.Regular("launcher/themes/example", 3) { "new".byteInputStream() }
        BackupWriter.write(file, Manifest(Manifest.Source.APP, 1, listOf("themes")), listOf(item))
        return engine.preview(file, null)
    }

    private fun failure(env: RestoreEnv): RestoreFailure {
        val engine = BackupRestore(env)
        val ready = preview(engine)
        var phase = RestorePhase.RECOVER
        val error = assertThrows(Exception::class.java) { engine.restore(ready) { phase = it } }
        return RestoreFailure(phase, error)
    }

    @Test
    fun readAndRecoveryFailuresDoNotExposePrivateDetails() {
        assertEquals("READ-ACCESS", RestoreFailure(RestorePhase.READ, SecurityException("content://private")).code)
        val base = FakeRestoreEnv(tmp.newFolder())
        val local = File(base.filesDir, "home-lock.json").apply { writeText("original") }
        val recovery =
            RecoverySnapshot(
                BackupSource(base.filesDir, { emptyMap() }, { 420 }, 42),
                base.filesDir,
                tmp.newFolder(),
                versionCode = 42,
                freeBytes = {
                    local.appendText("changed after planning")
                    Long.MAX_VALUE
                },
            )
        val env =
            object : RestoreEnv by base {
                override fun keepRecoveryCopy(reason: String) {
                    recovery.take(reason)
                }
            }
        assertEquals("COPY-CHANGED", failure(env).code)
    }

    @Test
    fun copiedDiagnosticIncludesTypesAndFramesButNotSensitiveMessages() {
        val original = IllegalStateException(
            "password=test-password",
            FileNotFoundException("/private/archive.omabackup"),
        )
        original.stackTrace = arrayOf(StackTraceElement("dev.omalauncher.backup.RecoverySnapshot", "take", "/private/source", 55))
        val value = RestoreFailure(RestorePhase.COPY, original).diagnostic
        assertTrue(value.contains("COPY-FILE"))
        assertTrue(value.contains("IllegalStateException"))
        assertTrue(value.contains("FileNotFoundException"))
        assertTrue(value.contains("RecoverySnapshot.take:55"))
        assertFalse(value.contains("test-password"))
        assertFalse(value.contains("/private"))
    }

    @Test
    fun stagingRecognizesWriteFailureWrappedByTheArchiveReader() {
        val env =
            object : RestoreEnv by FakeRestoreEnv(tmp.newFolder()) {
                override fun chmod(file: File, mode: Int) = throw IOException("ENOSPC: /private/file")
            }
        val failure = failure(env)
        assertEquals("STAGE-SPACE", failure.code)
        assertEquals(BackupException.Reason.LIMIT, failure.reason)
    }

    @Test
    fun journalWriteFailureIsDistinctFromApplyingData() {
        val base = FakeRestoreEnv(tmp.newFolder())
        val env =
            object : RestoreEnv by base {
                override fun checkpoint(stage: String) {
                    if (stage == "snapshot") File(filesDir, "restore/journal.json").mkdirs()
                }
            }
        assertEquals("JOURNAL-IO", failure(env).code)
    }

    @Test
    fun anApplyFailureCanLeaveACompletedSectionInPlaceAfterRecovery() {
        val base = FakeRestoreEnv(tmp.newFolder())
        val env =
            object : RestoreEnv by base {
                override fun linuxHome(): File? = throw IOException("/private/home")
            }
        assertEquals("APPLY-IO", failure(env).code)
        BackupRestore(base).recover()
        assertEquals("new", File(base.filesDir, "themes/example").readText())
    }
}
