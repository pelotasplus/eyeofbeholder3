package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class PngTest {
    @Test fun `encodePng writes the bitmap colours through the palette`() {
        val frame = Bitmap8(2, 2, byteArrayOf(0, 1, 2, 3))
        val palette = IntArray(256) { i -> (0xFF000000.toInt()) or (i * 0x010101) }
        val png = encodePng(frame, palette)
        val img = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(2, img.width)
        assertEquals(2, img.height)
        assertEquals(0x000000, img.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0x010101, img.getRGB(1, 0) and 0xFFFFFF)
        assertEquals(0x020202, img.getRGB(0, 1) and 0xFFFFFF)
        assertEquals(0x030303, img.getRGB(1, 1) and 0xFFFFFF)
    }
}
