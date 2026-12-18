package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BitmapTest {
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

    @Test fun `a full 128-repeat token fills a row`() {
        val frame = Le().u16(128).u16(1)
            .u8(0).u16(0x8000).u8(128).u8(2).bytes(0xFF, 7)
            .u8(0xFF)
            .toByteArray()
        val bytes = Le().u32(0).u16(1).u32(10).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val f = decodeFrames(bytes).single()
        assertEquals(List(128) { 7 }, f.pixels.map { it.toInt() })
        assertContentEquals(BooleanArray(128) { true }, f.present)
    }

    @Test fun `a bitmap with zero frames decodes to an empty list`() {
        val bytes = Le().u32(6).u16(0).toByteArray()
        assertEquals(emptyList(), decodeFrames(bytes))
    }

    @Test fun `two frames decode from their offset table entries in order`() {
        fun onePixel(colour: Int) = Le().u16(1).u16(1)
            .u8(0).u16(0x8000).u8(1).u8(2).bytes(0x01, colour)
            .u8(0xFF)
            .toByteArray()
        val f0 = onePixel(7)
        val f1 = onePixel(9)
        val bytes = Le().u32(0).u16(2).u32(14).u32((14 + f0.size).toLong()).bytes(f0).bytes(f1).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val frames = decodeFrames(bytes)
        assertEquals(2, frames.size)
        assertEquals(7, frames[0].pixels[0].toInt() and 0xFF)
        assertEquals(9, frames[1].pixels[0].toInt() and 0xFF)
    }

    @Test fun `a frame with no runs is entirely uncovered`() {
        val frame = Le().u16(2).u16(2).u8(0xFF).toByteArray()
        val bytes = Le().u32(0).u16(1).u32(10).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val f = decodeFrames(bytes).single()
        assertEquals(2, f.width)
        assertEquals(2, f.height)
        assertEquals(4, f.pixels.size)
        assertContentEquals(ByteArray(4), f.pixels)
        assertContentEquals(BooleanArray(4), f.present)
    }

    @Test fun `a colour-0 pixel inside a run is present`() {
        val frame = Le().u16(2).u16(1)
            .u8(0).u16(0x8000).u8(2).u8(2).bytes(0x03, 0)
            .u8(0xFF)
            .toByteArray()
        val bytes = Le().u32(0).u16(1).u32(10).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val f = decodeFrames(bytes).single()
        assertEquals(listOf(0, 0), f.pixels.map { it.toInt() })
        assertEquals(listOf(true, true), f.present.toList())
    }

    @Test fun `a pixel no run covers is not present`() {
        val f = decodeFrames(fourByTwo()).single()
        assertEquals(listOf(true, true, true, true, false, true, true, false), f.present.toList())
    }

    @Test fun `a token overfilling its run or a run wider than the frame fails loudly`() {
        val over = Le().u16(4).u16(1).u8(0).u16(0x8000).u8(2).u8(2).u8(0x05).u8(7).u8(0xFF).toByteArray()
        val overBytes = Le().u32((10 + over.size).toLong()).u16(1).u32(10).bytes(over).toByteArray()
        val overErr = assertFailsWith<ResFormatException> { decodeFrames(overBytes) }
        assertEquals("bitmap: frame 0: token overfills the run at (0,0)", overErr.message)

        val wide = Le().u16(2).u16(1).u8(0).u16(0x8000).u8(3).u8(2).u8(0x05).u8(7).u8(0xFF).toByteArray()
        val wideBytes = Le().u32((10 + wide.size).toLong()).u16(1).u32(10).bytes(wide).toByteArray()
        val wideErr = assertFailsWith<ResFormatException> { decodeFrames(wideBytes) }
        assertEquals("bitmap: frame 0: run at (0,0) of 3 is wider than 2", wideErr.message)
    }

    @Test fun `tokens that run past the end fail loudly`() {
        val bytes = fourByTwo().let { it.copyOf(it.size - 3) }
        bytes.putU32(0, bytes.size.toLong())
        assertEquals(
            "bitmap: needs 1 bytes at 29, has 29",
            assertFailsWith<ResFormatException> { decodeFrames(bytes) }.message,
        )
    }

    @Test fun `a run that does not use its declared token bytes fails loudly`() {
        val frame = Le().u16(2).u16(1)
            .u8(0).u16(0x8000).u8(2).u8(3).bytes(0x03, 7)
            .u8(0xFF)
            .toByteArray()
        val bytes = Le().u32(0).u16(1).u32(10).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val err = assertFailsWith<ResFormatException> { decodeFrames(bytes) }
        assertEquals("bitmap: frame 0: run at (0,0) used 2 of 3 bytes", err.message)
    }

    @Test fun `a total size that disagrees with the data fails loudly`() {
        val bytes = fourByTwo()
        bytes.putU32(0, bytes.size + 1L)
        val err = assertFailsWith<ResFormatException> { decodeFrames(bytes) }
        assertEquals("bitmap: says ${bytes.size + 1} bytes, has ${bytes.size}", err.message)
    }

    @Test fun `a scanline outside the frame height fails loudly`() {
        val frame = Le().u16(2).u16(1)
            .u8(1).u16(0x8000).u8(2).u8(2).bytes(0x03, 7)
            .u8(0xFF)
            .toByteArray()
        val bytes = Le().u32(0).u16(1).u32(10).bytes(frame).toByteArray()
        bytes.putU32(0, bytes.size.toLong())
        val err = assertFailsWith<ResFormatException> { decodeFrames(bytes) }
        assertEquals("bitmap: frame 0: line 1 is outside a height of 1", err.message)
    }

    @Test fun `a frame too large to hold fails loudly`() {
        assertEquals(
            "bitmap: frame 0 is 65535x65535",
            assertFailsWith<ResFormatException> { decodeFrames(fourByTwo(width = 65535, height = 65535)) }.message,
        )
    }

    @Test fun `a bitmap with a truncated offset table fails loudly`() {
        val bytes = Le().u32(6).u16(1).toByteArray()
        val err = assertFailsWith<ResFormatException> { decodeFrames(bytes) }
        assertEquals("bitmap: needs 4 bytes at 6, has 6", err.message)
    }

    @Test fun `a frame that starts inside the offset table fails loudly`() {
        val err = assertFailsWith<ResFormatException> { decodeFrames(fourByTwo(frameAt = 9)) }
        assertEquals("bitmap: frame 0 starts at 9, inside the offset table", err.message)
    }
}
