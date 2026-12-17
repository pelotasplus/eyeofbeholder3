package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class PngTest {
    @Test fun `encodePng writes a one-pixel frame with its dimensions`() {
        val frame = Bitmap8(1, 1, byteArrayOf(200.toByte()))
        val palette = IntArray(256) { 0xFF000000.toInt() }
        palette[200] = 0xFF010203.toInt()
        val png = encodePng(frame, palette)
        val img = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(1, img.width)
        assertEquals(1, img.height)
        assertEquals(0x010203, img.getRGB(0, 0) and 0xFFFFFF)
    }

    @Test fun `encodePng writes the bitmap colours through the palette`() {
        val frame = Bitmap8(2, 2, byteArrayOf(0, 1, 128.toByte(), 0xFF.toByte()))
        val palette = IntArray(256) { 0xFF000000.toInt() }
        palette[0] = 0xFF000000.toInt() or 0x112233
        palette[1] = 0xFF000000.toInt() or 0x445566
        palette[128] = 0xFF000000.toInt() or 0x778899
        palette[255] = 0xFF000000.toInt() or 0xDDEEFF
        val png = encodePng(frame, palette)
        val img = ImageIO.read(ByteArrayInputStream(png))
        assertEquals(2, img.width)
        assertEquals(2, img.height)
        assertEquals(0x112233, img.getRGB(0, 0) and 0xFFFFFF)
        assertEquals(0x445566, img.getRGB(1, 0) and 0xFFFFFF)
        assertEquals(0x778899, img.getRGB(0, 1) and 0xFFFFFF)
        assertEquals(0xDDEEFF, img.getRGB(1, 1) and 0xFFFFFF)
    }
}
