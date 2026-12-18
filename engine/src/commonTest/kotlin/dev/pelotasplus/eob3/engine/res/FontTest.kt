package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FontTest {
    /** Two glyphs of height 2: one column of 1 over 2, then two columns 0 3 / 4 0. */
    private fun twoGlyphs(height: Int = 2, firstGlyphAt: Int = 268): ByteArray {
        val le = Le().u16(2).u16(height).u32(0)
        repeat(256) { le.u8(it) }
        le.u16(firstGlyphAt).u16(272)
        le.u16(1).bytes(1, 2)
        le.u16(2).bytes(0, 3, 4, 0)
        return le.toByteArray()
    }

    @Test fun `glyphs decode to what the bytes say`() {
        val f = decodeFont(twoGlyphs())
        assertEquals(2, f.height)
        assertEquals(0, f.background)
        assertEquals(listOf(1, 2), f.glyphs.map { it.width })
        assertEquals(listOf<Byte>(1, 2), f.glyphs[0].pixels.toList())
        assertEquals(listOf<Byte>(0, 3, 4, 0), f.glyphs[1].pixels.toList())
        assertEquals(256, f.table.size)
        assertEquals(0, f.table[0].toInt())
        assertEquals(255, f.table[255].toInt() and 0xFF)
        assertEquals(128, f.table[128].toInt() and 0xFF)
    }

    @Test fun `a glyph inside the header fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodeFont(twoGlyphs(firstGlyphAt = 4)) }
        assertEquals("font: glyph 0 at 4 is inside the header", err.message)
    }

    @Test fun `a glyph one byte inside the offset table fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodeFont(twoGlyphs(firstGlyphAt = 267)) }
        assertEquals("font: glyph 0 at 267 is inside the header", err.message)
    }

    @Test fun `a zero-width glyph decodes with no pixels`() {
        val le = Le().u16(1).u16(2).u32(0)
        repeat(256) { le.u8(it) }
        le.u16(266).u16(0)
        val f = decodeFont(le.toByteArray())
        assertEquals(0, f.glyphs[0].width)
        assertEquals(0, f.glyphs[0].pixels.size)
    }

    @Test fun `a truncated glyph offset table fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodeFont(twoGlyphs().copyOf(265)) }
        assertEquals("font: needs 2 bytes at 264, has 265", err.message)
    }

    @Test fun `a font of zero height fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodeFont(twoGlyphs(height = 0)) }
        assertEquals("font: has 2 glyphs of height 0", err.message)
    }

    @Test fun `a glyph whose pixels run past the file fails loudly`() {
        val le = Le().u16(1).u16(2).u32(0)
        repeat(256) { le.u8(it) }
        le.u16(266).u16(10).bytes(1, 2)
        assertEquals(
            "font: needs 20 bytes at 268, has 270",
            assertFailsWith<ResFormatException> { decodeFont(le.toByteArray()) }.message,
        )
    }

    @Test fun `a glyph whose pixel count overflows fails loudly`() {
        val le = Le().u16(1).u16(65535).u32(0)
        repeat(256) { le.u8(it) }
        le.u16(266).u16(65535)
        val err = assertFailsWith<ResFormatException> { decodeFont(le.toByteArray()) }
        assertEquals("font: glyph 0 is 65535x65535 with 4294836225 pixels", err.message)
    }

    @Test fun `a font with no glyphs fails loudly`() {
        val le = Le().u16(0).u16(2).u32(0)
        repeat(256) { le.u8(it) }
        val err = assertFailsWith<ResFormatException> { decodeFont(le.toByteArray()) }
        assertEquals("font: has 0 glyphs of height 2", err.message)
    }

    @Test fun `the font table is a copy of the source bytes`() {
        val bytes = twoGlyphs()
        val snapshot = bytes.copyOfRange(8, 264)
        val font = decodeFont(bytes)
        for (i in 8 until 264) bytes[i] = 99
        assertContentEquals(snapshot, font.table)
    }

    @Test fun `glyph pixels are a copy of the source bytes`() {
        val bytes = twoGlyphs()
        val font = decodeFont(bytes)
        val first = font.glyphs[0]
        val second = font.glyphs[1]
        val expectedFirst = first.pixels.toList()
        val expectedSecond = second.pixels.toList()
        for (i in listOf(270, 271, 274, 275, 276, 277)) bytes[i] = 99
        assertEquals(expectedFirst, first.pixels.toList())
        assertEquals(expectedSecond, second.pixels.toList())
    }

    @Test fun `a zeroed font fails loudly`() {
        assertEquals("font: has 0 glyphs of height 0", assertFailsWith<ResFormatException> { decodeFont(ByteArray(300)) }.message)
    }
}
