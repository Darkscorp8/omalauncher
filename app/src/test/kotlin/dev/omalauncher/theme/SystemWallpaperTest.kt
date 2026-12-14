package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SystemWallpaperTest {
    @get:Rule val folder = TemporaryFolder()

    private val both = setOf(SystemTarget.HOME, SystemTarget.LOCK)

    @Test fun nothingIsChosenUntilTheUserChoosesIt() {
        assertEquals(emptySet<SystemTarget>(), SystemWallpaper.readTargets(File(folder.root, SystemWallpaper.FILE)))
    }

    @Test fun theChosenTargetsComeBackInTheirOrder() {
        val file = File(folder.root, SystemWallpaper.FILE)
        SystemWallpaper.writeTargets(file, both)
        assertEquals(both.toList(), SystemWallpaper.readTargets(file).toList())
        SystemWallpaper.writeTargets(file, emptySet())
        assertEquals(emptySet<SystemTarget>(), SystemWallpaper.readTargets(file))
    }

    @Test fun aDamagedFileOrAnUnknownTargetChoosesNothing() {
        val file = folder.newFile(SystemWallpaper.FILE)
        file.writeText("{not json")
        assertEquals(emptySet<SystemTarget>(), SystemWallpaper.readTargets(file))
        file.writeText("""{"v":1,"data":["lock","tv"]}""")
        assertEquals(setOf(SystemTarget.LOCK), SystemWallpaper.readTargets(file))
    }

    @Test fun aLiveHomeWallpaperIsOnlyReplacedWhenTheUserJustConfirmed() {
        assertEquals(setOf(SystemTarget.LOCK), pushTargets(both, homeLive = true, replaceLive = false))
        assertEquals(both, pushTargets(both, homeLive = true, replaceLive = true))
        assertEquals(both, pushTargets(both, homeLive = false, replaceLive = false))
        assertTrue(pushTargets(emptySet(), homeLive = false, replaceLive = true).isEmpty())
    }
}
