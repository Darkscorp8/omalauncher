package dev.omalauncher.dbus

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DbusAuthException(
    message: String,
) : Exception(message)

interface DbusTransport {
    val input: InputStream
    val output: OutputStream

    fun close()
}

class LocalSocketDbusTransport(
    socketFile: File,
) : DbusTransport {
    private val socket =
        LocalSocket().apply {
            connect(LocalSocketAddress(socketFile.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
        }

    override val input: InputStream = BufferedInputStream(socket.inputStream)
    override val output: OutputStream = socket.outputStream

    override fun close() {
        runCatching { socket.close() }
    }
}

class DbusClient(
    private val transport: DbusTransport,
) {
    private val closed = AtomicBoolean(false)
    private val writeLock = Any()
    private val nextSerial = AtomicInteger(1)
    private val pendingReplies = ConcurrentHashMap<UInt, ReplySlot>()

    var uniqueName: String? = null
        private set

    private class ReplySlot {
        @Volatile
        var message: DbusMessage? = null
        val lock = Object()

        fun complete(msg: DbusMessage) {
            synchronized(lock) {
                message = msg
                lock.notifyAll()
            }
        }

        fun await(timeoutMs: Long): DbusMessage? {
            val deadline = System.currentTimeMillis() + timeoutMs
            synchronized(lock) {
                while (message == null) {
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) return null
                    lock.wait(left)
                }
                return message
            }
        }
    }

    fun authenticate(uid: Int = Process.myUid()) {
        val out = transport.output
        val inp = transport.input
        out.write(0)
        out.flush()

        val candidates = listOf(uid.toString(), "0").distinct()
        var authed = false
        for (candidate in candidates) {
            val hex = candidate.toByteArray(Charsets.US_ASCII).joinToString("") { "%02x".format(it) }
            out.write("AUTH EXTERNAL $hex\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            val line = readLineAscii(inp) ?: throw DbusAuthException("EOF during D-Bus auth")
            if (line.startsWith("OK ")) {
                authed = true
                break
            }
            if (!line.startsWith("REJECTED")) {
                throw DbusAuthException("Unexpected D-Bus auth response: $line")
            }
        }
        if (!authed) {
            throw DbusAuthException("D-Bus EXTERNAL authentication rejected")
        }
        out.write("BEGIN\r\n".toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    fun send(msg: DbusMessage): UInt {
        val serial = nextSerial.getAndIncrement().toUInt()
        val stamped = msg.copy(serial = serial)
        val encoded = DbusWriter.encode(stamped)
        synchronized(writeLock) {
            if (closed.get()) throw EOFException("D-Bus client closed")
            transport.output.write(encoded)
            transport.output.flush()
        }
        return serial
    }

    fun call(
        destination: String,
        path: String,
        interfaceName: String,
        member: String,
        signature: String = "",
        body: ByteArray = ByteArray(0),
        timeoutMs: Long = 5_000L,
    ): DbusMessage {
        val serial = nextSerial.getAndIncrement().toUInt()
        val slot = ReplySlot()
        pendingReplies[serial] = slot
        try {
            val msg =
                DbusMessage(
                    type = DbusType.METHOD_CALL,
                    serial = serial,
                    path = path,
                    interfaceName = interfaceName,
                    member = member,
                    destination = destination,
                    signature = signature,
                    body = body,
                )
            val encoded = DbusWriter.encode(msg)
            synchronized(writeLock) {
                if (closed.get()) throw EOFException("D-Bus client closed")
                transport.output.write(encoded)
                transport.output.flush()
            }
            return slot.await(timeoutMs) ?: throw DbusProtocolException("Timeout waiting for reply to $interfaceName.$member")
        } finally {
            pendingReplies.remove(serial)
        }
    }

    fun hello(): String {
        val reply =
            call(
                destination = DBUS_SERVICE,
                path = DBUS_PATH,
                interfaceName = DBUS_SERVICE,
                member = "Hello",
            )
        if (reply.type == DbusType.ERROR) {
            throw DbusProtocolException("Hello failed: ${reply.errorName}")
        }
        val name = DbusReader(reply.body).readString()
        uniqueName = name
        return name
    }

    fun requestName(
        name: String,
        flags: UInt = FLAG_ALLOW_REPLACEMENT,
    ): UInt {
        val body =
            DbusWriter().apply {
                writeString(name)
                writeUInt32(flags)
            }.toByteArray()
        val reply =
            call(
                destination = DBUS_SERVICE,
                path = DBUS_PATH,
                interfaceName = DBUS_SERVICE,
                member = "RequestName",
                signature = "su",
                body = body,
            )
        if (reply.type == DbusType.ERROR) {
            throw DbusProtocolException("RequestName failed: ${reply.errorName}")
        }
        return DbusReader(reply.body).readUInt32()
    }

    fun readLoop(onMessage: (DbusMessage) -> Unit) {
        while (!closed.get()) {
            val msg = DbusReader.decode(transport.input) ?: break
            val replyTo = msg.replySerial
            if ((msg.type == DbusType.METHOD_RETURN || msg.type == DbusType.ERROR) && replyTo != null) {
                val slot = pendingReplies.remove(replyTo)
                if (slot != null) {
                    slot.complete(msg)
                    continue
                }
            }
            onMessage(msg)
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        transport.close()
        pendingReplies.values.forEach {
            it.complete(DbusMessage(type = DbusType.ERROR, errorName = "org.freedesktop.DBus.Error.Disconnected"))
        }
        pendingReplies.clear()
    }

    private fun readLineAscii(input: InputStream): String? {
        val buf = ByteArray(512)
        var len = 0
        while (len < buf.size) {
            val b = input.read()
            if (b < 0) return if (len == 0) null else String(buf, 0, len, Charsets.US_ASCII)
            if (b == '\n'.code) {
                val end = if (len > 0 && buf[len - 1] == '\r'.code.toByte()) len - 1 else len
                return String(buf, 0, end, Charsets.US_ASCII)
            }
            buf[len++] = b.toByte()
        }
        throw DbusAuthException("Auth line too long")
    }

    companion object {
        const val DBUS_SERVICE = "org.freedesktop.DBus"
        const val DBUS_PATH = "/org/freedesktop/DBus"
        const val FLAG_ALLOW_REPLACEMENT: UInt = 1u
        const val REQUEST_NAME_REPLY_PRIMARY_OWNER: UInt = 1u
        const val REQUEST_NAME_REPLY_ALREADY_OWNER: UInt = 4u
    }
}
