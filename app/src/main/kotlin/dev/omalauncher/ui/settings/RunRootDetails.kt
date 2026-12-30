package dev.omalauncher.ui.settings

internal inline fun <T> rootRunDetails(nodeId: String?, empty: () -> T, load: () -> T): T =
    if (nodeId == null) load() else empty()
