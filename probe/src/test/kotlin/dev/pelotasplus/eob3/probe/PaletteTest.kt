package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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

    @Test fun `colours are 6 bit VGA DAC values and 175 are distinct`() {
        assumeTrue(res != null, "game data not staged")
        val p = decodePalette(res!!.bytesOf(335))
        assertTrue(p.colours.all { rgb -> listOf(rgb shr 16, rgb shr 8, rgb).all { (it and 0xFF) <= 63 } })
        assertEquals(175, p.colours.toSet().size)
    }

    @Test fun `a palette cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        assertEquals(
            "palette: needs 256 bytes at 794, has 1000",
            assertFailsWith<ResFormatException> { decodePalette(res!!.bytesOf(335).copyOf(1000)) }.message,
        )
    }
}
