package com.example.teslacam.tesla.vcp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtoWireTest {

    @Test
    fun `varint length-delimited fixed32 and bool fields round trip`() {
        val writer = ProtoWriter()
        writer.uint32(1, 150)
        writer.uint32(2, 0)
        writer.bytes(3, byteArrayOf(1, 2, 3))
        writer.string(4, "테슬라")
        writer.fixed32(5, 0x0A0B0C0D)
        writer.bool(6, true)

        val fields = ProtoReader.parse(writer.toByteArray())
        assertEquals(150L, ProtoReader.firstVarint(fields, 1))
        assertEquals(0, ProtoReader.firstUint32(fields, 2))
        assertArrayEquals(byteArrayOf(1, 2, 3), ProtoReader.firstBytes(fields, 3))
        assertEquals("테슬라", String(ProtoReader.firstBytes(fields, 4)!!, Charsets.UTF_8))
        assertEquals(0x0A0B0C0DL, ProtoReader.firstFixed32(fields, 5))
        assertEquals(1L, ProtoReader.firstVarint(fields, 6))
    }

    @Test
    fun `uint32 keeps unsigned varint encoding for high bit values`() {
        val writer = ProtoWriter()
        writer.uint32(1, -1)
        writer.uint32(2, 0x80000000.toInt())

        val fields = ProtoReader.parse(writer.toByteArray())
        assertEquals(0xFFFFFFFFL, ProtoReader.firstVarint(fields, 1))
        assertEquals(-1, ProtoReader.firstUint32(fields, 1))
        assertEquals(0x80000000L, ProtoReader.firstVarint(fields, 2))
    }

    @Test
    fun `unknown fields of every supported wire type are skipped cleanly`() {
        val writer = ProtoWriter()
        writer.uint32(1, 7)
        writer.uint32(99, 123456789) // varint
        writer.fixed64(98, 0x1122334455667788L)
        writer.bytes(97, byteArrayOf(9, 8, 7, 6))
        writer.fixed32(96, 42)
        writer.bytes(1024, "after unknown".toByteArray(Charsets.UTF_8))
        writer.uint32(3, 11)

        val fields = ProtoReader.parse(writer.toByteArray())
        assertEquals(7, ProtoReader.firstUint32(fields, 1))
        assertEquals(42L, ProtoReader.firstFixed32(fields, 96))
        assertEquals("after unknown", String(ProtoReader.firstBytes(fields, 1024)!!, Charsets.UTF_8))
        assertEquals(11, ProtoReader.firstUint32(fields, 3))
        assertEquals(7, fields.size)
    }

    @Test
    fun `big-endian uint32 helper is stable`() {
        assertArrayEquals(byteArrayOf(0, 0, 0x0A, 0x64), ProtoReader.bigEndian32(2660))
        assertEquals(2660, ProtoReader.littleEndian32(byteArrayOf(0x64, 0x0A, 0, 0)))
    }

    @Test
    fun `nested message round trip`() {
        val inner = ProtoWriter().apply { bytes(1, byteArrayOf(4, 5)) }.toByteArray()
        val outer = ProtoWriter().apply { message(6, inner) }.toByteArray()
        val fields = ProtoReader.parse(outer)
        val nested = ProtoReader.parse(ProtoReader.firstBytes(fields, 6)!!)
        assertArrayEquals(byteArrayOf(4, 5), ProtoReader.firstBytes(nested, 1))
    }

    @Test
    fun `malformed input throws VcpProtocolException`() {
        var thrown = false
        try {
            ProtoReader.parse(byteArrayOf(0x0A, 0x05, 0x01)) // length 5 but only 1 byte follows
        } catch (e: VcpProtocolException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    @Test
    fun `missing fields read as null`() {
        val fields = ProtoReader.parse(ProtoWriter().apply { uint32(1, 5) }.toByteArray())
        assertEquals(null, ProtoReader.firstBytes(fields, 1))
        assertEquals(null, ProtoReader.firstUint32(fields, 2))
        assertEquals(null, ProtoReader.firstFixed32(fields, 3))
        assertFalse(fields.isEmpty())
    }
}
