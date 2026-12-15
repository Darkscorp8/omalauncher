package dev.omalauncher.dbus

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DbusProtocolException(
    message: String,
) : Exception(message)

object DbusType {
    const val METHOD_CALL: Byte = 1
    const val METHOD_RETURN: Byte = 2
    const val ERROR: Byte = 3
    const val SIGNAL: Byte = 4
}

object DbusField {
    const val PATH: Byte = 1
    const val INTERFACE: Byte = 2
    const val MEMBER: Byte = 3
    const val ERROR_NAME: Byte = 4
    const val REPLY_SERIAL: Byte = 5
    const val DESTINATION: Byte = 6
    const val SENDER: Byte = 7
    const val SIGNATURE: Byte = 8
}

data class DbusMessage(
    val type: Byte,
    val flags: Byte = 0,
    val serial: UInt = 1u,
    val path: String? = null,
    val interfaceName: String? = null,
    val member: String? = null,
    val errorName: String? = null,
    val replySerial: UInt? = null,
    val destination: String? = null,
    val sender: String? = null,
    val signature: String = "",
    val body: ByteArray = ByteArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DbusMessage) return false
        return type == other.type &&
            flags == other.flags &&
            serial == other.serial &&
            path == other.path &&
            interfaceName == other.interfaceName &&
            member == other.member &&
            errorName == other.errorName &&
            replySerial == other.replySerial &&
            destination == other.destination &&
            sender == other.sender &&
            signature == other.signature &&
            body.contentEquals(other.body)
    }

    override fun hashCode(): Int {
        var result = type.toInt()
        result = 31 * result + flags
        result = 31 * result + serial.hashCode()
        result = 31 * result + (path?.hashCode() ?: 0)
        result = 31 * result + (interfaceName?.hashCode() ?: 0)
        result = 31 * result + (member?.hashCode() ?: 0)
        result = 31 * result + (errorName?.hashCode() ?: 0)
        result = 31 * result + (replySerial?.hashCode() ?: 0)
        result = 31 * result + (destination?.hashCode() ?: 0)
        result = 31 * result + (sender?.hashCode() ?: 0)
        result = 31 * result + signature.hashCode()
        result = 31 * result + body.contentHashCode()
        return result
    }
}

data class DbusImageData(
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val hasAlpha: Boolean,
    val bitsPerSample: Int,
    val channels: Int,
    val data: ByteArray,
)

class DbusWriter {
    private val out = ByteArrayOutputStream()

    val size: Int get() = out.size()

    fun toByteArray(): ByteArray = out.toByteArray()

    fun align(boundary: Int) {
        val rem = out.size() % boundary
        if (rem != 0) {
            repeat(boundary - rem) { out.write(0) }
        }
    }

    fun writeByte(v: Byte) {
        out.write(v.toInt() and 0xFF)
    }

    fun writeBoolean(v: Boolean) {
        writeUInt32(if (v) 1u else 0u)
    }

    fun writeInt32(v: Int) {
        align(4)
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }

    fun writeUInt32(v: UInt) = writeInt32(v.toInt())

    fun writeDouble(v: Double) {
        align(8)
        val bits = java.lang.Double.doubleToRawLongBits(v)
        for (i in 0 until 8) out.write(((bits ushr (i * 8)) and 0xFF).toInt())
    }

    fun writeString(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeUInt32(bytes.size.toUInt())
        out.write(bytes)
        out.write(0)
    }

    fun writeObjectPath(p: String) = writeString(p)

    fun writeSignature(sig: String) {
        val bytes = sig.toByteArray(Charsets.US_ASCII)
        if (bytes.size > 255) throw DbusProtocolException("Signature too long")
        writeByte(bytes.size.toByte())
        out.write(bytes)
        out.write(0)
    }

    fun writeStruct(block: DbusWriter.() -> Unit) {
        align(8)
        block()
    }

    fun writeVariant(
        sig: String,
        block: DbusWriter.() -> Unit,
    ) {
        writeSignature(sig)
        block()
    }

    fun writeStringArray(items: List<String>) {
        writeArray(4) { items.forEach(::writeString) }
    }

    fun writeDict(block: DbusWriter.() -> Unit) {
        writeArray(8, block)
    }

    fun writeDictEntry(
        writeKey: DbusWriter.() -> Unit,
        writeVal: DbusWriter.() -> Unit,
    ) {
        writeStruct {
            writeKey()
            writeVal()
        }
    }

    fun writeStringVariantEntry(
        key: String,
        sig: String,
        writeVal: DbusWriter.() -> Unit,
    ) {
        writeDictEntry({ writeString(key) }, { writeVariant(sig, writeVal) })
    }

