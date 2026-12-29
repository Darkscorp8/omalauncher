package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class WidgetIdentityIndexTest {
    @get:Rule val temp = TemporaryFolder()

    private val root get() = temp.root
    private val store by lazy { File(root, "identities/index.json") }
    private val state by lazy { File(root, "state").apply { mkdirs() } }
    private val revisions by lazy { File(root, "revisions").apply { mkdirs() } }
    private var serial = 0
    private var now = 1000L

    private fun identity() = WidgetIdentity(store, state, revisions, { "id${++serial}" }, { now++ })

    @Test
    fun cleanReconcilesStillMigrateLegacyFilesThatArriveLater() {
        val identity = identity()
        val names = setOf("clock.owl", "notes.owl")
        val first = identity.reconcile(names)
        val id = first.ids.getValue("clock.owl")
        val bytes = store.readBytes()
        repeat(20) {
            assertEquals(first.ids, identity.reconcile(names).ids)
            assertTrue(bytes.contentEquals(store.readBytes()))
        }
        File(state, "clock.owl.json").writeText("clock")
        File(state, "clock.owl.secret").writeText("secret")
        File(state, "unused.owl.json").writeText("old")
        File(revisions, "clock.owl").apply { mkdirs() }.resolve("old.owl").writeText("old source")
        File(revisions, "unused.owl").mkdirs()
        assertEquals(first.ids, identity.reconcile(names).ids)
        assertEquals("clock", File(state, "$id.json").readText())
        assertEquals("secret", File(state, "$id.secret").readText())
        assertEquals("old source", File(revisions, "$id/old.owl").readText())
        assertFalse(File(state, "clock.owl.json").exists())
        assertFalse(File(state, "unused.owl.json").exists())
        assertFalse(File(revisions, "unused.owl").exists())
        assertTrue(bytes.contentEquals(store.readBytes()))
    }

    @Test
    fun unconventionalLegacyFileNameStillUsesTheExistingMigrationPath() {
        val identity = identity()
        File(state, "clock.json").writeText("saved")
        val id = identity.reconcile(setOf("clock")).ids.getValue("clock")
        assertEquals("saved", File(state, "$id.json").readText())
        assertFalse(File(state, "clock.json").exists())
    }

    @Test
    fun linkedIndexFollowsRenamesOrphansRemovalAndReopen() {
        val identity = identity()
        val names = mutableSetOf("a.owl", "b.owl")
        val initial = identity.reconcile(names)
        val a = initial.ids.getValue("a.owl")
        val b = initial.ids.getValue("b.owl")
        identity.begin(a, "b.owl")
        names.remove("a.owl")
        val renamed = identity.reconcile(names)
        assertEquals(a, identity.linkedId("b.owl"))
        assertNull(identity.linkedId("a.owl"))
        assertTrue(renamed.orphaned.any { it.id == b })
        assertEquals(a, identity.resolve("b.owl"))
        identity.acknowledge(a)
        identity.acknowledgeOrphan(b)
        identity.remove(b)
        assertEquals(a, identity.linkedId("b.owl"))
        assertEquals(a, identity().linkedId("b.owl"))
        identity.remove(a)
        assertNull(identity.linkedId("b.owl"))
        assertNull(identity().linkedId("b.owl"))
    }

    @Test
    fun failedPublicationCanBeRetriedOnAnOtherwiseUnchangedReconcile() {
        val identity = identity()
        val names = setOf("a.owl")
        val id = identity.reconcile(names).ids.getValue("a.owl")
        assertTrue(store.delete())
        assertTrue(store.mkdir())
        assertThrows(Exception::class.java) { identity.markOffered(names) }
        assertTrue(store.delete())
        assertEquals(id, identity.reconcile(names).ids.getValue("a.owl"))
        val reopened = identity()
        assertEquals(id, reopened.linkedId("a.owl"))
        assertTrue(reopened.records().single().offered)
    }

    @Test
    fun randomLifecycleIndexMatchesPersistedRecords() {
        val identity = identity()
        val random = Random(743)
        val names = mutableSetOf("seed.owl")
        repeat(180) {
            val name = "widget-${random.nextInt(32)}.owl"
            when (random.nextInt(4)) {
                0 -> names.add(name)
                1 -> names.remove(name)
                2 -> identity.markOffered(names)
                3 -> identity.linkedId(name)?.let(identity::remove)
            }
            if (names.isEmpty()) names.add("seed.owl")
            val result = identity.reconcile(names)
            val expected = identity.records().filter { it.orphanedAt == null }.associate { it.file to it.id }
            assertEquals(expected, result.ids)
            for (candidate in (0..31).map { "widget-$it.owl" } + "seed.owl") {
                assertEquals(expected[candidate], identity.linkedId(candidate))
            }
            assertEquals(expected, identity().records().filter { it.orphanedAt == null }.associate { it.file to it.id })
        }
    }
}
