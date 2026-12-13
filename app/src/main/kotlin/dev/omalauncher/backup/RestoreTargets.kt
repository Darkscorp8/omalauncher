package dev.omalauncher.backup

import java.io.File

internal sealed interface Target {
    data class Launcher(
        val section: Section,
        val rel: String,
    ) : Target

    data class Prefs(
        val section: Section,
        val name: String,
    ) : Target

    data class Guest(
        val section: Section,
        val rel: String,
    ) : Target

    data class SystemLayer(
        val section: Section,
        val rel: String,
    ) : Target

    data class Refused(
        val omission: Omission?,
    ) : Target
}

internal object RestoreTargets {
    const val SYSTEM_LAYER = "guest/system-layer"
    const val ETC = "$SYSTEM_LAYER/etc"
    private const val GUEST_HOME = "guest/home"
    private const val LAUNCHER = "launcher/"
    private const val PREFS = "prefs/"

    fun classify(
        path: String,
        encrypted: Boolean,
    ): Target =
        when {
            path.startsWith(LAUNCHER) -> launcher(path.removePrefix(LAUNCHER), encrypted)
            path.startsWith(PREFS) -> prefs(path.removePrefix(PREFS), encrypted)
            path == GUEST_HOME || path.startsWith("$GUEST_HOME/") -> guest(path.removePrefix(GUEST_HOME).removePrefix("/"), encrypted)
            path.startsWith("$SYSTEM_LAYER/") -> systemLayer(path.removePrefix("$SYSTEM_LAYER/"))
            else -> Target.Refused(null)
        }

    fun allowed(
        kind: Kind,
        encrypted: Boolean,
    ): Boolean = kind == Kind.INCLUDE || (kind == Kind.SENSITIVE && encrypted)

    fun refusal(
        kind: Kind,
        encrypted: Boolean,
    ): Omission? =
        when {
            allowed(kind, encrypted) -> null
            kind == Kind.SENSITIVE -> Omission.PASSPHRASE
            kind == Kind.DEVICE_BOUND -> Omission.DEVICE_BOUND
            else -> Omission.REBUILT
        }

    fun owned(
        rel: String,
        encrypted: Boolean,
    ): Target.Launcher? {
        val section = BackupSections.owner(rel) ?: return null
        return if (refusal(section.kind, encrypted) == null) Target.Launcher(section, rel) else null
    }

    private fun launcher(
        rel: String,
        encrypted: Boolean,
    ): Target {
        val section = BackupSections.owner(rel) ?: return Target.Refused(null)
        return refusal(section.kind, encrypted)?.let { Target.Refused(it) } ?: Target.Launcher(section, rel)
    }

    private fun prefs(
        name: String,
        encrypted: Boolean,
    ): Target {
        val section = BackupSections.all.firstOrNull { it.paths.singleOrNull() == "prefs/$name" } ?: return Target.Refused(null)
        return refusal(section.kind, encrypted)?.let { Target.Refused(it) } ?: Target.Prefs(section, name)
    }

    private fun guest(
        rel: String,
        encrypted: Boolean,
    ): Target {
        val home = if (rel.isEmpty()) BackupSections.GUEST_HOME else "${BackupSections.GUEST_HOME}/$rel"
        val section = BackupSections.owner(home) ?: return Target.Refused(null)
        return refusal(section.kind, encrypted)?.let { Target.Refused(it) } ?: Target.Guest(section, rel)
    }

    private fun systemLayer(rel: String): Target {
        val section = BackupSections.byId(BackupSections.PACKAGES) ?: return Target.Refused(null)
        return when {
            rel == "pacman-native.txt" || rel == "pacman-foreign.txt" -> Target.SystemLayer(section, rel)
            rel.startsWith("etc/") -> Target.SystemLayer(section, rel)
            else -> Target.Refused(null)
        }
    }

    fun prefsFile(
        root: File,
        name: String,
    ) = File(root, "prefs/$name")
}