    fun writeArray(
        elementAlignment: Int,
        block: DbusWriter.() -> Unit,
    ) {
        align(4)
        val lenPos = out.size()
        writeUInt32(0u)
        align(elementAlignment)
        val start = out.size()
        block()
        val arrayBytes = out.size() - start
        val raw = out.toByteArray()
        raw[lenPos] = (arrayBytes and 0xFF).toByte()
        raw[lenPos + 1] = ((arrayBytes ushr 8) and 0xFF).toByte()
        raw[lenPos + 2] = ((arrayBytes ushr 16) and 0xFF).toByte()
        raw[lenPos + 3] = ((arrayBytes ushr 24) and 0xFF).toByte()
        out.reset()
        out.write(raw)
    }

    companion object {
        fun encode(msg: DbusMessage): ByteArray {
            val w = DbusWriter()
            w.writeByte('l'.code.toByte())
            w.writeByte(msg.type)
            w.writeByte(msg.flags)
            w.writeByte(1)
            w.writeUInt32(msg.body.size.toUInt())
            w.writeUInt32(msg.serial)
            w.writeArray(8) {
                fun field(
                    code: Byte,
                    sig: String,
                    writeVal: DbusWriter.() -> Unit,
                ) {
                    writeStruct {
                        writeByte(code)
                        writeVariant(sig, writeVal)
                    }
                }
                msg.path?.let { field(DbusField.PATH, "o") { writeObjectPath(it) } }
                msg.interfaceName?.let { field(DbusField.INTERFACE, "s") { writeString(it) } }
                msg.member?.let { field(DbusField.MEMBER, "s") { writeString(it) } }
                msg.errorName?.let { field(DbusField.ERROR_NAME, "s") { writeString(it) } }
                msg.replySerial?.let { field(DbusField.REPLY_SERIAL, "u") { writeUInt32(it) } }
                msg.destination?.let { field(DbusField.DESTINATION, "s") { writeString(it) } }
                msg.sender?.let { field(DbusField.SENDER, "s") { writeString(it) } }
                if (msg.signature.isNotEmpty()) {
                    field(DbusField.SIGNATURE, "g") { writeSignature(msg.signature) }
                }
            }
            w.align(8)
            val header = w.toByteArray()
            return header + msg.body
        }
    }
}

