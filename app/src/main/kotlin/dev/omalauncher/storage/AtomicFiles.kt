package dev.omalauncher.storage

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

object AtomicFiles {
    fun write(
        file: File,
        bytes: ByteArray,
        executable: Boolean = false,
    ) = write(file, executable) { it.write(bytes) }

    fun write(
        file: File,
        executable: Boolean = false,
        producer: (OutputStream) -> Unit,
    ) {
        val dir = file.absoluteFile.parentFile
        dir.mkdirs()
        val temp = File.createTempFile(".${file.name}.", ".tmp", dir)
        try {
            FileOutputStream(temp).use(producer)
            publish(temp, file, executable)
        } catch (e: Throwable) {
            temp.delete()
            throw e
        }
    }

    fun publish(
        temp: File,
        file: File,
        executable: Boolean = false,
    ) {
        sync(temp, executable)
        val source = temp.toPath()
        val target = file.toPath()
        try {
            Files.move(source, target, ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(source, target, REPLACE_EXISTING)
        }
    }

    fun publishNew(temp: File, file: File) {
        sync(temp, executable = false)
        Files.createLink(file.toPath(), temp.toPath())
        Files.delete(temp.toPath())
    }

    private fun sync(
        temp: File,
        executable: Boolean,
    ) {
        FileChannel.open(temp.toPath(), WRITE).use { it.force(true) }
        if (executable) temp.setExecutable(true, false)
    }
}
