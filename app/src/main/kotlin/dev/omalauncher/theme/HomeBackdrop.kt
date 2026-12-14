package dev.omalauncher.theme

enum class HomeBackdrop { OWN_COLOR, OWN_IMAGE, ANDROID }

fun chooseBackdrop(
    background: String,
    liveWallpaperActive: Boolean,
    hasThemeImage: Boolean,
): HomeBackdrop =
    when {
        background == Style.BACKDROP_ANDROID || liveWallpaperActive -> HomeBackdrop.ANDROID
        hasThemeImage -> HomeBackdrop.OWN_IMAGE
        else -> HomeBackdrop.OWN_COLOR
    }
