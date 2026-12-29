package dev.omalauncher.apps

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class PersonalPackagesTest {
    private data class App(val pkg: String, val component: String, val profile: Long?) {
        val key = "$pkg/$component" + (profile?.let { "@$it" } ?: "")
    }

    private fun index(apps: androidx.compose.runtime.snapshots.SnapshotStateList<App>) =
        PersonalPackages(apps, { it.profile == null }, App::pkg, App::key)

    private fun old(apps: List<App>, key: String): String {
        if ('@' in key) return key
        val pkg = key.substringBefore('/')
        val drawer = apps.filter { it.profile == null && it.pkg == pkg }
        return if (drawer.size == 1 && drawer[0].key == key) pkg else key
    }

    @Test fun matchesOldPackageAndKeyResolutionIncludingAmbiguityAndProfiles() {
        val random = Random(271)
        repeat(80) {
            val apps = List(random.nextInt(0, 100)) { App("pkg${random.nextInt(25)}", ".A${random.nextInt(5)}", if (random.nextInt(3) == 0) 8L else null) }
            val state = mutableStateListOf<App>().apply { addAll(apps) }
            val indexed = index(state)
            for (key in apps.map { it.key } + listOf("unknown/.Other", "pkg0/.Other", "pkg0/.Other@8", "pkg0")) {
                assertEquals(old(apps, key), indexed.fileKey(key))
            }
            for (pkg in (0..26).map { "pkg$it" }) {
                assertEquals(apps.firstOrNull { it.profile == null && it.pkg == pkg }, indexed.first(pkg))
            }
        }
    }

    @Test fun reflectsRemovalRenameReorderingAndSnapshotDiscard() {
        val personal = App("one", ".Main", null)
        val work = App("one", ".Main", 42L)
        val other = App("one", ".Other", null)
        val apps = mutableStateListOf(personal, work)
        val indexed = index(apps)
        assertEquals("one", indexed.fileKey(personal.key))
        assertEquals(work.key, indexed.fileKey(work.key))
        val snapshot = Snapshot.takeMutableSnapshot()
        try {
            snapshot.enter {
                apps.add(0, other)
                assertEquals(other, indexed.first("one"))
                assertEquals(personal.key, indexed.fileKey(personal.key))
            }
        } finally {
            snapshot.dispose()
        }
        assertEquals(personal, indexed.first("one"))
        assertEquals("one", indexed.fileKey(personal.key))
        Snapshot.withMutableSnapshot {
            apps.remove(personal)
            apps.add(other)
        }
        assertEquals(other, indexed.first("one"))
        assertEquals(personal.key, indexed.fileKey(personal.key))
        assertEquals("one", indexed.fileKey(other.key))
        Snapshot.withMutableSnapshot { apps.remove(other) }
        assertNull(indexed.first("one"))
    }
}
