package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.putU32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnimationTest {
    /** A bitmap resource of 2×1 frames, each a run of [width] pixels at [x] of colour [colour]. */
    private fun resource(vararg frames: Triple<Int, Int, Int>): ByteArray {
        val bodies = frames.map { (x, width, colour) ->
            Le().u16(2).u16(1).u8(0).u16(0x8000 or x).u8(width).u8(2).bytes((width - 1) shl 1 or 1, colour).u8(0xFF)
                .toByteArray()
        }
        val tableEnd = 6 + 4 * frames.size
        val le = Le().u32(0).u16(frames.size)
        var at = tableEnd.toLong()
        bodies.forEach { le.u32(at); at += it.size }
        bodies.forEach { le.bytes(it) }
        return le.toByteArray().also { it.putU32(0, it.size.toLong()) }
    }

    @Test fun `frames come from every resource in turn`() {
        val bytes = resource(Triple(0, 2, 7)) + resource(Triple(1, 1, 9), Triple(0, 1, 4))
        assertEquals(3, Animation(bytes).size)
    }

    @Test fun `a frame changes only the pixels its runs cover`() {
        val anim = Animation(resource(Triple(0, 2, 7), Triple(1, 1, 9)))
        val screen = Bitmap8(2, 1)
        anim.draw(0, screen)
        assertEquals(listOf(7, 7), listOf(screen[0, 0], screen[1, 0]))
        anim.draw(1, screen)
        assertEquals(listOf(7, 9), listOf(screen[0, 0], screen[1, 0]))
    }

    @Test fun `a resource whose size runs past the end is rejected`() {
        val bytes = resource(Triple(0, 2, 7)).also { it.putU32(0, 1000) }
        assertFailsWith<ResFormatException> { Animation(bytes) }
    }
}
