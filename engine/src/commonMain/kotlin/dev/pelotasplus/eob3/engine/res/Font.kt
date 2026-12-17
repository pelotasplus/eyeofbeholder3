package dev.pelotasplus.eob3.engine.res

/** One character: [width] × the font's height colour indices, row by row; 0 is no ink. */
class Glyph(val width: Int, val pixels: ByteArray)

/**
 * [table] is the 256 bytes at offset 8. In the 6x8 font they are 0..255 in order, which is as
 * true of a colour lookaside as of a character map, so what they mean is still open.
 *
 * [background] is 0: the font carries none (bytes 4–7 are zero), and text sets its own colours.
 */
class Font(val height: Int, val glyphs: List<Glyph>, val table: ByteArray, val background: Int = 0)

/**
 * ```
 *   0  u16        glyph count n
 *   2  u16        height
 *   4  u8[4]      reserved
 *   8  u8[256]    a table, meaning still open
 * 264  u16[n]     offset of each glyph
 * glyph: u16 width, then width × height bytes
 * ```
 */
fun decodeFont(bytes: ByteArray): Font {
    val b = Bytes(bytes, "font")
    val count = b.u16(0)
    val height = b.u16(2)
    if (count == 0 || height == 0) b.fail("has $count glyphs of height $height")
    val table = b.slice(TABLE_AT, 256)
    val firstGlyphAt = GLYPH_OFFSETS_AT + count * 2
    val glyphs = (0 until count).map { i ->
        val at = b.u16(GLYPH_OFFSETS_AT + i * 2)
        if (at < firstGlyphAt) b.fail("glyph $i at $at is inside the header")
        val width = b.u16(at)
        val pixelCount = width.toLong() * height
        if (pixelCount > Int.MAX_VALUE) b.fail("glyph $i is ${width}x$height with $pixelCount pixels")
        Glyph(width, b.slice(at + 2, pixelCount.toInt()))
    }
    return Font(height, glyphs, table)
}

private const val TABLE_AT = 8
private const val GLYPH_OFFSETS_AT = 264
