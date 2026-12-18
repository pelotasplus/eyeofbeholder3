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

    @Test fun `a bitmap cut short fails loudly`() {
        assumeTrue(res != null, "game data not staged")
        val bytes = res!!.bytesOf(189)
        assertEquals(
            "bitmap: says ${bytes.size} bytes, has ${bytes.size / 2}",
            assertFailsWith<ResFormatException> { decodeFrames(bytes.copyOf(bytes.size / 2)) }.message,
        )
    }
}
