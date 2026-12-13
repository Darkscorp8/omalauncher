package dev.omalauncher.widgets

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeLockTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, "home-lock.json") }

    @Test
    fun aHomeWithoutTheFileIsUnlocked() {
        assertFalse(HomeLock(file).locked)
    }

    @Test
    fun theLockAndItsUnlockSurviveARestart() {
        HomeLock(file).set(true)
        assertTrue(HomeLock(file).locked)

        HomeLock(file).set(false)
        assertFalse(HomeLock(file).locked)
    }

    @Test
    fun aDamagedLockFileReadsAsUnlockedSoRecoveryStaysReachable() {
        file.writeText("not json")
        assertFalse(HomeLock(file).locked)
    }

    @Test
    fun theLockIsWrittenAsAVersionedDocument() {
        HomeLock(file).set(true)
        val text = JSONObject(file.readText())
        assertEquals(HomeLock.VERSION, text.getInt("v"))
        assertTrue(text.getJSONObject("data").getBoolean("locked"))
    }
}
