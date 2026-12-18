package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test fun `readDot reads back a drawn dot in a subwindow`() {
        val screen = Screen()
        screen.drawDot(WindowId.PAGE1, 4, 5, 6)
        assertEquals(6, screen.readDot(WindowId.PAGE1, 4, 5))
        assertEquals(0, screen.readDot(WindowId.PAGE1, 5, 5))
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 10, 20, 19, 29)
        screen.drawDot(sub, 12, 23, 8)
        assertEquals(8, screen.readDot(sub, 12, 23))
        assertEquals(8, screen.page1[12, 23])
        screen.drawDot(WindowId.PAGE1, 20, 23, 9)
        assertEquals(0, screen.readDot(sub, 20, 23))
    }

    @Test fun `readDot outside the page bounds returns zero`() {
        val screen = Screen()
        screen.wipe(WindowId.PAGE1, 9)
        assertEquals(9, screen.readDot(WindowId.PAGE1, 0, 0))
        for ((x, y) in listOf(-1 to 0, 0 to -1, 320 to 0, 0 to 200)) {
            assertEquals(0, screen.readDot(WindowId.PAGE1, x, y), "$x,$y")
        }
    }

    @Test fun `drawDot on page 2 leaves page 1 version unchanged`() {
        val screen = Screen()
        val before = screen.version
        screen.drawDot(WindowId.PAGE2, 0, 0, 7)
        assertEquals(before, screen.version)
        assertEquals(7, screen.readDot(WindowId.PAGE2, 0, 0))
        assertEquals(0, screen.page1[0, 0])
    }

    @Test fun `drawDot on page 1 bumps the screen version`() {
        val screen = Screen()
        val before = screen.version
        screen.drawDot(WindowId.PAGE1, 1, 1, 7)
        assertEquals(before + 1, screen.version)
    }

    @Test fun `drawDot outside the pane leaves the page untouched`() {
        val screen = Screen()
        screen.drawDot(WindowId.PAGE1, -1, 0, 7)
        screen.drawDot(WindowId.PAGE1, 0, 200, 7)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.page1.pixels)

        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 10, 10, 19, 19)
        screen.drawDot(sub, 10, 10, 6)
        assertEquals(6, screen.page1[10, 10])
        screen.drawDot(sub, 9, 10, 7)
        screen.drawDot(sub, 20, 10, 7)
        assertEquals(0, screen.page1[9, 10])
        assertEquals(0, screen.page1[20, 10])
    }

    @Test fun `fillRect clips to the pane`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 10, 10, 12, 12)
        screen.fillRect(sub, 9, 9, 20, 20, 7)
        assertEquals(7, screen.page1[10, 10])
        assertEquals(7, screen.page1[12, 12])
        assertEquals(0, screen.page1[9, 10])
        assertEquals(0, screen.page1[13, 10])
        assertEquals(9, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `rectangle and line shapes clip to a subwindow's parent buffer`() {
        val screen = Screen()
        val parent = screen.assignWindow(ObjectIndex(0), 0, 0, 9, 9)
        val sub = screen.assignSubwindow(ObjectIndex(0), parent, -5, -5, 14, 14)
        val buffer = screen.pane(parent).buffer
        screen.fillRect(sub, -5, -5, 14, 14, 7)
        assertContentEquals(ByteArray(100) { 7 }, buffer.pixels)
        screen.fillRect(parent, 0, 0, 9, 9, 0)
        screen.hashRect(sub, -5, -5, 14, 14, 5)
        assertEquals(5, buffer[0, 0])
        assertEquals(0, buffer[1, 0])
        assertEquals(5, buffer[9, 9])
        screen.fillRect(parent, 0, 0, 9, 9, 0)
        screen.drawLine(sub, -5, 0, 14, 0, 6)
        for (x in 0..9) assertEquals(6, buffer[x, 0], "x=$x")
        assertEquals(0, buffer[0, 1])
    }

    @Test fun `drawLine draws vertical and steep lines without gaps`() {
        val screen = Screen()
        screen.drawLine(WindowId.PAGE1, 5, 1, 5, 5, 3)
        for (y in 1..5) assertEquals(3, screen.page1[5, y], "y=$y")
        screen.wipe(WindowId.PAGE1, 0)
        screen.drawLine(WindowId.PAGE1, 0, 0, 2, 5, 4)
        val expected = listOf(0 to 0, 0 to 1, 1 to 2, 1 to 3, 2 to 4, 2 to 5)
        for ((x, y) in expected) assertEquals(4, screen.page1[x, y], "$x,$y")
        assertEquals(6, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `drawLine clips to the pane`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 10, 10, 19, 19)
        screen.drawLine(sub, 5, 12, 25, 12, 7)
        for (x in 10..19) assertEquals(7, screen.page1[x, 12], "x=$x")
        assertEquals(0, screen.page1[9, 12])
        assertEquals(0, screen.page1[20, 12])
        assertEquals(10, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `drawLine with far endpoints clips to the page`() {
        val screen = Screen()
        screen.drawLine(WindowId.PAGE1, -1000, 100, 1000, 100, 7)
        for (x in 0..319) assertEquals(7, screen.page1[x, 100], "x=$x")
        assertEquals(320, screen.page1.pixels.count { it != 0.toByte() })
        screen.wipe(WindowId.PAGE1, 0)
        screen.drawLine(WindowId.PAGE1, 100, -1000, 100, 1000, 8)
        for (y in 0..199) assertEquals(8, screen.page1[100, y], "y=$y")
        assertEquals(200, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `drawLine from a point to itself draws one pixel`() {
        val screen = Screen()
        screen.drawLine(WindowId.PAGE1, 2, 3, 2, 3, 7)
        assertEquals(7, screen.page1[2, 3])
        assertEquals(1, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `drawLine draws a diagonal in either direction without overshooting`() {
        val screen = Screen()
        screen.drawLine(WindowId.PAGE1, 3, 3, 1, 1, 4)
        for (i in 1..3) assertEquals(4, screen.page1[i, i])
        assertEquals(0, screen.page1[0, 0])
        assertEquals(0, screen.page1[4, 4])
        assertEquals(0, screen.page1[2, 1])
        assertEquals(0, screen.page1[1, 2])
    }

    @Test fun `drawRect on one point draws that pixel`() {
        val screen = Screen()
        screen.drawRect(WindowId.PAGE1, 3, 4, 3, 4, 9)
        assertEquals(9, screen.page1[3, 4])
        assertEquals(1, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `drawRect accepts reversed coordinates`() {
        val screen = Screen()
        screen.drawRect(WindowId.PAGE1, 5, 4, 2, 1, 9)
        for (y in 0..5) for (x in 1..6) {
            val edge = x in 2..5 && y in 1..4 && (x == 2 || x == 5 || y == 1 || y == 4)
            assertEquals(if (edge) 9 else 0, screen.page1[x, y], "$x,$y")
        }
    }

    @Test fun `fillRect on one point draws that pixel`() {
        val screen = Screen()
        screen.fillRect(WindowId.PAGE1, 2, 2, 2, 2, 6)
        assertEquals(6, screen.page1[2, 2])
        assertEquals(1, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `fillRect accepts reversed coordinates`() {
        val screen = Screen()
        screen.fillRect(WindowId.PAGE1, 5, 2, 2, 3, 8)
        for (y in 1..4) for (x in 1..6) {
            assertEquals(if (x in 2..5 && y in 2..3) 8 else 0, screen.page1[x, y], "$x,$y")
        }
    }

    @Test fun `hashRect draws a checkerboard relative to the pane`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 1, 2, 6, 7)
        screen.hashRect(sub, 2, 3, 5, 6, 5)
        for (py in 1..4) {
            for (px in 1..4) {
                val expected = if (((px + py) and 1) == 0) 5 else 0
                assertEquals(expected, screen.page1[1 + px, 2 + py], "$px,$py")
            }
        }
        assertEquals(8, screen.page1.pixels.count { it != 0.toByte() })
        for (x in 0..7) for (y in 0..7) {
            if (x !in 2..5 || y !in 3..6) assertEquals(0, screen.page1[x, y], "$x,$y")
        }
    }

    @Test fun `hashRect clips to the pane`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 1, 2, 6, 7)
        screen.hashRect(sub, 0, 0, 99, 99, 5)
        for (y in 2..7) for (x in 1..6) {
            val expected = if ((((x - 1) + (y - 2)) and 1) == 0) 5 else 0
            assertEquals(expected, screen.page1[x, y], "$x,$y")
        }
        assertEquals(0, screen.page1[0, 2])
        assertEquals(0, screen.page1[1, 1])
        assertEquals(0, screen.page1[7, 2])
        assertEquals(18, screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `hashRect on one point checks its parity`() {
        val screen = Screen()
        screen.hashRect(WindowId.PAGE1, 2, 2, 2, 2, 5)
        assertEquals(5, screen.page1[2, 2])
        screen.hashRect(WindowId.PAGE1, 3, 2, 3, 2, 6)
        assertEquals(0, screen.page1[3, 2])
    }

    @Test fun `hashRect accepts reversed coordinates`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 1, 2, 6, 7)
        screen.hashRect(sub, 5, 6, 2, 3, 5)
        for (py in 1..4) {
            for (px in 1..4) {
                val expected = if (((px + py) and 1) == 0) 5 else 0
                assertEquals(expected, screen.page1[1 + px, 2 + py], "$px,$py")
            }
        }
        assertEquals(8, screen.page1.pixels.count { it != 0.toByte() })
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

    @Test fun `solidBarGraph picks red, yellow and green and clamps out-of-range values`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        fun draw(value: Int, min: Int, crit: Int, max: Int) = screen.solidBarGraph(
            10, 10, 30, 14, 1, 2, 3, 4, 5, 6, value, min, crit, max,
        )
        draw(10, 0, 20, 200)
        assertEquals(6, p2[11, 11])
        assertEquals(6, p2[12, 11])
        assertEquals(3, p2[13, 11])
        draw(50, 0, 20, 200)
        assertEquals(5, p2[11, 11])
        assertEquals(3, p2[29, 11])
        draw(150, 0, 20, 200)
        assertEquals(4, p2[11, 11])

        screen.wipe(WindowId.PAGE2, 0)
        draw(-5, 0, 20, 200)
        assertEquals(3, p2[11, 11])
        screen.wipe(WindowId.PAGE2, 0)
        draw(500, 0, 20, 200)
        assertEquals(4, p2[11, 11])
        assertEquals(4, p2[29, 13])
    }

    @Test fun `solidBarGraph switches from yellow to green at one third of max`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 66, 0, 20, 200)
        assertEquals(5, p2[11, 11])
        screen.wipe(WindowId.PAGE2, 0)
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 67, 0, 20, 200)
        assertEquals(4, p2[11, 11])
        screen.wipe(WindowId.PAGE2, 0)
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 110, 100, 100, 200)
        assertEquals(4, p2[11, 11])
    }

    @Test fun `solidBarGraph treats the critical value as red and the next value as yellow`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 20, 0, 20, 200)
        assertEquals(6, p2[11, 11])
        screen.wipe(WindowId.PAGE2, 0)
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 21, 0, 20, 200)
        assertEquals(5, p2[11, 11])
    }

    @Test fun `solidBarGraph grows a tiny bar from the minimum value`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        screen.solidBarGraph(10, 10, 13, 14, 1, 2, 3, 4, 5, 6, 1, 0, 0, 100)
        assertEquals(5, p2[11, 12])
        assertEquals(5, p2[12, 12])
        assertEquals(1, p2[10, 14])
        assertEquals(2, p2[13, 10])
    }

    @Test fun `solidBarGraph spans an extreme full-int range without overflowing`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        // 38 * 2^31 / (2^32 - 1) = 19.0000000044, floored to 19, so the fill ends at 11 + 19.
        screen.solidBarGraph(10, 10, 50, 14, 1, 2, 3, 4, 5, 6, 0, Int.MIN_VALUE, 0, Int.MAX_VALUE)
        assertEquals(6, p2[11, 12])
        assertEquals(6, p2[30, 12])
        assertEquals(3, p2[31, 12])
        assertEquals(3, p2[49, 12])
    }

    @Test fun `solidBarGraph compares three times the value as a long`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, Int.MAX_VALUE, 0, 0, Int.MAX_VALUE)
        assertEquals(4, p2[11, 12])
    }

    @Test fun `solidBarGraph rejects a minimum past its maximum without drawing`() {
        val screen = Screen()
        val err = assertFailsWith<VmFault> {
            screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 150, 200, 20, 100)
        }
        assertEquals("solid bar graph min 200 is past max 100", err.message)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.pane(WindowId.PAGE2).buffer.pixels)
    }

    @Test fun `solidBarGraph with zero range draws the background without dividing by zero`() {
        val screen = Screen()
        val p2 = screen.pane(WindowId.PAGE2).buffer
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 50, 100, 40, 100)
        assertEquals(3, p2[11, 11])
        assertEquals(3, p2[29, 13])
        assertEquals(1, p2[10, 14])
        assertEquals(2, p2[30, 10])
    }

    @Test fun `solidBarGraph at minimum draws only background inside`() {
        val screen = Screen()
        screen.solidBarGraph(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 10, 10, 20, 100)
        val p2 = screen.pane(WindowId.PAGE2).buffer
        for (y in 11..13) for (x in 11..29) assertEquals(3, p2[x, y], "$x,$y")
        assertEquals(1, p2[10, 14])
    }

    @Test fun `visibleBitmapRect computes mirrored bounding box clipped to page 1`() {
        val screen = Screen()
        val present = BooleanArray(4 * 4)
        present[0 * 4 + 1] = true
        present[2 * 4 + 3] = true
        val frame = Frame(4, 4, ByteArray(16) { 1 }, present)

        assertContentEquals(intArrayOf(11, 20, 13, 22), screen.visibleBitmapRect(10, 20, NO_MIRROR, frame))
        assertContentEquals(intArrayOf(10, 20, 12, 22), screen.visibleBitmapRect(10, 20, X_MIRROR, frame))
        assertContentEquals(intArrayOf(11, 21, 13, 23), screen.visibleBitmapRect(10, 20, Y_MIRROR, frame))
        assertContentEquals(intArrayOf(10, 21, 12, 23), screen.visibleBitmapRect(10, 20, XY_MIRROR, frame))
        assertNull(screen.visibleBitmapRect(400, 400, NO_MIRROR, frame))
        val empty = Frame(4, 4, ByteArray(16), BooleanArray(16))
        assertNull(screen.visibleBitmapRect(10, 20, NO_MIRROR, empty))
        val clipped = Frame(4, 4, ByteArray(16) { 1 })
        assertContentEquals(intArrayOf(0, 0, 1, 1), screen.visibleBitmapRect(-2, -2, NO_MIRROR, clipped))
        assertContentEquals(intArrayOf(318, 198, 319, 199), screen.visibleBitmapRect(318, 198, NO_MIRROR, clipped))
    }

    @Test fun `visibleBitmapRect treats an extreme offset as offscreen instead of wrapping`() {
        val screen = Screen()
        val frame = Frame(2, 2, ByteArray(4) { 1 })
        assertNull(screen.visibleBitmapRect(Int.MAX_VALUE, 0, NO_MIRROR, frame))
        assertNull(screen.visibleBitmapRect(Int.MAX_VALUE, 0, X_MIRROR, frame))
        assertNull(screen.visibleBitmapRect(0, Int.MAX_VALUE, NO_MIRROR, frame))
    }

    @Test fun `magicField with both fields zero leaves the page untouched`() {
        val screen = Screen()
        screen.wipe(WindowId.PAGE2, 9)
        screen.magicField(p = 0, redfield = 0, yelfield = 0, sparkle = 0)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT) { 9 }, screen.pane(WindowId.PAGE2).buffer.pixels)
    }

    @Test fun `magicField draws red, yellow and combined borders on PAGE2`() {
        val screen = Screen()
        screen.magicField(p = 0, redfield = 1, yelfield = 0, sparkle = -1)
        val p2 = screen.pane(WindowId.PAGE2).buffer
        assertEquals(0x23, p2[184, 2])
        assertEquals(0x23, p2[247, 51])

        screen.magicField(p = 1, redfield = 0, yelfield = 1, sparkle = 2)
        assertEquals(0x39, p2[256, 2])
        screen.magicField(p = 2, redfield = 1, yelfield = 0, sparkle = 0)
        assertEquals(0x23, p2[184, 54])
        screen.magicField(p = 0, redfield = 1, yelfield = 0, sparkle = 5)
        assertEquals(0x28, p2[184, 2])
        screen.magicField(p = 4, redfield = 1, yelfield = 0, sparkle = 0)
        assertEquals(0x23, p2[184, 106])
        screen.magicField(p = 6, redfield = 1, yelfield = 0, sparkle = 1)
        assertEquals(0x24, p2[184, 106])
        screen.magicField(p = 5, redfield = 1, yelfield = 0, sparkle = 0)
        assertEquals(0x23, p2[256, 106])
    }

    @Test fun `visibleBitmapRect mirrors and clips a frame to page 1`() {
        val screen = Screen()
        val present = BooleanArray(4 * 4)
        present[0] = true
        val frame = Frame(4, 4, ByteArray(16) { 1 }, present)
        assertContentEquals(intArrayOf(1, 1, 1, 1), screen.visibleBitmapRect(-2, -2, XY_MIRROR, frame))
        assertNull(screen.visibleBitmapRect(-2, -2, X_MIRROR, frame))
        val partial = BooleanArray(4 * 4)
        partial[0] = true
        partial[15] = true
        val partialFrame = Frame(4, 4, ByteArray(16) { 1 }, partial)
        assertContentEquals(intArrayOf(0, 0, 1, 3), screen.visibleBitmapRect(-2, 0, XY_MIRROR, partialFrame))
    }

    @Test fun `doDots and doIce ignore negative counts and life without waiting`() = runTest {
        val screen = Screen()
        var waits = 0
        val rnd: (Int, Int) -> Int = { lo, _ -> lo }
        val none: (Int) -> Int = { 0 }
        screen.doDots(WindowId.PAGE2, WindowId.PAGE1, 0, 0, 0, 10, -3, 4, 4, none, rnd) { waits += it }
        screen.doDots(WindowId.PAGE2, WindowId.PAGE1, 0, 0, 0, 10, 3, -1, 4, none, rnd) { waits += it }
        screen.doIce(WindowId.PAGE2, WindowId.PAGE1, -3, 10, 1, 4, none, rnd) { waits += it }
        screen.doIce(WindowId.PAGE2, WindowId.PAGE1, 3, 10, 1, -1, none, rnd) { waits += it }
        assertEquals(0, waits)
    }

    @Test fun `doDots and doIce return early without waiting for zero dots, life or gravity`() = runTest {
        val screen = Screen()
        var waits = 0
        val rnd: (Int, Int) -> Int = { lo, _ -> lo }
        val none: (Int) -> Int = { 0 }
        screen.doDots(WindowId.PAGE2, WindowId.PAGE1, 0, 0, 0, 10, 0, 4, 4, none, rnd) { waits += it }
        screen.doDots(WindowId.PAGE2, WindowId.PAGE1, 0, 0, 0, 10, 5, 0, 4, none, rnd) { waits += it }
        screen.doIce(WindowId.PAGE2, WindowId.PAGE1, 0, 10, 1, 4, none, rnd) { waits += it }
        screen.doIce(WindowId.PAGE2, WindowId.PAGE1, 5, 10, 0, 4, none, rnd) { waits += it }
        assertEquals(0, waits)
    }

    @Test fun `magicField masks p and clamps its slot`() {
        val screen = Screen()
        screen.magicField(p = -1, redfield = 1, yelfield = 0, sparkle = 0)
        val p2 = screen.pane(WindowId.PAGE2).buffer
        assertEquals(0x23, p2[256, 106])
        assertEquals(0x23, p2[319, 155])
        assertEquals(0, p2[184, 2])
    }

    @Test fun `magicField draws combined red and yellow borders and readDot reads them`() {
        val screen = Screen()
        screen.magicField(p = 0, redfield = 1, yelfield = 1, sparkle = 0)
        val p2 = screen.pane(WindowId.PAGE2).buffer
        assertEquals(0x23, p2[184, 2])
        assertEquals(0x37, p2[192, 2])
        assertEquals(0x37, p2[184, 51])
        assertEquals(0x23, p2[192, 51])
        assertEquals(0x37, p2[184, 3])
        assertEquals(0x23, p2[247, 3])
        assertEquals(0x23, p2[184, 9])
        assertEquals(0x37, p2[247, 9])
        assertEquals(0x23, screen.readDot(WindowId.PAGE2, 184, 2))
        assertEquals(0, screen.readDot(WindowId.PAGE2, -1, 2))
        assertEquals(0, screen.readDot(WindowId.PAGE1, 184, 2))
    }

    @Test fun `doDots clamps an Int MIN up value without overflow`() = runTest {
        suspend fun trace(upval: Int): Pair<List<Byte>, Int> {
            val screen = Screen()
            var waits = 0
            val rnd: (Int, Int) -> Int = { lo, _ -> lo }
            screen.doDots(
                view = WindowId.PAGE2, scrn = WindowId.PAGE1, expX = 160, expY = 100,
                initialScale = 0, power = 1 shl 10, dotCount = 1, life = 4, upval = upval,
                colorAt = { 1 },
                rnd = rnd,
            ) { waits++ }
            return screen.page1.pixels.toList() to waits
        }
        val extreme = trace(Int.MIN_VALUE)
        val normal = trace(8)
        assertTrue(extreme.first != normal.first)
        assertEquals(200, extreme.second)
        assertEquals(normal.second, extreme.second)
    }

    @Test fun `doIce with maximum magnitude and gravity terminates`() = runTest {
        val none: (Int) -> Int = { 0 }
        val high: (Int, Int) -> Int = { _, hi -> hi }
        for (gravity in listOf(100_000, 1_200_000_000)) {
            val screen = Screen()
            var waits = 0
            screen.doIce(WindowId.PAGE2, WindowId.PAGE1, 1, 0x01FFFFFF, gravity, 4, none, high) { waits += it }
            assertEquals(1, waits, "gravity $gravity")
            assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.page1.pixels, "gravity $gravity")
        }
    }

    @Test fun `doIce honors a nonzero start delay`() = runTest {
        val screen = Screen()
        val waits = mutableListOf<Int>()
        val rnd: (Int, Int) -> Int = { lo, hi -> if (lo == 0 && hi == 2) 2 else lo }
        screen.doIce(
            view = WindowId.PAGE2, scrn = WindowId.PAGE1,
            dotCount = 1, mag = 20, grav = 4, life = 8,
            colorAt = { idx -> if (idx < 4) 1 else 0 }, rnd = rnd,
            waitVblanks = { waits += it },
        )
        assertEquals(List(10) { 1 }, waits)
    }

    @Test fun `doDots caps the particle count at 150`() = runTest {
        val screen = Screen()
        var rndCalls = 0
        screen.doDots(
            view = WindowId.PAGE2, scrn = WindowId.PAGE1,
            expX = 80, expY = 50, initialScale = 0, power = 40,
            dotCount = 1000, life = 4, upval = 4,
            colorAt = { 0 }, rnd = { lo, hi -> rndCalls++; (lo + hi) / 2 },
            waitVblanks = {},
        )
        // Each of the capped 150 dots makes three rnd calls during initialisation.
        assertEquals(150 * 3, rndCalls)
    }

    @Test fun `doIce caps the particle count at 150`() = runTest {
        val screen = Screen()
        var colourCalls = 0
        screen.doIce(
            view = WindowId.PAGE2, scrn = WindowId.PAGE1,
            dotCount = 1000, mag = 20, grav = 4, life = 4,
            colorAt = { colourCalls++; 0 }, rnd = { lo, _ -> lo },
            waitVblanks = {},
        )
        assertEquals(150, colourCalls)
    }

    @Test fun `doDots stops when the palette yields no colour`() = runTest {
        val screen = Screen()
        screen.wipe(WindowId.PAGE1, 5)
        screen.wipe(WindowId.PAGE2, 0)
        val waits = mutableListOf<Int>()
        screen.doDots(
            view = WindowId.PAGE2, scrn = WindowId.PAGE1,
            expX = 80, expY = 50, initialScale = 0, power = 40,
            dotCount = 3, life = 4, upval = 4,
            colorAt = { 0 }, rnd = { lo, hi -> (lo + hi) / 2 },
            waitVblanks = { waits += it },
        )
        assertEquals(listOf(2), waits)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT) { 5 }, screen.page1.pixels)
    }

    @Test fun `doIce stops when the palette yields no colour`() = runTest {
        val screen = Screen()
        screen.wipe(WindowId.PAGE1, 5)
        screen.wipe(WindowId.PAGE2, 0)
        val waits = mutableListOf<Int>()
        screen.doIce(
            view = WindowId.PAGE2, scrn = WindowId.PAGE1,
            dotCount = 3, mag = 20, grav = 4, life = 4,
            colorAt = { 0 }, rnd = { lo, hi -> (lo + hi) / 2 },
            waitVblanks = { waits += it },
        )
        assertEquals(listOf(1), waits)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT) { 5 }, screen.page1.pixels)
    }

    @Test fun `doDots and doIce animate particles and restore background`() = runTest {
        val screen = Screen()
        screen.wipe(WindowId.PAGE1, 5)
        screen.wipe(WindowId.PAGE2, 0)
        val palette = intArrayOf(12, 13, 14, 0, 0, 0, 0, 0)
        var vblanks = 0

        screen.doDots(
            view = WindowId.PAGE2,
            scrn = WindowId.PAGE1,
            expX = 80,
            expY = 50,
            initialScale = 0,
            power = 40,
            dotCount = 10,
            life = 4,
            upval = 4,
            colorAt = { palette.getOrElse(it) { 0 } },
            rnd = { lo, hi -> (lo + hi) / 2 },
            waitVblanks = { vblanks += it },
        )
        // Midpoint rnd exhausts the colour table after two frames, each waiting two vblanks.
        assertEquals(4, vblanks)
        assertEquals(5, screen.page1[80, 50])

        var iceVblanks = 0
        screen.doIce(
            view = WindowId.PAGE2,
            scrn = WindowId.PAGE1,
            dotCount = 8,
            mag = 20,
            grav = 4,
            life = 4,
            colorAt = { palette.getOrElse(it) { 0 } },
            rnd = { lo, hi -> (lo + hi) / 2 },
            waitVblanks = { iceVblanks += it },
        )
        // Midpoint rnd exhausts the colour table after two frames, each waiting one vblank.
        assertEquals(2, iceVblanks)
        assertEquals(5, screen.page1[88, 48])
    }
}
