package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FontTest {
    private val res = GameData.res

    @Test fun `6x8 font decodes 128 glyphs`() {
        assumeTrue(res != null, "game data not staged")
        val f = decodeFont(res!!.bytesOf(184))
        assertEquals(6, f.height)
        assertEquals(128, f.glyphs.size)
        assertTrue(f.glyphs.all { it.width in 0..16 })
        assertTrue(f.glyphs.drop(32).all { it.width in 1..16 })
        assertEquals(6, f.glyphs['A'.code].width)
        assertEquals(36, f.glyphs['A'.code].pixels.size)
    }

    @Test fun `a letter has ink and a space has none`() {
        assumeTrue(res != null, "game data not staged")
        val f = decodeFont(res!!.bytesOf(184))
        assertTrue(f.glyphs['A'.code].pixels.any { it.toInt() != 0 })
        assertTrue(f.glyphs[' '.code].pixels.all { it.toInt() == 0 })
    }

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
        assertEquals(listOf(1, 2), f.glyphs.map { it.width })
        assertEquals(listOf<Byte>(1, 2), f.glyphs[0].pixels.toList())
        assertEquals(listOf<Byte>(0, 3, 4, 0), f.glyphs[1].pixels.toList())
    }

    @Test fun `a glyph inside the header fails loudly`() {
        assertFailsWith<ResFormatException> { decodeFont(twoGlyphs(firstGlyphAt = 4)) }
    }

    @Test fun `a font of zero height fails loudly`() {
        assertFailsWith<ResFormatException> { decodeFont(twoGlyphs(height = 0)) }
    }

    @Test fun `a zeroed font fails loudly`() {
        assertFailsWith<ResFormatException> { decodeFont(ByteArray(300)) }
    }

    @Test fun `a font cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        assertFailsWith<ResFormatException> { decodeFont(res!!.bytesOf(184).copyOf(300)) }
    }
}
