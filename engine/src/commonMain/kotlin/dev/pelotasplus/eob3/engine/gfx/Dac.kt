package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.expandVga6Bit
import dev.pelotasplus.eob3.engine.vm.VmFault

/** The VGA DAC: 256 colours of three 6-bit channels. */
class Dac {
    val rgb = ByteArray(COLOURS * 3)

    var version: Long = 0
        private set

    fun set(index: Int, r: Int, g: Int, b: Int) {
        if (index !in 0 until COLOURS) throw VmFault("colour $index is not in 0..255")
        if (r !in 0..63 || g !in 0..63 || b !in 0..63) {
            throw VmFault("colour $index channels ($r,$g,$b) are not in 0..63")
        }
        val at = index * 3
        if (rgb[at].toInt() == r && rgb[at + 1].toInt() == g && rgb[at + 2].toInt() == b) return
        rgb[at] = r.toByte()
        rgb[at + 1] = g.toByte()
        rgb[at + 2] = b.toByte()
        version++
    }

    fun argb(index: Int): Int {
        if (index !in 0 until COLOURS) throw VmFault("colour $index is not in 0..255")
        val at = index * 3
        return (0xFF shl 24) or
            (expandVga6Bit(rgb[at].toInt()) shl 16) or
            (expandVga6Bit(rgb[at + 1].toInt()) shl 8) or
            expandVga6Bit(rgb[at + 2].toInt())
    }

    companion object {
        const val COLOURS = 256
    }
}
