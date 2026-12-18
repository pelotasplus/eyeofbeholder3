package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BytesTest {
    @Test fun `offset and id reject values that do not fit the data or an int`() {
        val data = ByteArray(8)
        data[0] = 9
        val b = Bytes(data, "test")
        assertEquals(
            "test: offset 9 at 0 is past the end (8)",
            assertFailsWith<ResFormatException> { b.offset(0) }.message,
        )
        assertEquals(9, b.id(0))
        assertEquals(
            "test: needs 4 bytes at 6, has 8",
            assertFailsWith<ResFormatException> { b.offset(6) }.message,
        )

        val huge = Bytes(byteArrayOf(0, 0, 0, 0x80.toByte()), "test")
        assertEquals(
            "test: resource id 2147483648 at 0 is out of range",
            assertFailsWith<ResFormatException> { huge.id(0) }.message,
        )
        assertEquals(
            "test: offset 2147483648 at 0 is past the end (4)",
            assertFailsWith<ResFormatException> { huge.offset(0) }.message,
        )

        val edge = Bytes(byteArrayOf(8, 0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F), "test")
        assertEquals(8, edge.offset(0))
        assertEquals(Int.MAX_VALUE, edge.id(4))
    }

    @Test fun `need accepts zero length and rejects negative length`() {
        val b = Bytes(byteArrayOf(1, 2), "test")
        b.need(0, 0)
        b.need(2, 0)
        assertEquals("test: needs -1 bytes at 0, has 2", assertFailsWith<ResFormatException> { b.need(0, -1) }.message)
        assertEquals("test: needs 0 bytes at -1, has 2", assertFailsWith<ResFormatException> { b.need(-1, 0) }.message)
        assertEquals("test: needs 0 bytes at 3, has 2", assertFailsWith<ResFormatException> { b.need(3, 0) }.message)
        assertEquals("test: needs 1 bytes at -1, has 2", assertFailsWith<ResFormatException> { b.need(-1, 1) }.message)
    }

    @Test fun `need rejects offsets and lengths that would overflow an int`() {
        val b = Bytes(byteArrayOf(1, 2), "test")
        assertEquals(
            "test: needs 1 bytes at 2147483647, has 2",
            assertFailsWith<ResFormatException> { b.need(Int.MAX_VALUE, 1) }.message,
        )
        assertEquals(
            "test: needs 2147483647 bytes at 2, has 2",
            assertFailsWith<ResFormatException> { b.need(2, Int.MAX_VALUE) }.message,
        )
    }

    @Test fun `u8 rejects reads outside the data`() {
        val b = Bytes(byteArrayOf(1, 2), "test")
        assertEquals(2, b.u8(1))
        assertEquals("test: needs 1 bytes at 2, has 2", assertFailsWith<ResFormatException> { b.u8(2) }.message)
        assertEquals("test: needs 1 bytes at -1, has 2", assertFailsWith<ResFormatException> { b.u8(-1) }.message)
    }

    @Test fun `empty data has an empty cString`() {
        val b = Bytes(ByteArray(0), "test")
        assertEquals("", b.cString(0, 0))
        assertEquals("test: needs 1 bytes at 0, has 0", assertFailsWith<ResFormatException> { b.cString(0, 1) }.message)
    }

    @Test fun `slice outside the data fails`() {
        assertEquals(
            "test: needs 1 bytes at -1, has 1",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1), "test").slice(-1, 1) }.message,
        )
        assertEquals(
            "test: needs 2 bytes at 0, has 1",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1), "test").slice(0, 2) }.message,
        )
        assertEquals(
            "test: needs -1 bytes at 0, has 1",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1), "test").slice(0, -1) }.message,
        )
    }

    @Test fun `slice returns a copy of the requested bytes`() {
        val source = byteArrayOf(1, 2, 3)
        val b = Bytes(source, "test")
        val sliced = b.slice(1, 2)
        assertEquals(listOf<Byte>(2, 3), sliced.toList())
        source[1] = 9
        assertEquals(listOf<Byte>(2, 3), sliced.toList())
    }

    @Test fun `slice of zero length is empty`() {
        assertEquals(0, Bytes(byteArrayOf(1), "test").slice(1, 0).size)
    }

    @Test fun `u16 rejects one-byte remainder`() {
        assertEquals(
            "test: needs 2 bytes at 0, has 1",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1), "test").u16(0) }.message,
        )
    }

    @Test fun `u16 with negative offset fails`() {
        assertEquals(
            "test: needs 2 bytes at -1, has 2",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1, 2), "test").u16(-1) }.message,
        )
    }

    @Test fun `u16 reads little-endian across an offset`() {
        assertEquals(0x0302, Bytes(byteArrayOf(1, 2, 3), "test").u16(1))
    }

    @Test fun `u32 with short data fails`() {
        val err = assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1, 2, 3), "test").u32(0) }
        assertEquals("test: needs 4 bytes at 0, has 3", err.message)
    }

    @Test fun `u32 with negative offset fails`() {
        assertEquals(
            "test: needs 4 bytes at -1, has 4",
            assertFailsWith<ResFormatException> { Bytes(byteArrayOf(1, 2, 3, 4), "test").u32(-1) }.message,
        )
    }

    @Test fun `u32 reads at offset zero`() {
        assertEquals(0x04030201L, Bytes(byteArrayOf(1, 2, 3, 4), "test").u32(0))
    }

    @Test fun `u32 reads little-endian across an offset`() {
        assertEquals(0x05040302L, Bytes(byteArrayOf(1, 2, 3, 4, 5), "test").u32(1))
        assertEquals(
            0xFFFFFFFFL,
            Bytes(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()), "test").u32(0),
        )
    }

    @Test fun `cString decodes high bytes as latin1`() {
        val b = Bytes(byteArrayOf(0xE9.toByte(), 0), "test")
        assertEquals("\u00E9", b.cString(0, 2))
    }

    @Test fun `cString stops at the first NUL inside its declared length`() {
        val b = Bytes(byteArrayOf('h'.code.toByte(), 0, 'x'.code.toByte()), "test")
        assertEquals("h", b.cString(0, 3))
        assertEquals("", b.cString(1, 2))
        assertEquals("test: needs 2 bytes at 2, has 3", assertFailsWith<ResFormatException> { b.cString(2, 2) }.message)
        assertEquals("h", b.cString(0, 1))
        assertEquals("", b.cString(3, 0))
        assertEquals("xy", Bytes(byteArrayOf('x'.code.toByte(), 'y'.code.toByte()), "test").cString(0, 2))
    }

    @Test fun `u8 reads the last byte and faults past it`() {
        val b = Bytes(byteArrayOf(0x7F), "x")
        assertEquals(0x7F, b.u8(0))
        assertEquals("x: needs 1 bytes at 1, has 1", assertFailsWith<ResFormatException> { b.u8(1) }.message)
    }

    @Test fun `cString of zero length is empty`() {
        assertEquals("", Bytes(ByteArray(0), "x").cString(0, 0))
    }

    @Test fun `latin1 decodes a high byte`() {
        assertEquals("\u00E9", latin1(byteArrayOf(0xE9.toByte())))
    }

    @Test fun `offset reads a u32 that fits the data size`() {
        assertEquals(3, Bytes(byteArrayOf(3, 0, 0, 0), "x").offset(0))
        assertEquals(4, Bytes(byteArrayOf(4, 0, 0, 0), "x").offset(0))
    }

    @Test fun `latin1 of no bytes is empty`() {
        assertEquals("", latin1(ByteArray(0)))
        assertEquals("", latin1(byteArrayOf(1, 2, 3), 0))
    }

    @Test fun `latin1 uses only the requested length`() {
        assertEquals("AB", latin1(byteArrayOf(65, 66, 67), 2))
    }

    @Test fun `u16 reads little endian across offset one`() {
        assertEquals(0x0302, Bytes(byteArrayOf(1, 2, 3), "x").u16(1))
    }

    @Test fun `latin1 keeps embedded NUL bytes`() {
        assertEquals("A\u0000B", latin1(byteArrayOf(65, 0, 66)))
    }

    @Test fun `u32 reads an unaligned offset near the end`() {
        assertEquals(0x05040302, Bytes(byteArrayOf(0, 1, 2, 3, 4, 5), "x").u32(2).toInt())
    }
}
