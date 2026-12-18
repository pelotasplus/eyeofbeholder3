package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.res.Palette
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BlitTest {
    private val screen = Screen()
    private val page2 = screen.pane(WindowId.PAGE2).buffer

    private fun frame(width: Int, height: Int, vararg pixels: Int, present: BooleanArray? = null) =
        Frame(width, height, ByteArray(pixels.size) { pixels[it].toByte() }, present ?: BooleanArray(pixels.size) { true })

    private fun rect(x0: Int, y0: Int, x1: Int, y1: Int) =
        (y0..y1).map { y -> (x0..x1).map { x -> page2[x, y] } }

    @Test fun `an unscaled draw writes covered pixels only, at the pane-relative position, clipped`() {
        val sub = screen.assignSubwindow(ObjectIndex(5), WindowId.PAGE2, 10, 20, 19, 29)
        screen.wipe(WindowId.PAGE2, 9)
        val f = frame(3, 2, 1, 2, 3, 4, 5, 6, present = booleanArrayOf(true, false, true, true, true, true))
        val everythingTo77 = ByteArray(256) { 0x77 }
        screen.drawBitmap(sub, f, 18, 28, 0, 0, everythingTo77)
        assertEquals(listOf(listOf(9, 9, 9, 9), listOf(9, 1, 9, 9), listOf(9, 4, 5, 9), listOf(9, 9, 9, 9)), rect(17, 27, 20, 30))
    }

    @Test fun `a draw on page 2 leaves the page 1 version unchanged`() {
        val before = screen.version
        screen.drawBitmap(WindowId.PAGE2, frame(1, 1, 5), 0, 0, 0, 0, null)
        assertEquals(before, screen.version)
        assertEquals(5, page2[0, 0])
    }

    @Test fun `an unscaled draw at the origin writes the frame pixels`() {
        screen.drawBitmap(WindowId.PAGE2, frame(2, 2, 1, 2, 3, 4), 0, 0, 0, 0, null)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4)), rect(0, 0, 1, 1))
    }

    @Test fun `a draw into a window with negative origin maps screen points into its buffer`() {
        val window = screen.assignWindow(ObjectIndex(5), -2, -2, 1, 1)
        val buffer = screen.pane(window).buffer
        screen.drawBitmap(window, frame(2, 2, 1, 2, 3, 4), -1, -1, 0, 0, null)
        assertEquals(1, buffer[1, 1])
        assertEquals(2, buffer[2, 1])
        assertEquals(3, buffer[1, 2])
        assertEquals(4, buffer[2, 2])
        val version = buffer.version
        screen.drawBitmap(window, frame(2, 2, 9, 9, 9, 9), -10, -10, 0, 0, null)
        assertEquals(version, buffer.version)
    }

    @Test fun `a scale below one output pixel draws nothing`() {
        screen.drawBitmap(WindowId.PAGE2, frame(2, 1, 1, 2), 10, 10, 1, 0, null)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page2.pixels)
    }

    @Test fun `a scaled draw clips at the top-left edges`() {
        val f = frame(2, 2, 1, 2, 3, 4)
        screen.drawBitmap(WindowId.PAGE2, f, 0, 0, 512, 0, null)
        assertEquals(
            listOf(
                listOf(1, 2, 2, 0),
                listOf(3, 4, 4, 0),
                listOf(3, 4, 4, 0),
                listOf(0, 0, 0, 0),
            ),
            rect(0, 0, 3, 3),
        )
        assertEquals(9, page2.pixels.count { it != 0.toByte() })
    }

    @Test fun `a draw at scale 256 draws 1 to 1 at the origin`() {
        val f = frame(2, 2, 1, 2, 3, 4)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 256, 0, null)
        assertEquals(
            listOf(
                listOf(0, 0, 0, 0),
                listOf(0, 1, 2, 0),
                listOf(0, 3, 4, 0),
                listOf(0, 0, 0, 0),
            ),
            rect(9, 9, 12, 12),
        )
        assertEquals(4, page2.pixels.count { it != 0.toByte() })
    }

    @Test fun `a scaled draw clips at the right and bottom edges`() {
        val f = frame(1, 1, 7)
        screen.drawBitmap(WindowId.PAGE2, f, 320, 200, 512, 0, null)
        assertEquals(7, page2[319, 199])
        assertEquals(1, page2.pixels.count { it != 0.toByte() })
    }

    @Test fun `a draw off the top-left and bottom-right edges clips to the pane`() {
        val f = frame(3, 3, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        screen.drawBitmap(WindowId.PAGE2, f, -1, -1, 0, 0, null)
        assertEquals(listOf(listOf(5, 6), listOf(8, 9)), rect(0, 0, 1, 1))
        screen.drawBitmap(WindowId.PAGE2, f, 319, 199, 0, 0, null)
        assertEquals(listOf(listOf(1)), rect(319, 199, 319, 199))
        assertEquals(0, page2[318, 199])
        assertEquals(0, page2[319, 198])
    }

    @Test fun `a draw at scale 128 is centred on the full-size box`() {
        val f = frame(4, 4, *IntArray(16) { 16 + it })
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 128, 0, null)
        assertEquals(
            listOf(listOf(0, 0, 0, 0), listOf(0, 16, 18, 0), listOf(0, 24, 26, 0), listOf(0, 0, 0, 0)),
            rect(10, 10, 13, 13),
        )
    }

    @Test fun `a draw at scale 512 doubles each pixel and is centred on the full-size box`() {
        val f = frame(2, 1, 1, 2)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 512, 0, null)
        assertEquals(listOf(listOf(0, 1, 1, 2, 2, 0)), rect(8, 9, 13, 9))
        assertEquals(listOf(listOf(0, 1, 1, 2, 2, 0)), rect(8, 10, 13, 10))
        assertEquals(listOf(listOf(0, 0, 0, 0, 0, 0)), rect(8, 11, 13, 11))
    }

    @Test fun `an X mirror flips columns`() {
        screen.drawBitmap(WindowId.PAGE2, frame(3, 2, 1, 2, 3, 4, 5, 6), 10, 10, 0, X_MIRROR, null)
        assertEquals(listOf(listOf(0, 3, 2, 1, 0), listOf(0, 6, 5, 4, 0)), rect(9, 10, 13, 11))
    }

    @Test fun `a Y mirror flips rows`() {
        screen.drawBitmap(WindowId.PAGE2, frame(2, 3, 1, 2, 3, 4, 5, 6), 10, 10, 0, Y_MIRROR, null)
        assertEquals(listOf(listOf(0, 0), listOf(5, 6), listOf(3, 4), listOf(1, 2), listOf(0, 0)), rect(10, 9, 11, 13))
    }

    @Test fun `an XY mirror flips both and lands one pixel up and left`() {
        screen.drawBitmap(WindowId.PAGE2, frame(2, 2, 1, 2, 3, 4), 10, 10, 0, XY_MIRROR, null)
        assertEquals(listOf(listOf(4, 3, 0), listOf(2, 1, 0), listOf(0, 0, 0)), rect(9, 9, 11, 11))
    }

    @Test fun `a scaled X mirror covers the same box as the unmirrored draw`() {
        val f = frame(4, 2, 1, 2, 3, 4, 5, 6, 7, 8)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 128, X_MIRROR, null)
        assertEquals(listOf(listOf(0, 3, 1, 0)), rect(10, 10, 13, 10))
    }

    @Test fun `a scaled Y mirror flips rows`() {
        val f = frame(4, 2, 1, 2, 3, 4, 5, 6, 7, 8)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 256, Y_MIRROR, null)
        assertEquals(listOf(listOf(5, 6, 7, 8), listOf(1, 2, 3, 4)), rect(10, 10, 13, 11))
        assertEquals(listOf(listOf(0, 0, 0, 0)), rect(10, 9, 13, 9))
        assertEquals(listOf(listOf(0, 0, 0, 0)), rect(10, 12, 13, 12))
    }

    @Test fun `a double-scale Y mirror centres and flips rows`() {
        val f = frame(4, 2, 1, 2, 3, 4, 5, 6, 7, 8)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 512, Y_MIRROR, null)
        assertEquals(
            listOf(
                listOf(5, 5, 6, 6, 7, 7, 8, 8),
                listOf(5, 5, 6, 6, 7, 7, 8, 8),
                listOf(1, 1, 2, 2, 3, 3, 4, 4),
                listOf(1, 1, 2, 2, 3, 3, 4, 4),
            ),
            rect(8, 9, 15, 12),
        )
        assertEquals(listOf(listOf(0, 0, 0, 0, 0, 0, 0, 0)), rect(8, 8, 15, 8))
        assertEquals(listOf(listOf(0, 0, 0, 0, 0, 0, 0, 0)), rect(8, 13, 15, 13))
        assertEquals(List(4) { listOf(0) }, rect(7, 9, 7, 12))
    }

    @Test fun `a scaled XY mirror flips rows and columns`() {
        val f = frame(4, 2, 1, 2, 3, 4, 5, 6, 7, 8)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 512, XY_MIRROR, null)
        assertEquals(
            listOf(
                listOf(8, 8, 7, 7, 6, 6, 5, 5),
                listOf(8, 8, 7, 7, 6, 6, 5, 5),
                listOf(4, 4, 3, 3, 2, 2, 1, 1),
                listOf(4, 4, 3, 3, 2, 2, 1, 1),
            ),
            rect(7, 8, 14, 11),
        )
        assertEquals(List(4) { listOf(0) }, rect(6, 8, 6, 11))
        assertEquals(List(4) { listOf(0) }, rect(15, 8, 15, 11))
        assertEquals(listOf(listOf(0, 0, 0, 0, 0, 0, 0, 0)), rect(7, 7, 14, 7))
        assertEquals(listOf(listOf(0, 0, 0, 0, 0, 0, 0, 0)), rect(7, 12, 14, 12))
    }

    @Test fun `a scaled draw goes through the lookaside`() {
        val lookaside = ByteArray(256) { it.toByte() }.also { it[0x10] = 0x20 }
        screen.drawBitmap(WindowId.PAGE2, frame(2, 1, 0x10, 0x11), 10, 10, 256, 0, lookaside)
        assertEquals(listOf(listOf(0x20, 0x11)), rect(10, 10, 11, 10))
    }

    @Test fun `an unscaled draw without a mirror ignores the lookaside`() {
        val lookaside = ByteArray(256) { 0x77 }
        screen.drawBitmap(WindowId.PAGE2, frame(2, 1, 0x10, 0x11), 10, 10, 0, NO_MIRROR, lookaside)
        assertEquals(listOf(listOf(0x10, 0x11)), rect(10, 10, 11, 10))
    }

    @Test fun `a mirror at scale 0 does not go through the lookaside`() {
        val lookaside = ByteArray(256) { 0x77 }
        screen.drawBitmap(WindowId.PAGE2, frame(2, 1, 0x10, 0x11), 10, 10, 0, X_MIRROR, lookaside)
        assertEquals(listOf(listOf(0x11, 0x10)), rect(10, 10, 11, 10))
    }

    @Test fun `Y and XY mirrors at scale 0 ignore the lookaside`() {
        val lookaside = ByteArray(256) { 0x77 }
        screen.drawBitmap(WindowId.PAGE2, frame(2, 2, 1, 2, 3, 4), 10, 10, 0, Y_MIRROR, lookaside)
        assertEquals(listOf(listOf(3, 4), listOf(1, 2)), rect(10, 10, 11, 11))
        screen.wipe(WindowId.PAGE2, 0)
        screen.drawBitmap(WindowId.PAGE2, frame(2, 2, 1, 2, 3, 4), 10, 10, 0, Y_MIRROR, null)
        assertEquals(listOf(listOf(3, 4), listOf(1, 2)), rect(10, 10, 11, 11))
        screen.wipe(WindowId.PAGE2, 0)
        screen.drawBitmap(WindowId.PAGE2, frame(2, 2, 1, 2, 3, 4), 10, 10, 0, XY_MIRROR, lookaside)
        assertEquals(listOf(listOf(4, 3, 0), listOf(2, 1, 0), listOf(0, 0, 0)), rect(9, 9, 11, 11))
    }

    @Test fun `a fade level picks the lookaside from the fade tables and applies it only when scaled`() {
        val fades = FadeTables()
        val colours = List(16) { 0 }
        Dac().setPalette(1, Palette(colours, List(11) { level -> ByteArray(16) { j -> ((j + level) % 16).toByte() } }), fades)
        val f = frame(2, 1, 0xB0, 0x10)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 0, 0, fades, fadeTable = 1, fadeLevel = 3)
        assertEquals(listOf(listOf(0xB0, 0x10)), rect(10, 10, 11, 10))
        screen.drawBitmap(WindowId.PAGE2, f, 10, 11, 256, 0, fades, fadeTable = 1, fadeLevel = 3)
        assertEquals(listOf(listOf(0xB3, 0x10)), rect(10, 11, 11, 11))
    }

    @Test fun `a fade level past 10 draws at full scale through a tint table that is not built, so unchanged`() {
        val f = frame(2, 1, 0x10, 0x11)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 0, 0, FadeTables(), fadeTable = 0, fadeLevel = 11)
        assertEquals(listOf(listOf(0x10, 0x11)), rect(10, 10, 11, 10))
    }

    @Test fun `a fade level past 10 promotes an unscaled draw to full scale through a loaded tint table`() {
        val fades = FadeTables()
        fades.load(0, 11, ByteArray(256) { c -> (c + 1).toByte() })
        val f = frame(2, 1, 0x10, 0x11)
        screen.drawBitmap(WindowId.PAGE2, f, 10, 10, 0, 0, fades, fadeTable = 0, fadeLevel = 11)
        assertEquals(listOf(listOf(0x11, 0x12)), rect(10, 10, 11, 10))
    }

    @Test fun `a fade table or level past the table is a fault`() {
        val f = frame(1, 1, 1)
        assertEquals(
            "palette region 5 is outside 0..4",
            assertFailsWith<VmFault> {
                screen.drawBitmap(WindowId.PAGE2, f, 0, 0, 0, 0, FadeTables(), fadeTable = 5, fadeLevel = 0)
            }.message,
        )
        assertEquals(
            "fade level 16 is outside 0..15",
            assertFailsWith<VmFault> {
                screen.drawBitmap(WindowId.PAGE2, f, 0, 0, 0, 0, FadeTables(), fadeTable = 0, fadeLevel = 16)
            }.message,
        )
        val err = assertFailsWith<VmFault> {
            screen.drawBitmap(WindowId.PAGE2, f, 0, 0, 0, 0, FadeTables(), fadeTable = 0, fadeLevel = -1)
        }
        assertEquals("fade level -1 is outside 0..15", err.message)
    }

    @Test fun `a draw into page 1 moves the screen version on both unscaled and scaled paths`() {
        val v0 = screen.version
        screen.drawBitmap(WindowId.PAGE1, frame(2, 2, 3, 3, 3, 3), 0, 0, 256, 0, null)
        val v1 = screen.version
        assertEquals(v0 + 4, v1)
        screen.drawBitmap(WindowId.PAGE1, frame(1, 1, 5), 0, 0, 0, 0, null)
        assertEquals(5, screen.page1[0, 0])
        assertEquals(v1 + 1, screen.version)
    }

    @Test fun `a lookaside shorter than 256 bytes is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            screen.drawBitmap(WindowId.PAGE1, frame(1, 1, 1), 0, 0, 256, 0, ByteArray(16))
        }
        assertEquals("lookaside is 16 bytes, not 256", err.message)
    }

    @Test fun `a lookaside longer than 256 bytes is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            screen.drawBitmap(WindowId.PAGE1, frame(1, 1, 1), 0, 0, 256, 0, ByteArray(257))
        }
        assertEquals("lookaside is 257 bytes, not 256", err.message)
    }

    @Test fun `a bad lookaside is rejected even when the draw is unscaled`() {
        assertEquals(
            "lookaside is 16 bytes, not 256",
            assertFailsWith<IllegalArgumentException> {
                screen.drawBitmap(WindowId.PAGE1, frame(1, 1, 1), 0, 0, 0, 0, ByteArray(16))
            }.message,
        )
    }
}
