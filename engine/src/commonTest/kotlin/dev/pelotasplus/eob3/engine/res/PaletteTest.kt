package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PaletteTest {
    @Test fun `6 bit expansion matches the VGA DAC`() {
        assertEquals(0x00, expandVga6Bit(0))
        assertEquals(0xFF, expandVga6Bit(63))
        assertEquals(0x41, expandVga6Bit(16))
        assertEquals(0x82, expandVga6Bit(32))
        assertEquals(0x04, expandVga6Bit(1))
        assertEquals(0x7D, expandVga6Bit(31))
        assertEquals(0xFB, expandVga6Bit(62))
    }

    /** Two colours, (1,2,3) and (63,0,32); fade f maps colour 0 to f + 1 and colour 1 to 0. */
    private fun twoColours(
        count: Int = 2,
        coloursAt: Int = 26,
        red: Int = 1,
        green: Int = 2,
        blue: Int = 3,
        firstFadeAt: Int = 32,
    ): ByteArray {
        val le = Le().u16(count).u16(coloursAt)
        repeat(11) { f -> le.u16(if (f == 0) firstFadeAt else 32 + f * 2) }
        le.bytes(red, green, blue, 63, 0, 32)
        repeat(11) { f -> le.bytes(f + 1, 0) }
        return le.toByteArray()
    }

    @Test fun `colours and fades decode to what the bytes say`() {
        val p = decodePalette(twoColours())
        assertEquals(listOf(0x010203, 0x3F0020), p.colours)
        assertEquals(11, p.fades.size)
        assertEquals(listOf<Byte>(4, 0), p.fades[3].toList())
        assertEquals(listOf<Byte>(1, 0), p.fades[0].toList())
        assertEquals(listOf<Byte>(6, 0), p.fades[5].toList())
        assertTrue(p.fades.all { it.size == 2 })
        assertEquals(listOf<Byte>(11, 0), p.fades[10].toList())
    }

    @Test fun `a channel over 63 fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodePalette(twoColours(red = 64)) }
        assertEquals("palette: colour 0 is (64,2,3), past 6 bits", err.message)

        val greenErr = assertFailsWith<ResFormatException> { decodePalette(twoColours(green = 64)) }
        assertEquals("palette: colour 0 is (1,64,3), past 6 bits", greenErr.message)

        val blueErr = assertFailsWith<ResFormatException> { decodePalette(twoColours(blue = 64)) }
        assertEquals("palette: colour 0 is (1,2,64), past 6 bits", blueErr.message)
    }

    @Test fun `colours inside the header fail loudly`() {
        val err = assertFailsWith<ResFormatException> { decodePalette(twoColours(coloursAt = 0)) }
        assertEquals("palette: colours at 0 are inside the header", err.message)
    }

    @Test fun `a fade inside the colours fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodePalette(twoColours(firstFadeAt = 26)) }
        assertEquals("palette: fade 0 at 26 overlaps the colours", err.message)
    }

    @Test fun `a colours offset past the end fails loudly`() {
        val bytes = twoColours(coloursAt = 500)
        val err = assertFailsWith<ResFormatException> { decodePalette(bytes) }
        assertEquals("palette: needs 1 bytes at 500, has ${bytes.size}", err.message)
    }

    @Test fun `a palette of no colours fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodePalette(ByteArray(3610)) }
        assertEquals("palette: has 0 colours", err.message)
    }

    @Test fun `a one-colour palette is valid and 257 colours are refused`() {
        val le = Le().u16(1).u16(26)
        repeat(11) { f -> le.u16(29 + f) }
        le.bytes(1, 2, 3)
        repeat(11) { f -> le.bytes(f) }
        val p = decodePalette(le.toByteArray())
        assertEquals(listOf(0x010203), p.colours)
        assertEquals(listOf<Byte>(0), p.fades[0].toList())
        assertEquals(listOf<Byte>(3), p.fades[3].toList())

        val err = assertFailsWith<ResFormatException> { decodePalette(twoColours(count = 257)) }
        assertEquals("palette: has 257 colours", err.message)
    }

    @Test fun `a full 256 colour palette decodes`() {
        val le = Le().u16(256).u16(26)
        repeat(11) { f -> le.u16(26 + 256 * 3 + f * 256) }
        repeat(256) { i -> le.bytes(i and 63, (i * 2) and 63, 63 - (i and 63)) }
        repeat(11) { f -> repeat(256) { i -> le.u8((i + f) and 0xFF) } }
        val p = decodePalette(le.toByteArray())
        assertEquals(256, p.colours.size)
        assertEquals(0x00003F, p.colours[0])
        assertEquals(0x3F3E00, p.colours[255])
        assertEquals(256, p.fades[0].size)
        assertEquals(0, p.fades[0][0].toInt() and 0xFF)
        assertEquals(10, p.fades[10][0].toInt() and 0xFF)
    }

    @Test fun `a colours offset inside the header fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodePalette(twoColours(coloursAt = 25)) }
        assertEquals("palette: colours at 25 are inside the header", err.message)
    }

    @Test fun `a fade offset past the end fails loudly`() {
        val bytes = twoColours()
        bytes.putU16(4, 100)
        val err = assertFailsWith<ResFormatException> { decodePalette(bytes) }
        assertEquals("palette: needs 2 bytes at 100, has 54", err.message)
    }

    @Test fun `a truncated fade table fails loudly`() {
        val short = twoColours().let { it.copyOf(it.size - 1) }
        val err = assertFailsWith<ResFormatException> { decodePalette(short) }
        assertEquals("palette: needs 2 bytes at 52, has 53", err.message)
    }
}
