package dev.omalauncher.backup

import dev.omalauncher.storage.AtomicFiles
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

internal class GuestResult(
    val skipped: List<String>,
    val packages: Int,
    val foreign: Int,
)

internal object RestoreGuest {
    const val PROPOSALS = "restored-from-backup"
    private const val HOME = "guest/home"

    fun apply(
        staged: Staged,
        home: File,
        env: RestoreEnv,
    ): GuestResult {
        val skipped = ArrayList<String>()
        val base = File(staged.root, HOME)
        if (base.isDirectory) {
            Files.walk(base.toPath()).use { walk ->
                walk.sorted().forEach { path ->
                    val rel = path.toFile().relativeTo(base).invariantSeparatorsPath
                    if (rel.isNotEmpty()) place(path.toFile(), rel, home, staged, env, skipped)
                }
            }
        }
        val lists = File(staged.root, RestoreTargets.SYSTEM_LAYER)
        var packages = 0
        var foreign = 0
        for (list in listOf("pacman-native.txt", "pacman-foreign.txt")) {
            val source = File(lists, list)
            if (!source.isFile) continue
            val count = source.readLines().count { it.isNotBlank() }
            if (list == "pacman-native.txt") packages = count else foreign = count
            copy(source, File(home, "$PROPOSALS/$list"))
        }
        val etc = File(lists, "etc")
        if (etc.isDirectory) {
            Files.walk(etc.toPath()).use { walk ->
                walk.iterator().asSequence().filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.map { it.toFile() }.toList().forEach { file ->
                    val rel = file.relativeTo(etc).invariantSeparatorsPath
                    val dest = File(home, "$PROPOSALS/etc/$rel")
                    if (underLinks(home, dest)) skipped += "$PROPOSALS/etc/$rel: a link is in the way" else copy(file, dest)
                }
            }
        }
        return GuestResult(skipped, packages, foreign)
    }

    private fun place(
        source: File,
        rel: String,
        home: File,
        staged: Staged,
        env: RestoreEnv,
        skipped: MutableList<String>,
    ) {
        val dest = File(home, rel)
        if (underLinks(home, dest)) {
            skipped += "$rel: a link is in the way"
            return
        }
        if (env.isGuestManaged(dest)) {
            skipped += "$rel: the new install manages this file"
            return
        }
        val mode = staged.modes["$HOME/$rel"]
        val path = source.toPath()
        when {
            Files.isSymbolicLink(path) -> {
                val target = Files.readSymbolicLink(path)
                if (Files.isDirectory(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    skipped += "$rel: a folder is in the way of the link"
                    return
                }
                Files.deleteIfExists(dest.toPath())
                Files.createDirectories(dest.toPath().parent)
                Files.createSymbolicLink(dest.toPath(), target)
                return
            }
            Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) -> {
                if (Files.exists(dest.toPath(), LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    skipped += "$rel: a file is in the way of the folder"
                    return
                }
                dest.mkdirs()
            }
            else -> {
                if (Files.isDirectory(dest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    skipped += "$rel: a folder is in the way of the file"
                    return
                }
                copy(source, dest)
            }
        }
        mode?.let { env.chmod(dest, it) }
    }

    private fun copy(
        source: File,
        dest: File,
    ) {
        AtomicFiles.write(dest) { out -> source.inputStream().use { it.copyTo(out, BackupFormat.COPY_BYTES) } }
    }

    private fun underLinks(
        home: File,
        dest: File,
    ): Boolean {
        val root = home.toPath().toAbsolutePath().normalize()
        val target = dest.toPath().toAbsolutePath().normalize()
        if (!target.startsWith(root)) return true
        var at = target.parent
        while (at != null && at != root) {
            if (Files.isSymbolicLink(at)) return true
            at = at.parent
        }
        return false
    }
}
