package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.res.Bytes

/** Times are in beats: the frame callbacks of the cinematic's music. */
sealed interface AcfOp {
    data object End : AcfOp

    /** Draws the animation's next frame and shows it, then waits a beat. */
    data object NextFrame : AcfOp

    /** Puts the colours set so far into the DAC. */
    data object ApplyPalette : AcfOp
    data class SetColour(val index: Int, val r: Int, val g: Int, val b: Int) : AcfOp
    data class PlayMusic(val sequence: Int) : AcfOp
    data class Wait(val units: Int) : AcfOp

    /** Hands [code] to a driver routine the player has no use for, then waits. */
    data class DriverCall(val code: Int, val thenWait: Int) : AcfOp
    data class LoadPicture(val slot: Int, val picture: Int) : AcfOp

    /** Draws a slot's picture into the back buffer, the screen still unchanged. */
    data class Place(val slot: Int, val x: Int, val y: Int) : AcfOp
    data class Free(val slot: Int) : AcfOp

    /** Copies the back buffer to the screen at once. */
    data object Present : AcfOp

    /** Copies the back buffer to the screen a few pixels at a time, in random order. */
    data class Dissolve(val units: Int) : AcfOp

    /** Steps colours [first]..[last] one level per channel at a time toward a 6-bit colour. */
    data class FadeTo(val first: Int, val last: Int, val r: Int, val g: Int, val b: Int, val units: Int) : AcfOp

    /** Steps every colour toward the `PAL ` chunk [palette] the same way. */
    data class FadeToPalette(val palette: Int, val units: Int) : AcfOp

    /** The animation's table of contents, read before the script runs. */
    data class Segment(val index: Int, val frames: Int) : AcfOp
    data class Other(val op: Int, val args: List<Int>) : AcfOp
}

/**
 * A cinematic's script: instructions of `u8 length` (itself included), `u8 op`, then arguments,
 * signed 16-bit words except for [AcfOp.SetColour]'s bytes `r, index, b, g`.
 */
fun decodeAcf(bytes: ByteArray): List<AcfOp> {
    val b = Bytes(bytes, "ACF")
    val ops = mutableListOf<AcfOp>()
    var at = 0
    while (at < bytes.size) {
        val length = b.u8(at)
        if (length < 2) b.fail("instruction at $at is $length bytes long")
        b.need(at, length)
        val op = b.u8(at + 1)
        val argsAt = at + 2
        fun word(i: Int): Int = b.u16(argsAt + i * 2).toShort().toInt()
        fun needWords(n: Int) {
            if (length < 2 + n * 2) b.fail("op ${op.toString(16)} at $at needs $n words, has ${length - 2} bytes")
        }
        ops += when (op) {
            0x00 -> AcfOp.End
            0x05 -> AcfOp.NextFrame
            0x15 -> AcfOp.ApplyPalette
            0x14 -> {
                needWords(2)
                AcfOp.SetColour(b.u8(argsAt + 1), r = b.u8(argsAt), g = b.u8(argsAt + 3), b = b.u8(argsAt + 2))
            }
            0x64 -> { needWords(1); AcfOp.PlayMusic(word(0)) }
            0x06 -> { needWords(1); AcfOp.Wait(word(0)) }
            0x28 -> { needWords(2); AcfOp.LoadPicture(word(0), word(1)) }
            0x2A -> { needWords(3); AcfOp.Place(word(0), word(1), word(2)) }
            0x29 -> { needWords(1); AcfOp.Free(word(0)) }
            0x2B -> AcfOp.Present
            0x3C -> { needWords(1); AcfOp.Dissolve(word(0)) }
            0x5A -> { needWords(2); AcfOp.Dissolve(word(1)) }
            0x3F -> {
                needWords(6)
                val a = word(0).coerceIn(0, 255)
                val z = word(1).coerceIn(0, 255)
                AcfOp.FadeTo(minOf(a, z), maxOf(a, z), word(2) shr 2 and 63, word(3) shr 2 and 63, word(4) shr 2 and 63, word(5))
            }
            0x40 -> { needWords(2); AcfOp.FadeToPalette(word(0), word(1)) }
            0x08 -> { needWords(2); AcfOp.DriverCall(word(0), word(1)) }
            0x01 -> { needWords(2); AcfOp.Segment(word(0), word(1)) }
            else -> AcfOp.Other(op, List((length - 2) / 2) { word(it) })
        }
        at += length
    }
    return ops
}
