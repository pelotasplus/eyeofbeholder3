package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertContentEquals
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
        assertContentEquals(ByteArray(f.glyphs[' '.code].pixels.size), f.glyphs[' '.code].pixels)
    }

    @Test fun `a font cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        assertEquals(
            "font: needs 2 bytes at 520, has 300",
            assertFailsWith<ResFormatException> { decodeFont(res!!.bytesOf(184).copyOf(300)) }.message,
        )
    }
}
