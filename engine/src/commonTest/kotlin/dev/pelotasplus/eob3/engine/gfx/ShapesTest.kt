package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Frame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShapesTest {
    @Test fun `drawDot, drawLine, drawRect and fillRect write into the pane`() {
        val screen = Screen()
        screen.drawDot(WindowId.PAGE1, 2, 3, 7)
        assertEquals(7, screen.page1[2, 3])

        screen.drawLine(WindowId.PAGE1, 0, 0, 3, 0, 5)
        for (x in 0..3) assertEquals(5, screen.page1[x, 0])

        screen.fillRect(WindowId.PAGE1, 10, 10, 12, 12, 9)
        assertEquals(9, screen.page1[11, 11])

        screen.drawRect(WindowId.PAGE1, 10, 10, 12, 12, 4)
        assertEquals(4, screen.page1[10, 10])
        assertEquals(9, screen.page1[11, 11])
    }

    @Test fun `solidBarGraph draws border, fill and background on PAGE2`() {
        val screen = Screen()
        screen.solidBarGraph(
            x0 = 10, y0 = 10, x1 = 30, y1 = 14,
            lbBorder = 1, trBorder = 2, bkgnd = 3,
            grn = 4, yel = 5, red = 6,
            value = 50, min = 0, crit = 10, max = 100,
        )
        val p2 = screen.pane(WindowId.PAGE2).buffer
        assertEquals(1, p2[10, 14])
        assertEquals(2, p2[30, 10])
        assertEquals(4, p2[12, 12])
        assertEquals(3, p2[28, 12])
    }

    @Test fun `visibleBitmapRect computes mirrored bounding box clipped to page 1`() {
        val screen = Screen()
        val present = BooleanArray(4 * 4)
        present[0 * 4 + 1] = true
        present[2 * 4 + 3] = true
        val frame = Frame(4, 4, ByteArray(16) { 1 }, present)

        assertContentEquals(intArrayOf(11, 20, 13, 22), screen.visibleBitmapRect(10, 20, NO_MIRROR, frame))
        assertContentEquals(intArrayOf(10, 20, 12, 22), screen.visibleBitmapRect(10, 20, X_MIRROR, frame))
        assertNull(screen.visibleBitmapRect(400, 400, NO_MIRROR, frame))
    }
}
