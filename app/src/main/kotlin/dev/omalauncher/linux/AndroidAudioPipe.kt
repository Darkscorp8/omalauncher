package dev.omalauncher.linux

import android.os.FileObserver
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.*
import android.system.StructPollfd
import android.util.Log
import dev.omalauncher.storage.DirectoryWatcher
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InterruptedIOException

internal class AndroidAudioPipe(
    private val fifo: File,
    private val events: AudioPipeEvents,
) : AudioPipeSession {
    private val wakeRead = FileDescriptor()
    private val wakeWrite = FileDescriptor()
    private val signalByte = ByteArray(1)
    private val drainBuffer = ByteArray(16)
    private val wakePoll = StructPollfd().apply {
        fd = wakeRead
        this.events = POLLIN.toShort()
    }
    private val dataPoll = StructPollfd().apply { this.events = POLLIN.toShort() }
    private val wakeOnly = arrayOf(wakePoll)
    private val both = arrayOf(wakePoll, dataPoll)
    private var watch: DirectoryWatcher.Watch? = null

    init {
        try {
            Os.socketpair(AF_UNIX, SOCK_DGRAM or SOCK_NONBLOCK or SOCK_CLOEXEC, 0, wakeRead, wakeWrite)
        } catch (failure: Exception) {
            closeFd(wakeRead)
            closeFd(wakeWrite)
            throw failure
        }
    }

    override fun signal() {
        repeat(3) {
            try {
                if (Os.write(wakeWrite, signalByte, 0, 1) != 1) Log.w("audio", "audio wake not written")
                return
            } catch (failure: ErrnoException) {
                if (failure.errno == EAGAIN) return
                if (failure.errno != EINTR) {
                    Log.w("audio", "audio wake failed", failure)
                    return
                }
            } catch (failure: Exception) {
                Log.w("audio", "audio wake failed", failure)
                return
            }
        }
        Log.w("audio", "audio wake interrupted")
    }

    override fun drainSignals() {
        repeat(256) {
            try {
                if (Os.read(wakeRead, drainBuffer, 0, drainBuffer.size) <= 0) return
            } catch (failure: ErrnoException) {
                if (failure.errno == EAGAIN || failure.errno == EINTR) return
                throw failure
            }
        }
    }

    override fun openSource(): AudioPipeSource? {
        ensureWatch()
        val fd =
            try {
                Os.open(fifo.path, O_RDONLY or O_NONBLOCK or O_CLOEXEC or O_NOFOLLOW, 0)
            } catch (failure: ErrnoException) {
                if (failure.errno == ENOENT) return null
                throw failure
            }
        try {
            val source = Source(fd, fifo)
            if (source.matchesPath()) return source
        } catch (failure: Exception) {
            closeFd(fd)
            throw failure
        }
        closeFd(fd)
        return null
    }

    override fun poll(source: AudioPipeSource?, timeoutMs: Int): AudioPipeReady {
        dataPoll.fd = (source as Source?)?.fd
        wakePoll.revents = 0
        dataPoll.revents = 0
        try {
            Os.poll(if (source == null) wakeOnly else both, timeoutMs)
        } catch (failure: ErrnoException) {
            if (failure.errno != EINTR) throw failure
            return AudioPipeReady()
        }
        val wakeFlags = wakePoll.revents.toInt()
        if (wakeFlags and (POLLERR or POLLHUP or POLLNVAL) != 0) throw IOException("audio wake channel closed")
        val dataFlags = dataPoll.revents.toInt()
        return AudioPipeReady(
            wake = wakeFlags and POLLIN != 0,
            data = dataFlags and POLLIN != 0,
            terminal = dataFlags and (POLLERR or POLLHUP or POLLNVAL) != 0,
        )
    }

    private fun ensureWatch() {
        val parent = fifo.parentFile ?: return
        try {
            if (watch?.covers(parent) == true) return
            watch?.close()
            watch = null
            if (!parent.isDirectory) return
            watch = DirectoryWatcher.shared.watch(
                parent,
                FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or
                    FileObserver.DELETE_SELF or FileObserver.MOVE_SELF,
            ) { event, name ->
                if (name == fifo.name || event and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF) != 0) events.signal()
            }
        } catch (failure: Exception) {
            Log.w("audio", "audio directory watch failed", failure)
        }
    }

    override fun close() {
        try {
            watch?.close()
        } finally {
            closeFd(wakeRead)
            closeFd(wakeWrite)
        }
    }

    private class Source(val fd: FileDescriptor, private val path: File) : AudioPipeSource {
        private val identity = Os.fstat(fd).also {
            if (!S_ISFIFO(it.st_mode)) throw IOException("audio pipe is not a FIFO")
        }

        override fun matchesPath(): Boolean {
            val current =
                try {
                    Os.lstat(path.path)
                } catch (failure: ErrnoException) {
                    if (failure.errno == ENOENT) return false
                    throw failure
                }
            return S_ISFIFO(current.st_mode) && current.st_dev == identity.st_dev && current.st_ino == identity.st_ino
        }

        override fun read(buffer: ByteArray, offset: Int, count: Int): Int =
            try {
                Os.read(fd, buffer, offset, count)
            } catch (failure: ErrnoException) {
                when (failure.errno) {
                    EAGAIN -> PIPE_READ_AGAIN
                    EINTR -> PIPE_READ_INTERRUPTED
                    else -> throw failure
                }
            } catch (failure: InterruptedIOException) {
                when (failure.bytesTransferred) {
                    0 -> PIPE_READ_INTERRUPTED
                    in 1..count -> failure.bytesTransferred
                    else -> throw failure
                }
            }

        override fun close() = closeFd(fd)
    }

    companion object {
        private fun closeFd(fd: FileDescriptor) {
            if (fd.valid()) {
                try {
                    Os.close(fd)
                } catch (failure: ErrnoException) {
                    Log.w("audio", "audio descriptor close failed", failure)
                }
            }
        }
    }
}
