package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

internal class Staged(
    val root: File,
    val encrypted: Boolean,
    val modes: Map<String, Int>,
) {
    companion object {
        private const val FILE = "staged.json"
        private const val VERSION = 1

        fun write(
            root: File,
            encrypted: Boolean,
            modes: Map<String, Int>,
        ) {
            val json = JSONObject().put("encrypted", encrypted).put("modes", JSONObject(modes as Map<*, *>))
            Versioned.writeFile(File(root, FILE), VERSION, json)
        }

        fun read(root: File): Staged? {
            val json = Versioned.readFile(File(root, FILE), VERSION) ?: return null
            val modes = json.getJSONObject("modes")
            return Staged(root, json.getBoolean("encrypted"), modes.keys().asSequence().associateWith { modes.getInt(it) })
        }
    }
}

internal object RestoreStage {
    private const val MARGIN_BYTES = 64L shl 20

    fun stage(
        backup: BackupArchive,
        root: File,
        env: RestoreEnv,
    ): Staged {
        val targets = backup.members.associate { it.path to RestoreTargets.classify(it.path, backup.encrypted) }
        for (member in backup.members) {
            val target = targets.getValue(member.path)
            if (member.type == Member.Type.LINK && target is Target.Guest) requireGuestLink(member)
            else if (member.type == Member.Type.LINK && target !is Target.Refused) {
                throw BackupException(Reason.UNSAFE_ENTRY, "${member.path} is a link, and only the Linux home may hold links")
            }
        }
        val wanted = backup.members.filter { targets.getValue(it.path) !is Target.Refused }
        val bytes = wanted.filter { it.type == Member.Type.FILE }.sumOf { it.size }
        if (env.freeBytes() < bytes + MARGIN_BYTES) throw BackupException(Reason.LIMIT, "the phone needs ${bytes shr 20} MB free to restore this backup")
        root.mkdirs()
        val modes = HashMap<String, Int>()
        backup.read { member, input ->
            if (targets.getValue(member.path) is Target.Refused) return@read
            val dest = File(root, member.path)
            requireNoLinkAbove(root, dest)
            Files.createDirectories(dest.toPath().parent)
            when (member.type) {
                Member.Type.DIRECTORY -> dest.mkdirs()
                Member.Type.FILE -> {
                    dest.outputStream().use { input.copyTo(it, BackupFormat.COPY_BYTES) }
                    env.chmod(dest, member.mode)
                }
                Member.Type.LINK -> Files.createSymbolicLink(dest.toPath(), Paths.get(member.target))
            }
            modes[member.path] = member.mode
        }
        Staged.write(root, backup.encrypted, modes)
        return Staged(root, backup.encrypted, modes)
    }

    private fun requireGuestLink(member: Member) {
        val target = member.target.orEmpty()
        if (target.isEmpty() || target.length > MAX_LINK || target.any { it < ' ' }) {
            throw BackupException(Reason.UNSAFE_ENTRY, "${member.path} links to a path that cannot be a link target")
        }
    }

    private fun requireNoLinkAbove(
        root: File,
        dest: File,
    ) {
        val rootPath = root.toPath().toAbsolutePath().normalize()
        var at = dest.toPath().toAbsolutePath().normalize().parent
        if (dest.toPath().toAbsolutePath().normalize().startsWith(rootPath).not()) {
            throw BackupException(Reason.UNSAFE_ENTRY, "${dest.name} would be written outside the restore")
        }
        while (at != null && at != rootPath) {
            if (Files.isSymbolicLink(at)) throw BackupException(Reason.UNSAFE_ENTRY, "a link in the backup leads to ${dest.name}")
            at = at.parent
        }
    }

    private const val MAX_LINK = 4096
}
