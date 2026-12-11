package dev.pelotasplus.eob3.engine.res

/**
 * One picture, one colour index per pixel, row by row. [present] marks the pixels a run covers; the
 * rest are not drawn, and their [pixels] are 0.
 */
class Frame(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
    val present: BooleanArray = BooleanArray(width * height) { true },
)

/**
 * An AESOP/16 bitmap resource: a table of frames, each run-length coded by scanline.
 *
 * ```
 * u32         total size of the resource
 * u16         frame count n
 * u32[n]      offset of each frame
 * frame:
 *   u16 width, u16 height
 *   scanlines:
 *     u8      y, 0xFF ends the frame
 *     runs, the last with bit 15 of x set:
 *       u16   x (bit 15: last run on this line)
 *       u8    pixels in the run
 *       u8    bytes of tokens that follow
 *       tokens until the run is full:
 *         bit 0 = 1: the next byte, (token >> 1) + 1 times
 *         bit 0 = 0: the next (token >> 1) + 1 bytes as they are
 * ```
 */
fun decodeFrames(bytes: ByteArray): List<Frame> {
    val b = Bytes(bytes, "bitmap")
    val total = b.u32(0)
    if (total != bytes.size.toLong()) b.fail("says $total bytes, has ${bytes.size}")
    val count = b.u16(4)
    val firstFrameAt = 6 + count * 4
    return (0 until count).map { i ->
        val start = b.offset(6 + i * 4)
        if (start < firstFrameAt) b.fail("frame $i starts at $start, inside the offset table")
        decodeFrame(b, start, i)
    }
}

private fun decodeFrame(b: Bytes, start: Int, index: Int): Frame {
    val width = b.u16(start)
    val height = b.u16(start + 2)
    if (width.toLong() * height > MAX_FRAME_PIXELS) b.fail("frame $index is ${width}x$height")
    val pixels = ByteArray(width * height)
    val present = BooleanArray(width * height)
    var at = start + 4
    while (true) {
        val y = b.u8(at++)
        if (y == END_OF_FRAME) break
        if (y >= height) b.fail("frame $index: line $y is outside a height of $height")
        do {
            val xWord = b.u16(at)
            val last = xWord and LAST_RUN != 0
            val x = xWord and LAST_RUN.inv()
            val runWidth = b.u8(at + 2)
            val tokenBytes = b.u8(at + 3)
            at += 4
            if (x + runWidth > width) b.fail("frame $index: run at ($x,$y) of $runWidth is wider than $width")
            val tokensEnd = at + tokenBytes
            var filled = 0
            while (filled < runWidth) {
                val token = b.u8(at++)
                val n = (token shr 1) + 1
                if (filled + n > runWidth) b.fail("frame $index: token overfills the run at ($x,$y)")
                val row = y * width + x + filled
                if (token and 1 == 1) {
                    val value = b.u8(at++).toByte()
                    pixels.fill(value, row, row + n)
                } else {
                    b.need(at, n)
                    b.data.copyInto(pixels, row, at, at + n)
                    at += n
                }
                present.fill(true, row, row + n)
                filled += n
            }
            if (at != tokensEnd) b.fail("frame $index: run at ($x,$y) used ${at - tokensEnd + tokenBytes} of $tokenBytes bytes")
        } while (!last)
    }
    return Frame(width, height, pixels, present)
}

private const val END_OF_FRAME = 0xFF

// Far beyond any screen, and small enough to allocate before the runs prove the size wrong.
private const val MAX_FRAME_PIXELS = 1L shl 22
private const val LAST_RUN = 0x8000
