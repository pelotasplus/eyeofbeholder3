package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.res.Bytes
import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.res.decodeFrames

/**
 * Bitmap resources back to back, played as one run of frames: the first a whole picture, the rest
 * only the pixels that change. A resource is decoded when one of its frames is first drawn.
 */
class Animation(bytes: ByteArray) {
    private val segments: List<ByteArray>
    private val firstFrames: IntArray

    init {
        val b = Bytes(bytes, "animation")
        val found = mutableListOf<ByteArray>()
        var at = 0
        while (at < bytes.size) {
            val length = b.offset(at)
            if (length < HEADER || at.toLong() + length > bytes.size) b.fail("resource at $at says $length bytes")
            found += b.slice(at, length)
            at += length
        }
        segments = found
        firstFrames = IntArray(found.size + 1)
        found.forEachIndexed { i, s -> firstFrames[i + 1] = firstFrames[i] + Bytes(s, "animation").u16(4) }
    }

    val size: Int get() = firstFrames.last()

    private var decodedIndex = -1
    private var decoded: List<Frame> = emptyList()

    fun draw(frame: Int, onto: Bitmap8) {
        require(frame in 0 until size) { "frame $frame of $size" }
        val segment = firstFrames.indexOfLast { it <= frame }.coerceAtMost(segments.lastIndex)
        if (segment != decodedIndex) {
            decoded = decodeFrames(segments[segment])
            decodedIndex = segment
        }
        val f = decoded[frame - firstFrames[segment]]
        for (y in 0 until minOf(f.height, onto.height)) {
            for (x in 0 until minOf(f.width, onto.width)) {
                val i = y * f.width + x
                if (f.present[i]) onto[x, y] = f.pixels[i].toInt() and 0xFF
            }
        }
    }

    private companion object {
        const val HEADER = 6
    }
}
