package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BitmapTest {
    private val res = GameData.res

    @Test fun `reward screen is one 320x200 frame`() {
        assumeTrue(res != null, "game data not staged")
        val frames = decodeFrames(res!!.bytesOf(189))
        assertEquals(1, frames.size)
        assertEquals(320, frames[0].width)
        assertEquals(200, frames[0].height)
        assertEquals(64_000, frames[0].pixels.size)
    }

    @Test fun `troll atlas frames are 80x88`() {
        assumeTrue(res != null, "game data not staged")
        val frames = decodeFrames(res!!.bytesOf(209))
        assertEquals(6, frames.size)
        assertTrue(frames.all { it.width == 80 && it.height == 88 })
    }

    @Test fun `the reward screen is not blank`() {
        assumeTrue(res != null, "game data not staged")
        val pixels = decodeFrames(res!!.bytesOf(189))[0].pixels
        assertTrue(pixels.toSet().size > 16, "a full-screen picture uses more than 16 colours")
    }

    /**
     * One 4×2 frame. Line 0: a run of 4 at x 0 — 7 twice, then 8 and 9 as they are. Line 1: a run
     * of 2 at x 1 — 5 twice.
     */
    private fun fourByTwo(width: Int = 4, height: Int = 2, frameAt: Long = 10): ByteArray {
        val frame = Le().u16(width).u16(height)
            .u8(0).u16(0x8000).u8(4).u8(5).bytes(0x03, 7, 0x02, 8, 9)
            .u8(1).u16(0x8001).u8(2).u8(2).bytes(0x03, 5)
            .u8(0xFF)
            .toByteArray()
        val bytes = Le().u32(0).u16(1).u32(frameAt).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        return bytes
    }

    @Test fun `runs decode to the pixels their tokens spell`() {
        val f = decodeFrames(fourByTwo()).single()
        assertEquals(4, f.width)
        assertEquals(2, f.height)
        assertEquals(listOf(7, 7, 8, 9, 0, 5, 5, 0), f.pixels.map { it.toInt() })
    }

    @Test fun `tokens that run past the end fail loudly`() {
        val bytes = fourByTwo().let { it.copyOf(it.size - 3) }
        bytes.putU32(0, bytes.size.toLong())
        assertFailsWith<ResFormatException> { decodeFrames(bytes) }
    }

    @Test fun `a frame too large to hold fails loudly`() {
        assertFailsWith<ResFormatException> { decodeFrames(fourByTwo(width = 65535, height = 65535)) }
    }

    @Test fun `a frame that starts inside the offset table fails loudly`() {
        assertFailsWith<ResFormatException> { decodeFrames(fourByTwo(frameAt = 6)) }
    }

    @Test fun `a bitmap cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        val bytes = res!!.bytesOf(189)
        assertFailsWith<ResFormatException> { decodeFrames(bytes.copyOf(bytes.size / 2)) }
    }
}
