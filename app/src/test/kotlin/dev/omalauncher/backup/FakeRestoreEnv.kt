package dev.omalauncher.backup

import java.io.File
import java.io.IOException

class FakeRestoreEnv(
    override val filesDir: File,
) : RestoreEnv {
    val stores = HashMap<String, HashMap<String, Any?>>()
    var home: File? = null
    val managed = HashSet<File>()
    val packages = HashSet<String>()
    var space = Long.MAX_VALUE
    var failAt: String? = null
    var failWith: Throwable = IOException("disk gone")
    val recoveryCopies = ArrayList<String>()
    var recoveryFailure: Throwable? = null

    override fun prefs(name: String): RestorePrefs {
        val map = stores.getOrPut(name) { HashMap() }
        return object : RestorePrefs {
            override fun all(): Map<String, Any?> = HashMap(map)

            override fun replace(
                gone: Set<String>,
                put: Map<String, Any?>,
            ) {
                gone.forEach(map::remove)
                map.putAll(put)
            }
        }
    }

    override fun linuxHome() = home

    override fun isGuestManaged(file: File) = file in managed

    override fun isInstalled(packageName: String) = packageName in packages

    override fun chmod(
        file: File,
        mode: Int,
    ) {
        if (!file.exists()) throw NoSuchFileException(file)
    }

    override fun freeBytes() = space

    override fun keepRecoveryCopy(reason: String) {
        recoveryFailure?.let { throw it }
        recoveryCopies += reason
    }

    override fun checkpoint(stage: String) {
        if (stage == failAt) throw failWith
    }
}
