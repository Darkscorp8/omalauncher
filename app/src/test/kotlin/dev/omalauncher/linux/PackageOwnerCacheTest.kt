package dev.omalauncher.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageOwnerCacheTest {
    @get:Rule val dir = TemporaryFolder()

    private val rootfs get() = dir.root
    private val localDb get() = File(rootfs, "var/lib/pacman/local")
    private val applications get() = File(rootfs, "root/.local/share/applications")

    private val appPath = "usr/share/applications/example.desktop"
    private val otherPath = "usr/share/applications/another.desktop"
    private val app = LinuxApp("Example", "example", false, "example", null)
    private val fakeStamp = ManifestStamp(1, 2, 3, 4, 5, 6, 7)

    private fun manifest(name: String, path: String): File =
        File(localDb, "$name-1.0-1/files").also {
            it.parentFile!!.mkdirs()
            it.writeText("%FILES%\n$path\n")
        }

    private fun read(file: File, paths: Set<String>): Set<String>? =
        if (!file.isFile) null else file.useLines { lines -> lines.filter { it in paths }.toSet() }

    @Test
    fun sameVersionReinstallWithRestoredMtimeChangesTheOwner() {
        val a = manifest("first", appPath)
        val b = manifest("second", otherPath)
        val index = AppRemovals(rootfs, applications)
        assertEquals(AppRemoval.Package("first"), index.of(listOf(app))[app.id])
        for ((file, replacement) in listOf(a to otherPath, b to appPath)) {
            val replacementFile = File(file.parentFile, "files.tmp")
            replacementFile.writeText("%FILES%\n$replacement\n")
            assertEquals(file.length(), replacementFile.length())
            val modified = Files.getLastModifiedTime(file.toPath())
            Files.setLastModifiedTime(replacementFile.toPath(), modified)
            val previous = unixManifestStamp(file)
            Files.move(replacementFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            assertEquals(modified, Files.getLastModifiedTime(file.toPath()))
            assertNotEquals(previous, unixManifestStamp(file))
        }
        assertEquals(AppRemoval.Package("second"), index.of(listOf(app))[app.id])
    }

    @Test
    fun inPlaceSameSizeEditAndRestoredMtimeInvalidatesKernelChangeStamp() {
        val file = manifest("first", appPath)
        val index = AppRemovals(rootfs, applications)
        assertEquals(AppRemoval.Package("first"), index.of(listOf(app))[app.id])
        val stamp = requireNotNull(unixManifestStamp(file))
        val modified = Files.getLastModifiedTime(file.toPath())
        Thread.sleep(20)
        file.writeText("%FILES%\n$otherPath\n")
        Files.setLastModifiedTime(file.toPath(), modified)
        val edited = requireNotNull(unixManifestStamp(file))
        assertEquals(stamp.size, edited.size)
        assertEquals(stamp.inode, edited.inode)
        assertEquals(modified, Files.getLastModifiedTime(file.toPath()))
        assertTrue(stamp.changedSeconds != edited.changedSeconds || stamp.changedNanos != edited.changedNanos)
        assertEquals(emptyMap<String, AppRemoval>(), index.of(listOf(app)))
    }

    @Test
    fun explicitInvalidationRefreshesEvenWhenMetadataProviderCannotDistinguishAnEdit() {
        val file = manifest("first", appPath)
        val index = AppRemovals(rootfs, applications) { fakeStamp }
        assertEquals(AppRemoval.Package("first"), index.of(listOf(app))[app.id])
        file.writeText("%FILES%\n$otherPath\n")
        index.invalidate()
        assertEquals(emptyMap<String, AppRemoval>(), index.of(listOf(app)))
    }

    @Test
    fun removalRevalidatesFreshOwnershipAndCurrentEntryEvenWithAnIdenticalStamp() {
        val desktop = File(rootfs, appPath)
        desktop.parentFile!!.mkdirs()
        desktop.writeText("[Desktop Entry]\nType=Application\nName=Example\nExec=example\n")
        val current = loadLinuxApps(rootfs, applications).single()
        val file = manifest("first", appPath)
        val expected = AppRemoval.Package("first")
        val index = AppRemovals(rootfs, applications) { fakeStamp }
        assertEquals(expected, index.of(listOf(current))[current.id])
        assertEquals(setOf(current.id), verifiedRemovalIds(rootfs, applications, current, expected) { fakeStamp })
        file.writeText("%FILES%\n$otherPath\n")
        manifest("second", appPath)
        assertNull(verifiedRemovalIds(rootfs, applications, current, expected) { fakeStamp })
        assertEquals(setOf(current.id), verifiedRemovalIds(rootfs, applications, current, AppRemoval.Package("second")) { fakeStamp })
        desktop.appendText("NoDisplay=true\n")
        assertNull(verifiedRemovalIds(rootfs, applications, current, AppRemoval.Package("second")) { fakeStamp })
    }

    @Test
    fun strictRemovalNeverAuthorizesFallbackEntryWithAnIncompleteDatabase() {
        val desktop = File(applications, "example.desktop")
        applications.mkdirs()
        desktop.writeText("[Desktop Entry]\nType=Application\nName=Example\nExec=example\n")
        val current = loadLinuxApps(rootfs, applications).single()
        val removal = AppRemoval.Entry(desktop)
        assertNull(verifiedRemovalIds(rootfs, applications, current, removal))
        localDb.mkdirs()
        assertNull(verifiedRemovalIds(rootfs, applications, current, removal))
        File(localDb, "ALPM_DB_VERSION").writeText("9")
        assertNull(verifiedRemovalIds(rootfs, applications, current, removal))
        val file = manifest("first", otherPath)
        assertEquals(setOf(current.id), verifiedRemovalIds(rootfs, applications, current, removal))
        assertNull(verifiedRemovalIds(rootfs, applications, current, removal) { null })
        assertTrue(file.delete())
        assertEquals(removal, AppRemovals(rootfs, applications).of(listOf(current))[current.id])
        assertNull(verifiedRemovalIds(rootfs, applications, current, removal))
    }

    @Test
    fun strictLookupRejectsDistinctPackagesClaimingTheSamePath() {
        manifest("first", appPath)
        manifest("second", appPath)
        val cache = PackageOwnerCache(localDb)
        assertEquals(1, cache.owners(setOf(appPath)).size)
        assertNull(cache.verifiedOwners(setOf(appPath)))
    }

    @Test
    fun strictLookupRejectsUnreadableAndChangingManifests() {
        manifest("first", appPath)
        manifest("second", otherPath)
        assertNull(PackageOwnerCache(localDb, read = { _, _ -> null }).verifiedOwners(setOf(appPath)))
        var version = 0L
        val changing = PackageOwnerCache(
            localDb,
            stamp = { fakeStamp.copy(changedSeconds = version) },
            read = { source, paths ->
                read(source, paths).also { version++ }
            },
        )
        assertNull(changing.verifiedOwners(setOf(appPath)))
        val versions = HashMap<File, Long>()
        var first: File? = null
        val lateChange = PackageOwnerCache(
            localDb,
            stamp = { fakeStamp.copy(changedSeconds = versions[it] ?: 0L) },
            read = { source, paths ->
                read(source, paths).also {
                    val previous = first
                    if (previous == null) first = source else versions[previous] = 1L
                }
            },
        )
        assertNull(lateChange.verifiedOwners(setOf(appPath)))
        val newPackage = PackageOwnerCache(
            localDb,
            stamp = { fakeStamp },
            read = { source, paths ->
                read(source, paths).also { manifest("third", otherPath) }
            },
        )
        assertNull(newPackage.verifiedOwners(setOf(appPath)))
    }

    @Test
    fun verifiedGroupDoesNotIncludeAnAppWhoseOwnerChangedSinceLastCatalogRefresh() {
        val firstDesktop = File(rootfs, appPath)
        firstDesktop.parentFile!!.mkdirs()
        firstDesktop.writeText("[Desktop Entry]\nType=Application\nName=Example\nExec=example\n")
        val secondDesktop = File(rootfs, otherPath)
        secondDesktop.writeText("[Desktop Entry]\nType=Application\nName=Another\nExec=another\n")
        val current = loadLinuxApps(rootfs, applications)
        val chosen = current.single { it.id == "example" }
        val file = manifest("first", appPath)
        file.appendText("$otherPath\n")
        val removal = AppRemoval.Package("first")
        val old = AppRemovals(rootfs, applications) { fakeStamp }.of(current)
        assertEquals(setOf("example", "another"), old.filterValues { it == removal }.keys)
        file.writeText("%FILES%\n$appPath\n")
        manifest("second", otherPath)
        assertEquals(setOf("example"), verifiedRemovalIds(rootfs, applications, chosen, removal) { fakeStamp })
    }

    @Test
    fun unsupportedStampsNeverCacheOldManifestContent() {
        val file = manifest("first", appPath)
        val index = AppRemovals(rootfs, applications) { null }
        assertEquals(AppRemoval.Package("first"), index.of(listOf(app))[app.id])
        file.writeText("%FILES%\n$otherPath\n")
        assertEquals(emptyMap<String, AppRemoval>(), index.of(listOf(app)))
        file.delete()
        assertEquals(emptyMap<String, AppRemoval>(), index.of(listOf(app)))
        manifest("first", appPath)
        assertEquals(AppRemoval.Package("first"), index.of(listOf(app))[app.id])
    }

    @Test
    fun unchangedManifestsAreNotReadAndChangedOnesAreReadIndependently() {
        val one = manifest("first", appPath)
        manifest("second", otherPath)
        val reads = ArrayList<Pair<String, Set<String>>>()
        val cache =
            PackageOwnerCache(localDb, read = { file, paths ->
                reads.add(file.parentFile!!.name to paths)
                read(file, paths)
            })
        assertEquals(mapOf(appPath to "first"), cache.owners(setOf(appPath)))
        assertEquals(2, reads.size)
        reads.clear()
        repeat(10) { assertEquals(mapOf(appPath to "first"), cache.owners(setOf(appPath))) }
        assertTrue(reads.isEmpty())
        assertEquals(mapOf(appPath to "first", otherPath to "second"), cache.owners(setOf(appPath, otherPath)))
        assertEquals(2, reads.size)
        assertTrue(reads.all { it.second == setOf(otherPath) })
        reads.clear()
        assertEquals(mapOf(otherPath to "second"), cache.owners(setOf(otherPath)))
        assertTrue(reads.isEmpty())
        Files.delete(one.toPath())
        cache.owners(setOf(otherPath))
        reads.clear()
        manifest("first", appPath)
        assertEquals(mapOf(appPath to "first", otherPath to "second"), cache.owners(setOf(appPath, otherPath)))
        assertEquals(setOf("first-1.0-1", "second-1.0-1"), reads.map { it.first }.toSet())
    }

    @Test
    fun changedManifestDuringPartialLookupIsRereadForAllRequestedPaths() {
        val file = manifest("first", appPath)
        var version = 1L
        var mutate = false
        val reads = ArrayList<Set<String>>()
        val cache = PackageOwnerCache(
            localDb,
            stamp = { fakeStamp.copy(changedSeconds = version) },
            read = { source, paths ->
                reads.add(paths)
                val before = read(source, paths)
                if (mutate) {
                    mutate = false
                    file.writeText("%FILES%\n$otherPath\n")
                    version++
                }
                before
            },
        )
        assertEquals(mapOf(appPath to "first"), cache.owners(setOf(appPath)))
        mutate = true
        reads.clear()
        assertEquals(mapOf(otherPath to "first"), cache.owners(setOf(appPath, otherPath)))
        assertEquals(listOf(setOf(otherPath), setOf(appPath, otherPath)), reads)
    }

    @Test
    fun invalidationDuringScanIsNotConsumedByTheOlderScan() {
        val file = manifest("first", appPath)
        lateinit var cache: PackageOwnerCache
        var mutate = true
        cache = PackageOwnerCache(
            localDb,
            stamp = { fakeStamp },
            read = { source, paths ->
                read(source, paths).also {
                    if (mutate) {
                        mutate = false
                        file.writeText("%FILES%\n$otherPath\n")
                        cache.invalidate()
                    }
                }
            },
        )
        assertEquals(mapOf(appPath to "first"), cache.owners(setOf(appPath)))
        assertEquals(emptyMap<String, String>(), cache.owners(setOf(appPath)))
        cache.clear()
        manifest("first", appPath)
        assertEquals(mapOf(appPath to "first"), cache.owners(setOf(appPath)))
    }
}
