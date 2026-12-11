package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PaletteTest {
    private val res = GameData.res

    @Test fun `fixed palette decodes to 256 colours and eleven fades`() {
        assumeTrue(res != null, "game data not staged")
        val bytes = res!!.bytesOf(335)
        val p = decodePalette(bytes)
        assertEquals(3610, bytes.size)
        assertEquals(256, p.colours.size)
        assertEquals(11, p.fades.size)
        assertEquals(256, p.fades[0].size)
    }

    @Test fun `colours are 6 bit VGA DAC values`() {
        assumeTrue(res != null, "game data not staged")
        val p = decodePalette(res!!.bytesOf(335))
        assertEquals(true, p.colours.all { rgb -> listOf(rgb shr 16, rgb shr 8, rgb).all { (it and 0xFF) <= 63 } })
    }

    @Test fun `6 bit expansion matches the VGA DAC`() {
        assertEquals(0x00, expandVga6Bit(0))
        assertEquals(0xFF, expandVga6Bit(63))
        assertEquals(0x41, expandVga6Bit(16))
    }

    /** Two colours, (1,2,3) and (63,0,32); fade f maps colour 0 to f and colour 1 to 0. */
    private fun twoColours(count: Int = 2, coloursAt: Int = 26, red: Int = 1, firstFadeAt: Int = 32): ByteArray {
        val le = Le().u16(count).u16(coloursAt)
        repeat(11) { f -> le.u16(if (f == 0) firstFadeAt else 32 + f * 2) }
        le.bytes(red, 2, 3, 63, 0, 32)
        repeat(11) { f -> le.bytes(f, 0) }
        return le.toByteArray()
    }

    @Test fun `colours and fades decode to what the bytes say`() {
        val p = decodePalette(twoColours())
        assertEquals(listOf(0x010203, 0x3F0020), p.colours)
        assertEquals(listOf<Byte>(3, 0), p.fades[3].toList())
    }

    @Test fun `a channel over 63 fails loudly`() {
        assertFailsWith<ResFormatException> { decodePalette(twoColours(red = 64)) }
    }

    @Test fun `colours inside the header fail loudly`() {
        assertFailsWith<ResFormatException> { decodePalette(twoColours(coloursAt = 0)) }
    }

    @Test fun `a fade inside the colours fails loudly`() {
        assertFailsWith<ResFormatException> { decodePalette(twoColours(firstFadeAt = 26)) }
    }

    @Test fun `a palette of no colours fails loudly`() {
        assertFailsWith<ResFormatException> { decodePalette(ByteArray(3610)) }
    }

    @Test fun `a palette cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        assertFailsWith<ResFormatException> { decodePalette(res!!.bytesOf(335).copyOf(1000)) }
    }
}
