package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*

/**
 * A palette resource. [colours] holds each entry as `0x00RRGGBB` with every channel still a 6-bit
 * DAC value (0–63); [expandVga6Bit] turns a channel into 8 bits. Each fade maps every colour index to
 * the index it becomes at that step.
 */
data class Palette(val colours: List<Int>, val fades: List<ByteArray> = emptyList())

/**
 * ```
 *  0  u16      colour count n
 *  2  u16      offset of the colours (26)
 *  4  u16[11]  offset of each fade table
 * 26  n × (u8 r, u8 g, u8 b), 6-bit
 *     11 × n bytes, one colour index per entry per fade
 * ```
 */
fun decodePalette(bytes: ByteArray): Palette {
    val b = Bytes(bytes, "palette")
    val count = b.u16(0)
    if (count !in 1..256) b.fail("has $count colours")
    val coloursAt = b.u16(2)
    if (coloursAt < HEADER_SIZE) b.fail("colours at $coloursAt are inside the header")
    val colours = (0 until count).map { i ->
        val at = coloursAt + i * 3
        val (r, g, bl) = listOf(b.u8(at), b.u8(at + 1), b.u8(at + 2))
        if (maxOf(r, g, bl) > 63) b.fail("colour $i is ($r,$g,$bl), past 6 bits")
        (r shl 16) or (g shl 8) or bl
    }
    val coloursEnd = coloursAt + count * 3
    val fades = (0 until FADE_COUNT).map { f ->
        val at = b.u16(4 + f * 2)
        if (at < coloursEnd) b.fail("fade $f at $at overlaps the colours")
        b.slice(at, count)
    }
    return Palette(colours, fades)
}

private const val FADE_COUNT = 11
private const val HEADER_SIZE = 4 + FADE_COUNT * 2

fun expandVga6Bit(v: Int): Int = (v shl 2) or (v shr 4)
