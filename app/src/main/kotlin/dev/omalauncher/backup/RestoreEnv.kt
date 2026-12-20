package dev.omalauncher.backup

import java.io.File

interface RestoreEnv {
    val filesDir: File

    fun prefs(name: String): RestorePrefs

    fun linuxHome(): File?

    fun isGuestManaged(file: File): Boolean

    fun isInstalled(packageName: String): Boolean

    fun chmod(
        file: File,
        mode: Int,
    )

    fun freeBytes(): Long

    fun keepRecoveryCopy(reason: String)

    fun checkpoint(stage: String) {}
}

interface RestorePrefs {
    fun all(): Map<String, Any?>

    fun replace(
        gone: Set<String>,
        put: Map<String, Any?>,
    )
}
