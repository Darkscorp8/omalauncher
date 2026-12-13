package dev.omalauncher.widgets

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TemporaryTilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file by lazy { File(tmp.root, TemporaryTiles.FILE_NAME) }
    private val name = "clock.owl"
    private var elapsed = 1_000_000L
    private var wall = 1_700_000_000_000L

    private fun tiles() = TemporaryTiles(file, elapsed = { elapsed }, wall = { wall })

    private fun passTime(millis: Long) {
        elapsed += millis
        wall += millis
    }

    @Test
    fun aShownTileSurvivesARestartUntilItsDeadline() {
        assertTrue(tiles().show(name, TemporaryDuration.FIVE_MINUTES))
        passTime(4 * 60_000L)
        assertTrue(tiles().shown(name))
    }

    @Test
    fun aTileEndsAtItsDeadlineAndStaysHiddenAfterARestart() {
        tiles().show(name, TemporaryDuration.FIVE_MINUTES)
        passTime(5 * 60_000L)
        assertFalse(tiles().shown(name))
        assertEquals(listOf(name), tiles().hidden())
    }

    @Test
    fun aTileWithoutADeadlineStaysUntilItIsFinished() {
        val store = tiles()
        store.show(name, TemporaryDuration.UNTIL_DONE)
        passTime(100L * 24 * 60 * 60_000L)
        assertTrue(tiles().shown(name))
        assertNull(tiles().nextDeadline())
    }

    @Test
    fun aRebootEndsEveryShownLease() {
        tiles().show(name, TemporaryDuration.UNTIL_DONE)
        elapsed = 500
        assertEquals(setOf(name), tiles().reconcile())
        assertFalse(tiles().shown(name))
    }

    @Test
    fun aWallClockChangeEndsTheLease() {
        tiles().show(name, TemporaryDuration.TWO_HOURS)
        wall += 10 * 60_000L
        assertFalse(tiles().shown(name))
    }

    @Test
    fun aWallClockDriftWithinTheSlackKeepsTheLease() {
        tiles().show(name, TemporaryDuration.TWO_HOURS)
        wall += TemporaryTiles.BOOT_SLACK_MS
        assertTrue(tiles().shown(name))
    }

    @Test
    fun aStaleTokenCannotEndANewerLease() {
        val store = tiles()
        store.show(name, TemporaryDuration.HALF_HOUR)
        val token = tokenOf(store)
        store.dismiss(name)
        store.show(name, TemporaryDuration.HALF_HOUR)
        val newer = tokenOf(store)
        assertNotEquals(token, newer)
        assertFalse(store.finish(name, token))
        assertTrue(store.shown(name))
        assertTrue(store.finish(name, newer))
        assertFalse(store.shown(name))
        assertFalse(store.finish(name, newer))
    }

    @Test
    fun showingAShownTileKeepsItsLease() {
        val store = tiles()
        assertTrue(store.show(name, TemporaryDuration.HALF_HOUR))
        val token = tokenOf(store)
        assertFalse(store.show(name, TemporaryDuration.TWO_HOURS))
        assertEquals(token, tokenOf(store))
    }

    @Test
    fun dismissHidesOnceAndPinRemovesTheMarker() {
        val store = tiles()
        store.show(name, TemporaryDuration.FIVE_MINUTES)
        assertTrue(store.dismiss(name))
        assertFalse(store.dismiss(name))
        assertEquals(listOf(name), store.hidden())

        assertTrue(store.pin(name))
        assertFalse(store.has(name))
        assertFalse(tiles().has(name))
        assertFalse(store.pin(name))
    }

    @Test
    fun aNearestDeadlineIsTheEarliestOfTheShownLeases() {
        val store = tiles()
        store.show("a.owl", TemporaryDuration.TWO_HOURS)
        store.show("b.owl", TemporaryDuration.FIVE_MINUTES)
        store.show("c.owl", TemporaryDuration.UNTIL_DONE)
        assertEquals(elapsed + TemporaryDuration.FIVE_MINUTES.millis!!, store.nextDeadline())
    }

    @Test
    fun aRenamedWidgetKeepsItsLease() {
        val store = tiles()
        store.show(name, TemporaryDuration.HALF_HOUR)
        store.renamed(name, "renamed.owl")
        assertFalse(store.has(name))
        assertTrue(tiles().shown("renamed.owl"))
    }

    @Test
    fun aNameWithoutAnEntryIsNotTemporary() {
        assertFalse(tiles().has(name))
        assertFalse(tiles().shown(name))
        assertEquals(emptyList<String>(), tiles().hidden())
    }

    @Test
    fun theFileIsAVersionedDocument() {
        tiles().show(name, TemporaryDuration.FIVE_MINUTES)
        val text = JSONObject(file.readText())
        assertEquals(TemporaryTiles.VERSION, text.getInt("v"))
        assertEquals(name, text.getJSONObject("data").getJSONArray("tiles").getJSONObject(0).getString("file"))
    }

    private fun standing(
        store: TemporaryTiles,
        placed: Boolean = false,
    ) = store.standing(name, placed)

    private fun tokenOf(store: TemporaryTiles) = (standing(store) as TemporaryTiles.Standing.Shown).token

    @Test
    fun aDamagedStoreIsNotReadAsEmpty() {
        for (damaged in listOf("{not json", "", "[]", """{"v":1,"data":{"tiles":[{"file":"clock.owl","token":"t","boot":"x"}]}}""")) {
            file.writeText(damaged)
            assertEquals(TemporaryTiles.Standing.Unknown, standing(tiles()))
        }
    }

    @Test
    fun aDamagedStoreIsLeftUntouchedAndChangesNothing() {
        val damaged = "{not json"
        file.writeText(damaged)
        val store = tiles()
        assertFalse(store.show(name, TemporaryDuration.FIVE_MINUTES))
        assertFalse(store.dismiss(name))
        assertFalse(store.pin(name))
        assertFalse(store.finish(name, "token"))
        assertEquals(damaged, file.readText())
        assertEquals(TemporaryTiles.Standing.Unknown, standing(store))
    }

    @Test
    fun aPlacedWidgetIsPermanentEvenWhenTheStoreIsDamaged() {
        file.writeText("{not json")
        assertEquals(TemporaryTiles.Standing.Permanent, standing(tiles(), placed = true))
    }

    @Test
    fun aStoreThatCannotBeWrittenShowsNoTile() {
        val blocker = File(tmp.root, "blocked").apply { writeText("a file, not a folder") }
        val store = TemporaryTiles(File(blocker, TemporaryTiles.FILE_NAME), elapsed = { elapsed }, wall = { wall })
        assertFalse(store.show(name, TemporaryDuration.FIVE_MINUTES))
        assertEquals(TemporaryTiles.Standing.Permanent, standing(store))
    }

    @Test
    fun aTimerTileIsHiddenAfterItsExpiryAndARestart() {
        tiles().show(name, TemporaryDuration.FIVE_MINUTES)
        passTime(5 * 60_000L)
        assertEquals(TemporaryTiles.Standing.Hidden, standing(tiles()))
        assertNull(tiles().nextDeadline())
    }

    @Test
    fun anEventDrivenTileIsHiddenAfterItsDoneAndARestart() {
        val store = tiles()
        store.show(name, TemporaryDuration.UNTIL_DONE)
        val token = (standing(store) as TemporaryTiles.Standing.Shown).token
        assertTrue(store.finish(name, token))
        passTime(100L * 24 * 60 * 60_000L)
        assertEquals(TemporaryTiles.Standing.Hidden, standing(tiles()))
        assertNull(tiles().nextDeadline())
    }

    @Test
    fun aShownTileKeepsItsLeaseAcrossARestart() {
        val store = tiles()
        store.show(name, TemporaryDuration.HALF_HOUR)
        val token = (standing(store) as TemporaryTiles.Standing.Shown).token
        assertEquals(token, (standing(tiles()) as TemporaryTiles.Standing.Shown).token)
    }

    @Test
    fun aPinnedTileSurvivesItsExpiryAndARestart() {
        val store = tiles()
        store.show(name, TemporaryDuration.FIVE_MINUTES)
        assertTrue(store.pin(name))
        passTime(10 * 60_000L)
        assertEquals(TemporaryTiles.Standing.Permanent, standing(store, placed = true))
        assertEquals(TemporaryTiles.Standing.Permanent, standing(tiles(), placed = true))
        assertEquals(TemporaryTiles.Standing.Permanent, standing(tiles(), placed = false))
    }

    @Test
    fun aDismissedTileStaysHiddenAfterARestartUntilItIsShownAgain() {
        val store = tiles()
        store.show(name, TemporaryDuration.TWO_HOURS)
        store.dismiss(name)
        assertEquals(TemporaryTiles.Standing.Hidden, standing(tiles()))
        assertTrue(tiles().show(name, TemporaryDuration.FIVE_MINUTES))
        assertTrue(standing(tiles()) is TemporaryTiles.Standing.Shown)
    }
}
