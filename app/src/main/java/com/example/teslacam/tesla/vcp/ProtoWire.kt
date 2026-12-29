package com.example.teslacam.tesla.vcp

import java.io.ByteArrayOutputStream

/**
 * 테슬라 Vehicle Command Protocol(VCP)이 쓰는 프로토콜 버퍼의 최소 와이어 인코더/디코더.
 *
 * 외부 protobuf 런타임·코드 생성기 없이 JVM 단위 테스트와 Android(API 26+)에서 똑같이 동작하도록
 * 순수 Kotlin으로만 구현한다. 지원하는 와이어 타입은 varint(0), fixed64(1), length-delimited(2),
 * fixed32(5)뿐이며, 모르는 필드는 [ProtoReader.parse]가 그대로 읽어 건너뛴다(와이어 타입 3/4 그룹은
 * 테슬라 프로토콜에 쓰이지 않으므로 오류로 처리한다).
 */
class VcpProtocolException(message: String) : Exception(message)

class ProtoWriter {
    private val out = ByteArrayOutputStream()

    fun tag(fieldNumber: Int, wireType: Int) {
        require(fieldNumber > 0) { "fieldNumber must be positive" }
        varint(((fieldNumber shl 3) or (wireType and 0x07)).toLong())
    }

    fun varint(value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt() and 0xFF)
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt() and 0xFF)
            v = v ushr 7
        }
    }

    /** uint32/enum 필드(값 0도 그대로 기록 — oneof 멤버를 위해 필요). */
    fun uint32(field: Int, value: Int) {
        tag(field, WIRE_VARINT)
        varint(value.toLong() and 0xFFFFFFFFL)
    }

    fun enumValue(field: Int, value: Int) = uint32(field, value)

    fun bool(field: Int, value: Boolean) {
        tag(field, WIRE_VARINT)
        varint(if (value) 1L else 0L)
    }

    /** fixed32(리틀 엔디언 4바이트). */
    fun fixed32(field: Int, value: Int) {
        tag(field, WIRE_FIXED32)
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    /** fixed64(리틀 엔디언 8바이트). 테슬라 프로토콜에는 없지만 디코더의 건너뛰기 검증용. */
    fun fixed64(field: Int, value: Long) {
        tag(field, WIRE_FIXED64)
        for (i in 0 until 8) out.write(((value ushr (8 * i)) and 0xFFL).toInt())
    }

    /** bytes 필드(길이 + 원문). */
    fun bytes(field: Int, value: ByteArray) {
        tag(field, WIRE_LEN)
        varint(value.size.toLong())
        out.write(value)
    }

    /** 중첩 메시지 필드(와이어로는 bytes와 같다). */
    fun message(field: Int, encoded: ByteArray) = bytes(field, encoded)

    fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LEN = 2
        const val WIRE_FIXED32 = 5
    }
}

/** 디코딩한 필드 하나. [bytes]는 와이어 타입 2(길이 지정)와 1/5(고정 길이 원문)에서 채워진다. */
data class ProtoField(
    val number: Int,
    val wireType: Int,
    val varint: Long = 0L,
    val bytes: ByteArray? = null
)

class ProtoReader(
    private val data: ByteArray,
    private var pos: Int = 0,
    private val limit: Int = data.size
) {
    fun hasMore(): Boolean = pos < limit

    fun readField(): ProtoField {
        val key = readVarint()
        val number = (key ushr 3).toInt()
        val wireType = (key and 0x07).toInt()
        if (number <= 0) throw VcpProtocolException("invalid field number")
        return when (wireType) {
            ProtoWriter.WIRE_VARINT -> ProtoField(number, wireType, varint = readVarint())
            ProtoWriter.WIRE_FIXED64 -> ProtoField(number, wireType, bytes = readBytes(8))
            ProtoWriter.WIRE_LEN -> {
                val length = readVarint()
                if (length < 0 || length > (limit - pos).toLong()) throw VcpProtocolException("truncated length-delimited field")
                ProtoField(number, wireType, bytes = readBytes(length.toInt()))
            }
            ProtoWriter.WIRE_FIXED32 -> ProtoField(number, wireType, bytes = readBytes(4))
            else -> throw VcpProtocolException("unsupported wire type $wireType")
        }
    }

    fun readVarint(): Long {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            if (pos >= limit) throw VcpProtocolException("truncated varint")
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw VcpProtocolException("varint too long")
    }

    fun readBytes(count: Int): ByteArray {
        if (count < 0 || count > limit - pos) throw VcpProtocolException("truncated field")
        val out = data.copyOfRange(pos, pos + count)
        pos += count
        return out
    }

    companion object {
        fun parse(data: ByteArray): List<ProtoField> {
            val reader = ProtoReader(data)
            val fields = ArrayList<ProtoField>()
            while (reader.hasMore()) fields += reader.readField()
            return fields
        }

        fun firstVarint(fields: List<ProtoField>, number: Int): Long? =
            fields.firstOrNull { it.number == number && it.wireType == ProtoWriter.WIRE_VARINT }?.varint

        fun firstUint32(fields: List<ProtoField>, number: Int): Int? =
            firstVarint(fields, number)?.toInt()

        fun firstBytes(fields: List<ProtoField>, number: Int): ByteArray? =
            fields.firstOrNull { it.number == number && it.wireType == ProtoWriter.WIRE_LEN }?.bytes

        fun firstFixed32(fields: List<ProtoField>, number: Int): Long? =
            fields.firstOrNull { it.number == number && it.wireType == ProtoWriter.WIRE_FIXED32 }?.bytes
                ?.let { littleEndian32(it).toLong() and 0xFFFFFFFFL }

        fun littleEndian32(bytes: ByteArray): Int {
            require(bytes.size == 4) { "fixed32 must be 4 bytes" }
            return (bytes[0].toInt() and 0xFF) or
                ((bytes[1].toInt() and 0xFF) shl 8) or
                ((bytes[2].toInt() and 0xFF) shl 16) or
                ((bytes[3].toInt() and 0xFF) shl 24)
        }

        fun bigEndian32(value: Int): ByteArray = byteArrayOf(
            ((value ushr 24) and 0xFF).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            (value and 0xFF).toByte()
        )
    }
}
