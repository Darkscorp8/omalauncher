package dev.omalauncher.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class WebSocketSmallMessageTest {
    private fun frame(opcode: Int, bytes: ByteArray, fin: Boolean = true): ByteArray =
        ByteArrayOutputStream().apply {
            write((if (fin) 128 else 0) or opcode)
            when {
                bytes.size < 126 -> write(bytes.size)
                bytes.size <= 65535 -> {
                    write(126)
                    write(bytes.size ushr 8)
                    write(bytes.size and 255)
                }
                else -> {
                    write(127)
                    for (i in 7 downTo 0) write((bytes.size.toLong() ushr (8 * i)).toInt() and 255)
                }
            }
            write(bytes)
        }.toByteArray()

    private fun transcript(vararg frames: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        for (f in frames) write(f)
        write(frame(8, byteArrayOf(3, 232.toByte())))
    }.toByteArray()

    private fun inMemory(bytes: ByteArray, maxRead: Int, maxMessage: Int = WebSocket.MAX_MESSAGE): WebSocket {
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, minOf(maxRead, len))
        }
        val constructor = WebSocket::class.java.getDeclaredConstructor(
            Socket::class.java, InputStream::class.java, OutputStream::class.java, Int::class.javaPrimitiveType!!,
        ).apply { isAccessible = true }
        return constructor.newInstance(Socket(), input, ByteArrayOutputStream(), maxMessage)
    }

    @Test fun completeAndPartialReadsReturnExactOrderedUtf8AndFreshBinaryArrays() {
        val texts = listOf("", "ticker", "Цена: 123 🐈 Café 東京", "a".repeat(125), "b".repeat(126), "c".repeat(16384), "d".repeat(16385))
        val binaries = listOf(ByteArray(0), ByteArray(1) { 123 }, ByteArray(126) { it.toByte() }, ByteArray(16384) { it.toByte() }, ByteArray(16385) { it.toByte() })
        val frames = ArrayList<ByteArray>()
        for (i in 0 until maxOf(texts.size, binaries.size)) {
            if (i < texts.size) frames += frame(1, texts[i].toByteArray(Charsets.UTF_8))
            if (i < binaries.size) frames += frame(2, binaries[i])
        }
        val wire = transcript(*frames.toTypedArray())
        for (maxRead in listOf(1, 7, 127, 32768)) {
            val resultText = ArrayList<String>()
            val resultBinary = ArrayList<ByteArray>()
            val ordered = ArrayList<String>()
            val socket = inMemory(wire, maxRead)
            val close = socket.listen({ ordered += "t${resultText.size}"; resultText += it }, { ordered += "b${resultBinary.size}"; resultBinary += it })
            assertEquals(1000, close.code)
            assertFalse(socket.isOpen)
            assertEquals(texts, resultText)
            assertEquals(binaries.size, resultBinary.size)
            for (i in binaries.indices) assertArrayEquals(binaries[i], resultBinary[i])
            for (i in 1 until resultBinary.size) assertNotSame(resultBinary[i - 1], resultBinary[i])
            assertEquals(buildList {
                for (i in 0 until maxOf(texts.size, binaries.size)) {
                    if (i < texts.size) add("t$i")
                    if (i < binaries.size) add("b$i")
                }
            }, ordered)
        }
    }

    @Test fun fragmentControlAndFollowingSmallMessagesMaintainOrder() {
        val mixedText = "left 🐈 right".toByteArray(Charsets.UTF_8)
        val binary = ByteArray(1024) { it.toByte() }
        val wire = transcript(
            frame(1, "first".toByteArray()),
            frame(1, mixedText.copyOfRange(0, 7), fin = false),
            frame(9, byteArrayOf(7)),
            frame(0, mixedText.copyOfRange(7, mixedText.size)),
            frame(2, binary.copyOfRange(0, 513), fin = false),
            frame(10, byteArrayOf(9)),
            frame(0, binary.copyOfRange(513, binary.size)),
            frame(1, "last".toByteArray()),
        )
        for (cap in listOf(1, 13, 32768)) {
            val text = ArrayList<String>()
            val binaries = ArrayList<ByteArray>()
            val order = ArrayList<String>()
            val close = inMemory(wire, cap).listen({ text += it; order += "t" }, { binaries += it; order += "b" })
            assertEquals(1000, close.code)
            assertEquals(listOf("first", "left 🐈 right", "last"), text)
            assertEquals(listOf("t", "t", "b", "t"), order)
            assertArrayEquals(binary, binaries.single())
        }
    }

    @Test fun smallPayloadLimitAndUtf8ValidationStillMatchProtocolErrors() {
        val max = 16
        val exact = inMemory(transcript(frame(1, "x".repeat(max).toByteArray())), 2, max)
        val list = ArrayList<String>()
        assertEquals(1000, exact.listen({ list += it }).code)
        assertEquals(listOf("x".repeat(max)), list)
        fun expect(code: Int, frames: Array<ByteArray>, maxRead: Int, maxMessage: Int = WebSocket.MAX_MESSAGE) {
            val s = inMemory(transcript(*frames), maxRead, maxMessage)
            val failure = runCatching { s.listen({ error("invalid payload must not reach the callback") }, { error("invalid payload must not reach the callback") }) }.exceptionOrNull()
            assertTrue("$failure", failure is WebSocket.ProtocolException)
            assertEquals(code, (failure as WebSocket.ProtocolException).code)
            assertFalse(s.isOpen)
        }
        for (read in listOf(1, 32768)) {
            expect(1009, arrayOf(frame(1, "x".repeat(max + 1).toByteArray())), read, max)
            expect(1007, arrayOf(frame(1, byteArrayOf(0xc3.toByte()))), read)
            expect(1007, arrayOf(frame(1, byteArrayOf(0xc3.toByte(), 0x28))), read)
            expect(1009, arrayOf(frame(2, ByteArray(max), false), frame(0, ByteArray(1))), read, max)
        }
    }

    @Test fun actualLoopbackConnectionReceivesMultipleMessagesWithoutUsingRemoteNetwork() {
        val local = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, local).use { server ->
            server.soTimeout = 5_000
            val failure = AtomicReference<Throwable?>()
            val wire = transcript(*List(20) {
                frame(1, "{\"type\":\"ticker\",\"price\":\"${100 + it}.00\"}".toByteArray(Charsets.UTF_8))
            }.toTypedArray())
            val serve = thread(isDaemon = true) {
                try {
                    server.accept().use { peer ->
                        peer.soTimeout = 5_000
                        val input = peer.getInputStream().bufferedReader(Charsets.US_ASCII)
                        var key: String? = null
                        while (true) {
                            val line = input.readLine() ?: error("handshake ended")
                            if (line.isEmpty()) break
                            if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) key = line.substringAfter(':').trim()
                        }
                        val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((checkNotNull(key) + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)))
                        val output = peer.getOutputStream()
                        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        output.write(wire)
                        output.flush()
                        peer.shutdownOutput()
                    }
                } catch (e: Throwable) { failure.set(e) }
            }
            val client = WebSocket.connect("ws://127.0.0.1:${server.localPort}/ticker", connectTimeout = 5_000)
            val values = ArrayList<String>()
            assertEquals(1000, client.listen({ values += it }).code)
            serve.join(5_000)
            assertFalse(serve.isAlive)
            assertNull(failure.get())
            assertEquals(List(20) { "{\"type\":\"ticker\",\"price\":\"${100 + it}.00\"}" }, values)
        }
    }
}
