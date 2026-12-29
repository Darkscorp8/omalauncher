package dev.omalauncher.graphics

import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream

internal data class ImageFileRevision(
    val device: Long,
    val inode: Long,
    val size: Long,
    val changedSeconds: Long,
    val changedNanos: Long,
    val modifiedSeconds: Long,
    val modifiedNanos: Long,
)

private fun StructStat.imageRevision(): ImageFileRevision? =
    if (OsConstants.S_ISREG(st_mode)) {
        ImageFileRevision(st_dev, st_ino, st_size, st_ctim.tv_sec, st_ctim.tv_nsec, st_mtim.tv_sec, st_mtim.tv_nsec)
    } else {
        null
    }

internal fun imageFileRevision(file: File): ImageFileRevision? =
    runCatching {
        if (!Os.access(file.path, OsConstants.R_OK)) return null
        Os.stat(file.path).imageRevision()
    }.getOrNull()

private fun imageOpenedRevision(fd: FileDescriptor): ImageFileRevision? =
    runCatching { Os.fstat(fd).imageRevision() }.getOrNull()

internal class ChangedImageSource : Exception("image source changed while reading")

internal class ImageFileSource(
    val file: File,
    val revision: ImageFileRevision,
    private val readPath: (File) -> ImageFileRevision? = ::imageFileRevision,
    private val readOpened: (FileDescriptor) -> ImageFileRevision? = ::imageOpenedRevision,
) {
    val identity = "file:${file.path.length}:${file.path}:${revision.device}:${revision.inode}:${revision.size}:${revision.changedSeconds}:${revision.changedNanos}:${revision.modifiedSeconds}:${revision.modifiedNanos}"

    fun current() = readPath(file) == revision

    fun opened(fd: FileDescriptor) = readOpened(fd) == revision

    fun <T : Any> read(
        discard: (T) -> Unit = {},
        changed: () -> T? = { null },
        load: (FileInputStream) -> T?,
    ): T? {
        if (!current()) return changed()
        return file.inputStream().use { input ->
            if (!opened(input.fd)) return changed()
            val value = load(input)
            if (opened(input.fd) && current()) value else {
                value?.let(discard)
                changed()
            }
        }
    }
}
