package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PngTest {
    @Test fun `encodePng rejects a palette shorter than 256 entries`() {
        val err = assertFailsWith<IllegalArgumentException> { encodePng(Bitmap8(1, 1), IntArray(255)) }
        assertEquals("palette has 255 entries, needs 256", err.message)
        assertEquals(
            "palette has 0 entries, needs 256",
            assertFailsWith<IllegalArgumentException> { encodePng(Bitmap8(1, 1), IntArray(0)) }.message,
        )
    }

    @Test fun `encodePng accepts a palette with extra entries`() {
        val palette = IntArray(300) { 0xFF000000.toInt() }
        palette[1] = 0xFF000102.toInt()
        val img = ImageIO.read(ByteArrayInputStream(encodePng(Bitmap8(1, 1, byteArrayOf(1)), palette)))
        assertEquals(0x000102, img.getRGB(0, 0) and 0xFFFFFF)
    }

    @Test fun `encodePng writes the PNG signature`() {
        val png = encodePng(Bitmap8(1, 1), IntArray(256) { 0xFF000000.toInt() })
        assertEquals(
            listOf<Byte>(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
            png.take(4),
        )
    }

    @Test fun `encodePng keeps a non-square frame width and height`() {
        val frame = Bitmap8(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))
        val palette = IntArray(256) { 0xFF000000.toInt() }
        for (i in 1..6) palette[i] = 0xFF000000.toInt() or (i * 0x010101)
        val img = ImageIO.read(ByteArrayInputStream(encodePng(frame, palette)))
        assertEquals(3, img.width)
        assertEquals(2, img.height)
        for (y in 0 until 2) for (x in 0 until 3) {
            val colour = y * 3 + x + 1
            assertEquals(colour * 0x010101, img.getRGB(x, y) and 0xFFFFFF, "$x,$y")
        }
    }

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

    @Test fun `encodePng ignores palette alpha`() {
        val frame = Bitmap8(1, 1, byteArrayOf(1))
        val palette = IntArray(256) { 0xFF000000.toInt() }
        palette[1] = 0x00123456
        val img = ImageIO.read(ByteArrayInputStream(encodePng(frame, palette)))
        assertEquals(0x123456, img.getRGB(0, 0) and 0xFFFFFF)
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
