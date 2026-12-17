package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BytesTest {
    @Test fun `offset and id reject values that do not fit the data or an int`() {
        val data = ByteArray(8)
        data[0] = 9
        val b = Bytes(data, "test")
        assertFailsWith<ResFormatException> { b.offset(0) }
        assertEquals(9, b.id(0))
        assertFailsWith<ResFormatException> { b.offset(6) }

        val huge = Bytes(byteArrayOf(0, 0, 0, 0x80.toByte()), "test")
        assertFailsWith<ResFormatException> { huge.id(0) }
        assertFailsWith<ResFormatException> { huge.offset(0) }
    }

    @Test fun `cString stops at the first NUL inside its declared length`() {
        val b = Bytes(byteArrayOf('h'.code.toByte(), 0, 'x'.code.toByte()), "test")
        assertEquals("h", b.cString(0, 3))
        assertEquals("", b.cString(1, 2))
        assertFailsWith<ResFormatException> { b.cString(2, 2) }
    }
}