class DbusReader(
    private val bytes: ByteArray,
    private val littleEndian: Boolean = true,
    private val baseOffset: Int = 0,
) {
    var pos: Int = 0
        private set

    val remaining: Int get() = bytes.size - pos

    private fun ensure(count: Int) {
        if (count < 0 || pos + count > bytes.size) throw DbusProtocolException("Unexpected end of D-Bus data")
    }

    fun align(boundary: Int) {
        val absPos = baseOffset + pos
        val rem = absPos % boundary
        if (rem != 0) {
            val pad = boundary - rem
            ensure(pad)
            pos += pad
        }
    }

    fun readByte(): Byte {
        ensure(1)
        return bytes[pos++]
    }

    fun readBoolean(): Boolean = readUInt32() != 0u

    fun readInt16(): Short {
        align(2)
        ensure(2)
        val bb = ByteBuffer.wrap(bytes, pos, 2).order(order())
        pos += 2
        return bb.short
    }

    fun readUInt16(): UShort = readInt16().toUShort()

    fun readInt32(): Int {
        align(4)
        ensure(4)
        val bb = ByteBuffer.wrap(bytes, pos, 4).order(order())
        pos += 4
        return bb.int
    }

    fun readUInt32(): UInt = readInt32().toUInt()

    fun readInt64(): Long {
        align(8)
        ensure(8)
        val bb = ByteBuffer.wrap(bytes, pos, 8).order(order())
        pos += 8
        return bb.long
    }

    fun readUInt64(): ULong = readInt64().toULong()

    fun readDouble(): Double = Double.fromBits(readInt64())

    fun readString(): String {
        val len = readUInt32().toInt()
        if (len < 0 || len > MAX_ARRAY_BYTES) throw DbusProtocolException("String too large: $len")
        ensure(len + 1)
        val s = String(bytes, pos, len, Charsets.UTF_8)
        pos += len
        if (bytes[pos++] != 0.toByte()) throw DbusProtocolException("Missing NUL terminator")
        return s
    }

    fun readObjectPath(): String = readString()

    fun readSignature(): String {
        val len = readByte().toInt() and 0xFF
        ensure(len + 1)
        val s = String(bytes, pos, len, Charsets.US_ASCII)
        pos += len
        if (bytes[pos++] != 0.toByte()) throw DbusProtocolException("Missing NUL terminator on signature")
        return s
    }

    fun readByteArray(): ByteArray {
        val len = readUInt32().toInt()
        if (len < 0 || len > MAX_ARRAY_BYTES) throw DbusProtocolException("Byte array too large: $len")
        ensure(len)
        val out = bytes.copyOfRange(pos, pos + len)
        pos += len
        return out
    }

    fun readStringArray(): List<String> {
        val len = readUInt32().toInt()
        if (len < 0 || len > MAX_ARRAY_BYTES) throw DbusProtocolException("Array too large: $len")
        align(4)
        ensure(len)
        val end = pos + len
        val out = ArrayList<String>()
        while (pos < end) {
            out += readString()
        }
        if (pos != end) throw DbusProtocolException("Array length mismatch")
        return out
    }

    fun readHintsDict(): Map<String, Any?> {
        val len = readUInt32().toInt()
        if (len < 0 || len > MAX_ARRAY_BYTES) throw DbusProtocolException("Dict too large: $len")
        align(8)
        ensure(len)
        val end = pos + len
        val out = LinkedHashMap<String, Any?>()
        while (pos < end) {
            align(8)
            val key = readString()
            val sig = readSignature()
            val value = readValue(sig, depth = 1)
            out[key] = value
        }
        if (pos != end) throw DbusProtocolException("Dict length mismatch")
        return out
    }

    fun readValue(
        sig: String,
        depth: Int = 0,
    ): Any? {
        if (depth > MAX_NESTING) throw DbusProtocolException("Nesting depth exceeded")
        if (sig.isEmpty()) return null
        val (value, consumed) = readSingle(sig, 0, depth)
        if (consumed != sig.length) throw DbusProtocolException("Unexpected trailing signature: $sig")
        return value
    }

    private fun readSingle(
        sig: String,
        idx: Int,
        depth: Int,
    ): Pair<Any?, Int> {
        if (depth > MAX_NESTING) throw DbusProtocolException("Nesting depth exceeded")
        if (idx >= sig.length) throw DbusProtocolException("Empty signature")
        return when (val c = sig[idx]) {
            'y' -> readByte() to (idx + 1)
            'b' -> readBoolean() to (idx + 1)
            'n' -> readInt16() to (idx + 1)
            'q' -> readUInt16() to (idx + 1)
            'i' -> readInt32() to (idx + 1)
            'u' -> readUInt32() to (idx + 1)
            'x' -> readInt64() to (idx + 1)
            't' -> readUInt64() to (idx + 1)
            'd' -> readDouble() to (idx + 1)
            's' -> readString() to (idx + 1)
            'o' -> readObjectPath() to (idx + 1)
            'g' -> readSignature() to (idx + 1)
            'v' -> {
                val innerSig = readSignature()
                readValue(innerSig, depth + 1) to (idx + 1)
            }
            'a' -> {
                val elemStart = idx + 1
                val elemEnd = nextTypeEnd(sig, elemStart)
                val elemSig = sig.substring(elemStart, elemEnd)
                val byteLen = readUInt32().toInt()
                if (byteLen < 0 || byteLen > MAX_ARRAY_BYTES) throw DbusProtocolException("Array too large: $byteLen")
                align(alignmentOf(elemSig))
                ensure(byteLen)
                if (elemSig == "y") {
                    val arr = bytes.copyOfRange(pos, pos + byteLen)
                    pos += byteLen
                    arr to elemEnd
                } else {
                    val end = pos + byteLen
                    val list = ArrayList<Any?>()
                    while (pos < end) {
                        val (item, _) = readSingle(elemSig, 0, depth + 1)
                        list += item
                    }
                    if (pos != end) throw DbusProtocolException("Array length mismatch")
                    list to elemEnd
                }
            }
            '(' -> {
                val endIdx = nextTypeEnd(sig, idx)
                val inner = sig.substring(idx + 1, endIdx - 1)
                align(8)
                val items = ArrayList<Any?>()
                var cur = 0
                while (cur < inner.length) {
                    val (item, next) = readSingle(inner, cur, depth + 1)
                    items += item
                    cur = next
                }
                if (inner == "iiibiiay" && items.size == 7) {
                    DbusImageData(
                        width = items[0] as Int,
                        height = items[1] as Int,
                        rowStride = items[2] as Int,
                        hasAlpha = items[3] as Boolean,
                        bitsPerSample = items[4] as Int,
                        channels = items[5] as Int,
                        data = items[6] as ByteArray,
                    ) to endIdx
                } else {
                    items to endIdx
                }
            }
            '{' -> {
                val endIdx = nextTypeEnd(sig, idx)
                val inner = sig.substring(idx + 1, endIdx - 1)
                align(8)
                var cur = 0
                val (k, next) = readSingle(inner, cur, depth + 1)
                cur = next
                val (v, _) = readSingle(inner, cur, depth + 1)
                (k to v) to endIdx
            }
            else -> throw DbusProtocolException("Unsupported D-Bus type '$c'")
        }
    }

    private fun order(): ByteOrder = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN

    companion object {
        const val MAX_MESSAGE_SIZE = 2 * 1024 * 1024
        const val MAX_ARRAY_BYTES = 1024 * 1024
        const val MAX_NESTING = 16

        fun decode(input: InputStream): DbusMessage? {
            val fixed = ByteArray(16)
            val first = input.read()
            if (first < 0) return null
            fixed[0] = first.toByte()
            readFully(input, fixed, 1, 15)
            val littleEndian =
                when (fixed[0].toInt().toChar()) {
                    'l' -> true
                    'B' -> false
                    else -> throw DbusProtocolException("Invalid D-Bus endianness: ${fixed[0]}")
                }
            val type = fixed[1]
            val flags = fixed[2]
            val version = fixed[3].toInt() and 0xFF
            if (version != 1) throw DbusProtocolException("Unsupported D-Bus protocol version: $version")
            val order = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val bb = ByteBuffer.wrap(fixed, 4, 12).order(order)
            val bodyLen = bb.int.toUInt()
            val serial = bb.int.toUInt()
            val fieldsLen = bb.int.toUInt()
            if (fieldsLen > MAX_ARRAY_BYTES.toUInt() || bodyLen > MAX_MESSAGE_SIZE.toUInt()) {
                throw DbusProtocolException("Message exceeds bounds: fields=$fieldsLen body=$bodyLen")
            }
            val paddedFieldsLen = ((fieldsLen.toInt() + 7) / 8) * 8
            val totalLen = 16L + paddedFieldsLen.toLong() + bodyLen.toLong()
            if (totalLen > MAX_MESSAGE_SIZE.toLong()) {
                throw DbusProtocolException("Total message exceeds bounds: $totalLen")
            }
            val rest = ByteArray(paddedFieldsLen)
            readFully(input, rest, 0, paddedFieldsLen)
            val body = ByteArray(bodyLen.toInt())
            readFully(input, body, 0, body.size)

            val fieldReader = DbusReader(rest, littleEndian, baseOffset = 16)
            var path: String? = null
            var interfaceName: String? = null
            var member: String? = null
            var errorName: String? = null
            var replySerial: UInt? = null
            var destination: String? = null
            var sender: String? = null
            var signature = ""
            while (fieldReader.pos < fieldsLen.toInt()) {
                fieldReader.align(8)
                val code = fieldReader.readByte()
                val sig = fieldReader.readSignature()
                val value = fieldReader.readValue(sig, depth = 1)
                when (code) {
                    DbusField.PATH -> path = value as? String
                    DbusField.INTERFACE -> interfaceName = value as? String
                    DbusField.MEMBER -> member = value as? String
                    DbusField.ERROR_NAME -> errorName = value as? String
                    DbusField.REPLY_SERIAL -> replySerial = value as? UInt
                    DbusField.DESTINATION -> destination = value as? String
                    DbusField.SENDER -> sender = value as? String
                    DbusField.SIGNATURE -> signature = (value as? String).orEmpty()
                }
            }
            return DbusMessage(
                type = type,
                flags = flags,
                serial = serial,
                path = path,
                interfaceName = interfaceName,
                member = member,
                errorName = errorName,
                replySerial = replySerial,
                destination = destination,
                sender = sender,
                signature = signature,
                body = body,
            )
        }

        private fun readFully(
            input: InputStream,
            buf: ByteArray,
            offset: Int,
            length: Int,
        ) {
            var read = 0
            while (read < length) {
                val n = input.read(buf, offset + read, length - read)
                if (n < 0) throw EOFException("Unexpected EOF in D-Bus stream")
                read += n
            }
        }

        private fun alignmentOf(sig: String): Int =
            when (sig.firstOrNull()) {
                'y', 'g' -> 1
                'n', 'q' -> 2
                'b', 'i', 'u', 's', 'o', 'a' -> 4
                'x', 't', 'd', '(', '{' -> 8
                'v' -> 1
                else -> throw DbusProtocolException("Invalid signature: $sig")
            }

        private fun nextTypeEnd(
            sig: String,
            start: Int,
        ): Int {
            if (start >= sig.length) throw DbusProtocolException("Truncated signature: $sig")
            return when (sig[start]) {
                'a' -> nextTypeEnd(sig, start + 1)
                '(' -> {
                    var i = start + 1
                    var depth = 1
                    while (i < sig.length && depth > 0) {
                        when (sig[i]) {
                            '(' -> depth++
                            ')' -> depth--
                        }
                        i++
                    }
                    if (depth != 0) throw DbusProtocolException("Unclosed struct in signature: $sig")
                    i
                }
                '{' -> {
                    var i = start + 1
                    var depth = 1
                    while (i < sig.length && depth > 0) {
                        when (sig[i]) {
                            '{' -> depth++
                            '}' -> depth--
                        }
                        i++
                    }
                    if (depth != 0) throw DbusProtocolException("Unclosed dict in signature: $sig")
                    i
                }
                else -> start + 1
            }
        }
    }
}
