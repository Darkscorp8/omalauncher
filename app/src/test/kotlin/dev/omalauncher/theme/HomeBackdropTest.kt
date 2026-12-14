package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeBackdropTest {
    @Test fun theLauncherPaintsItsColorUntilTheThemeImageIsDecoded() {
        assertEquals(HomeBackdrop.OWN_COLOR, chooseBackdrop(Style.BACKDROP_THEME, liveWallpaperActive = false, hasThemeImage = false))
    }

    @Test fun theLauncherDrawsTheThemeImageWhenItHasOne() {
        assertEquals(HomeBackdrop.OWN_IMAGE, chooseBackdrop(Style.BACKDROP_THEME, liveWallpaperActive = false, hasThemeImage = true))
    }

    @Test fun ourLiveWallpaperDrawsTheThemeItself() {
        assertEquals(HomeBackdrop.ANDROID, chooseBackdrop(Style.BACKDROP_THEME, liveWallpaperActive = true, hasThemeImage = false))
        assertEquals(HomeBackdrop.ANDROID, chooseBackdrop(Style.BACKDROP_THEME, liveWallpaperActive = true, hasThemeImage = true))
    }

    @Test fun androidModeLeavesWhateverWallpaperIsSetToAndroid() {
        for (live in listOf(false, true)) {
            for (hasImage in listOf(false, true)) {
                assertEquals(HomeBackdrop.ANDROID, chooseBackdrop(Style.BACKDROP_ANDROID, live, hasImage))
            }
        }
    }
}
