package dev.omalauncher.widgets

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal fun removeObsoletePreviews(
    sourceDir: File,
    previewDir: File,
    protected: Set<String>,
): Int {
    if (!Files.isDirectory(previewDir.toPath(), NOFOLLOW_LINKS)) return 0
    var removed = 0
    for (file in previewDir.listFiles().orEmpty()) {
        val name =
            when {
                file.name.endsWith(".owl.screen.png") -> file.name.removeSuffix(".screen.png")
                file.name.endsWith(".owl.later.png") -> file.name.removeSuffix(".later.png")
                file.name.endsWith(".owl.png") -> file.name.removeSuffix(".png")
                else -> continue
            }
        if (name in protected || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) continue
        if (Files.exists(File(sourceDir, name).toPath(), NOFOLLOW_LINKS)) continue
        if (file.delete()) removed++
    }
    return removed
}
