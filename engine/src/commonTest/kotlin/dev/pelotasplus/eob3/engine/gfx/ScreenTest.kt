package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScreenTest {
    private val owner = ObjectIndex(5)
    private val screen = Screen()

    @Test fun `page1 is the buffer of page 1's pane`() {
        assertSame(screen.pane(WindowId.PAGE1).buffer, screen.page1)
    }

    @Test fun `both pages start black`() {
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.page1.pixels)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.pane(WindowId.PAGE2).buffer.pixels)
    }

    @Test fun `both pages are 320 by 200`() {
        assertEquals(320, screen.page1.width)
        assertEquals(200, screen.page1.height)
        assertEquals(320, screen.pane(WindowId.PAGE2).buffer.width)
        assertEquals(200, screen.pane(WindowId.PAGE2).buffer.height)
    }

    @Test fun `Bitmap8 fill writes every pixel and bumps the version`() {
        val bmp = Bitmap8(2, 2)
        bmp.fill(9)
        assertContentEquals(ByteArray(4) { 9 }, bmp.pixels)
        assertEquals(1L, bmp.version)
        bmp.fill(3)
        assertEquals(3, bmp[1, 1])
        assertEquals(2L, bmp.version)
    }

    @Test fun `Bitmap8 fill stores the low byte of the colour`() {
        val bmp = Bitmap8(2, 2)
        bmp.fill(0x1FF)
        for (y in 0 until 2) for (x in 0 until 2) assertEquals(0xFF, bmp[x, y], "$x,$y")
        assertEquals(1L, bmp.version)
    }

    @Test fun `a fresh Bitmap8 starts at version zero`() {
        assertEquals(0L, Bitmap8(1, 1).version)
    }

    @Test fun `Bitmap8 rejects zero dimensions and mismatched pixels`() {
        assertEquals("0x2 over 0 bytes", assertFailsWith<IllegalArgumentException> { Bitmap8(0, 2) }.message)
        assertEquals("2x0 over 0 bytes", assertFailsWith<IllegalArgumentException> { Bitmap8(2, 0) }.message)
        assertEquals("2x2 over 3 bytes", assertFailsWith<IllegalArgumentException> { Bitmap8(2, 2, ByteArray(3)) }.message)
    }

    @Test fun `Bitmap8 get and set reject out-of-bounds coordinates`() {
        val bmp = Bitmap8(4, 3)
        assertEquals("(-1,0) out of 4x3", assertFailsWith<IllegalArgumentException> { bmp[-1, 0] }.message)
        assertEquals("(4,0) out of 4x3", assertFailsWith<IllegalArgumentException> { bmp[4, 0] }.message)
        assertEquals("(0,3) out of 4x3", assertFailsWith<IllegalArgumentException> { bmp[0, 3] }.message)
        assertEquals("(4,2) out of 4x3", assertFailsWith<IllegalArgumentException> { bmp[4, 2] = 1 }.message)
        assertEquals("(0,-1) out of 4x3", assertFailsWith<IllegalArgumentException> { bmp[0, -1] = 1 }.message)
        bmp[3, 2] = 7
        assertEquals(7, bmp[3, 2])
        assertEquals(1L, bmp.version)
    }

    @Test fun `release ignores a free number and faults on ids past the pool`() {
        screen.release(WindowId(4))
        val w = screen.assignWindow(owner, 0, 0, 3, 3)
        assertEquals(WindowId(4), w)
        screen.release(w)
        screen.release(w)
        val low = assertFailsWith<VmFault> { screen.release(WindowId(-1)) }
        assertEquals("window -1 is out of range", low.message)
        val high = assertFailsWith<VmFault> { screen.release(WindowId(WindowId.LIMIT)) }
        assertEquals("window ${WindowId.LIMIT} is out of range", high.message)
        assertEquals(WindowId(4), screen.assignWindow(owner, 0, 0, 3, 3))
    }

    @Test fun `releaseOwnedBy skips free slots and reserved windows cannot be released`() {
        val w = screen.assignWindow(owner, 0, 0, 3, 3)
        screen.releaseOwnedBy(ObjectIndex(-1))
        assertEquals(4, screen.pane(w).width)
        val err = assertFailsWith<VmFault> { screen.release(WindowId(2)) }
        assertEquals("window 2 is reserved and cannot be released", err.message)
    }

    @Test fun `the first subwindow after init is 4, and numbers are reused lowest first`() {
        val a = screen.assignSubwindow(owner, WindowId.PAGE2, 0, 0, 9, 9)
        val b = screen.assignSubwindow(owner, WindowId.PAGE1, 0, 0, 9, 9)
        assertEquals(WindowId(4), a)
        assertEquals(WindowId(5), b)
        screen.release(a)
        assertEquals(WindowId(4), screen.assignWindow(owner, 0, 0, 9, 9))
        assertEquals(WindowId(6), screen.assignSubwindow(owner, WindowId.PAGE2, 0, 0, 9, 9))
    }

    @Test fun `a subwindow of page 2 draws into page 2's buffer at its own origin`() {
        val sub = screen.assignSubwindow(owner, WindowId.PAGE2, 10, 20, 29, 39)
        val pane = screen.pane(sub)
        pane.put(0, 0, 7)
        pane.put(19, 19, 8)
        pane.put(20, 0, 9)
        val page2 = screen.pane(WindowId.PAGE2).buffer
        assertSame(page2, pane.buffer)
        assertEquals(7, page2[10, 20])
        assertEquals(8, page2[29, 39])
        assertEquals(0, page2[30, 20])
    }

    @Test fun `a window with a negative origin maps screen points into its buffer`() {
        val window = screen.assignWindow(owner, -5, -5, 5, 5)
        assertEquals(11, screen.pane(window).width)
        assertEquals(0..10, screen.pane(window).visibleXRange())
        assertEquals(0..10, screen.pane(window).visibleYRange())
        screen.drawDot(window, -5, -5, 3)
        screen.drawDot(window, 5, 5, 4)
        screen.drawDot(window, 6, 6, 9)
        val buffer = screen.pane(window).buffer
        assertEquals(3, buffer[0, 0])
        assertEquals(4, buffer[10, 10])
        assertEquals(4, screen.readDot(window, 5, 5))
        assertEquals(0, screen.readDot(window, 6, 6))
    }

    @Test fun `a subwindow extending outside its parent buffer clips to the parent buffer`() {
        val parent = screen.assignWindow(owner, 10, 10, 19, 19)
        val sub = screen.assignSubwindow(owner, parent, 5, 5, 15, 15)
        screen.drawDot(sub, 9, 9, 9)
        screen.drawDot(sub, 10, 10, 7)
        screen.drawDot(sub, 17, 17, 8)
        screen.drawDot(sub, 20, 20, 6)
        val buffer = screen.pane(parent).buffer
        assertContentEquals(ByteArray(100) { if (it == 0) 7 else 0 }, buffer.pixels)
    }

    @Test fun `a window assigned at 100,50 stores its top-left pixel at 0,0 of its buffer`() {
        val w = screen.assignWindow(owner, 100, 50, 149, 79)
        val pane = screen.pane(w)
        assertEquals(50, pane.buffer.width)
        assertEquals(30, pane.buffer.height)
        assertEquals(100, pane.x0)
        assertEquals(50, pane.y0)
        assertEquals(149, pane.x1)
        assertEquals(79, pane.y1)
        pane.put(0, 0, 9)
        assertEquals(9, pane.buffer[0, 0])
        assertEquals(0, screen.page1[100, 50])
    }

    @Test fun `a subwindow of that window lands inside its buffer`() {
        val w = screen.assignWindow(owner, 100, 50, 149, 79)
        val sub = screen.assignSubwindow(owner, w, 110, 60, 119, 69)
        screen.pane(sub).put(0, 0, 5)
        screen.pane(sub).put(9, 9, 6)
        val buffer = screen.pane(w).buffer
        assertSame(buffer, screen.pane(sub).buffer)
        assertEquals(5, buffer[10, 10])
        assertEquals(6, buffer[19, 19])
        assertEquals(2, buffer.pixels.count { it != 0.toByte() })
    }

    @Test fun `a subwindow reaching past its window's buffer draws only inside it`() {
        val w = screen.assignWindow(owner, 100, 50, 109, 59)
        val sub = screen.assignSubwindow(owner, w, 105, 55, 120, 70)
        screen.pane(sub).put(4, 4, 3)
        screen.pane(sub).put(5, 0, 4)
        assertEquals(3, screen.pane(w).buffer[9, 9])
        assertEquals(1, screen.pane(w).buffer.pixels.count { it != 0.toByte() })
    }

    @Test fun `refresh from page 1 to page 2 does not bump the page 1 version`() {
        screen.pane(WindowId.PAGE1).put(1, 1, 7)
        val before = screen.version
        screen.refresh(WindowId.PAGE1, WindowId.PAGE2)
        assertEquals(before, screen.version)
        assertEquals(7, screen.pane(WindowId.PAGE2).buffer[1, 1])
        assertEquals((Screen.WIDTH * Screen.HEIGHT).toLong(), screen.pane(WindowId.PAGE2).buffer.version)
    }

    @Test fun `refresh of page 1 onto itself preserves pixels`() {
        screen.pane(WindowId.PAGE1).put(1, 1, 7)
        screen.pane(WindowId.PAGE1).put(2, 2, 8)
        screen.pane(WindowId.PAGE1).put(318, 198, 9)
        val before = screen.page1.pixels.copyOf()
        val version = screen.page1.version
        screen.refresh(WindowId.PAGE1, WindowId.PAGE1)
        assertContentEquals(before, screen.page1.pixels)
        assertEquals(version + (Screen.WIDTH * Screen.HEIGHT).toLong(), screen.page1.version)
    }

    @Test fun `refresh copies page 2 into page 1 and bumps the version`() {
        val page2 = screen.pane(WindowId.PAGE2)
        page2.put(0, 0, 1)
        page2.put(319, 199, 2)
        val before = screen.version
        screen.refresh(WindowId.PAGE2, WindowId.PAGE1)
        assertEquals(1, screen.page1[0, 0])
        assertEquals(2, screen.page1[319, 199])
        assertEquals(before + Screen.WIDTH * Screen.HEIGHT, screen.version)
    }

    @Test fun `refresh is pane relative and clipped to both panes`() {
        val src = screen.assignSubwindow(owner, WindowId.PAGE2, 10, 10, 13, 11)
        val dst = screen.assignSubwindow(owner, WindowId.PAGE1, 200, 100, 202, 104)
        screen.pane(WindowId.PAGE2).buffer.fill(4)
        screen.refresh(src, dst)
        val written = (0 until 320).flatMap { x -> (0 until 200).map { y -> x to y } }
            .filter { (x, y) -> screen.page1[x, y] != 0 }
        assertEquals((200..202).flatMap { x -> (100..101).map { y -> x to y } }.sortedBy { it.first }, written)
    }

    @Test fun `refresh between overlapping subwindows copies the original pixels`() {
        val w = screen.assignWindow(owner, 0, 0, 9, 9)
        val buffer = screen.pane(w).buffer
        val before = Array(10) { y -> Array(10) { x -> x * 10 + y } }
        for (y in 0 until 10) for (x in 0 until 10) buffer[x, y] = before[y][x]
        val src = screen.assignSubwindow(owner, w, 0, 0, 5, 5)
        val dst = screen.assignSubwindow(owner, w, 2, 2, 7, 7)
        screen.refresh(src, dst)
        for (py in 0..5) for (px in 0..5) assertEquals(before[py][px], buffer[2 + px, 2 + py])
        assertEquals(before[0][0], buffer[0, 0])
    }

    @Test fun `refresh and wipe clamp panes whose edges grew past their buffers`() {
        val screen = Screen()
        val src = screen.assignWindow(owner, 0, 0, 9, 9)
        val dst = screen.assignWindow(owner, 0, 0, 9, 9)
        val srcPane = screen.pane(src)
        val dstPane = screen.pane(dst)
        srcPane.put(5, 5, 7)
        srcPane.x1 = 50_000
        srcPane.y1 = 50_000
        dstPane.x1 = 50_000
        dstPane.y1 = 50_000
        assertEquals(0..9, srcPane.visibleXRange())
        assertEquals(0..9, srcPane.visibleYRange())
        assertTrue(srcPane.contains(9, 9))
        assertFalse(srcPane.contains(10, 9))
        screen.refresh(src, dst)
        assertEquals(7, dstPane.buffer[5, 5])
        assertEquals(0, dstPane.buffer[0, 0])
        screen.wipe(dst, 3)
        assertContentEquals(ByteArray(100) { 3 }, dstPane.buffer.pixels)
    }

    @Test fun `wipe and refresh clamp panes whose left and top edges grew below the buffer`() {
        val screen = Screen()
        val src = screen.assignWindow(owner, 0, 0, 9, 9)
        val dst = screen.assignWindow(owner, 0, 0, 9, 9)
        val srcPane = screen.pane(src)
        val dstPane = screen.pane(dst)
        srcPane.put(0, 0, 7)
        srcPane.put(4, 4, 8)
        srcPane.x0 = -100
        srcPane.y0 = -100
        dstPane.x0 = -95
        dstPane.y0 = -98
        assertEquals(100..109, srcPane.visibleXRange())
        assertEquals(100..109, srcPane.visibleYRange())
        assertEquals(95..104, dstPane.visibleXRange())
        assertEquals(98..107, dstPane.visibleYRange())
        screen.refresh(src, dst)
        assertEquals(7, dstPane.buffer[5, 2])
        assertEquals(8, dstPane.buffer[9, 6])
        assertEquals(0, dstPane.buffer[0, 0])
        screen.wipe(dst, 3)
        assertContentEquals(ByteArray(100) { 3 }, dstPane.buffer.pixels)
    }

    @Test fun `refresh between a subwindow and its page uses pane-relative coordinates`() {
        val screen = Screen()
        val sub = screen.assignSubwindow(owner, WindowId.PAGE1, 10, 10, 19, 19)
        screen.pane(sub).put(5, 5, 7)
        screen.refresh(sub, WindowId.PAGE1)
        assertEquals(7, screen.page1[5, 5])
        assertEquals(0, screen.page1[6, 5])
        assertEquals(7, screen.page1[15, 15])
        screen.pane(WindowId.PAGE1).put(2, 3, 9)
        screen.refresh(WindowId.PAGE1, sub)
        assertEquals(9, screen.page1[12, 13])
        assertEquals(7, screen.page1[15, 15])
    }

    @Test fun `wipe and refresh ignore a pane whose left edge is past its right edge`() {
        val screen = Screen()
        val page = screen.pane(WindowId.PAGE1)
        for (reversed in listOf(
            { p: Pane -> p.x0 = 20; p.x1 = 10 },
            { p: Pane -> p.y0 = 20; p.y1 = 10 },
        )) {
            page.x0 = 0
            page.x1 = Screen.WIDTH - 1
            page.y0 = 0
            page.y1 = Screen.HEIGHT - 1
            reversed(page)
            val before = screen.page1.version
            screen.wipe(WindowId.PAGE1, 7)
            assertEquals(before, screen.page1.version)
            val other = screen.assignWindow(owner, 0, 0, 9, 9)
            val otherVersion = screen.pane(other).buffer.version
            screen.refresh(WindowId.PAGE1, other)
            assertEquals(before, screen.page1.version)
            assertEquals(otherVersion, screen.pane(other).buffer.version)
        }
    }

    @Test fun `a write or wipe on page 1 bumps the version, one on page 2 does not`() {
        val v0 = screen.version
        screen.pane(WindowId.PAGE2).put(1, 1, 3)
        screen.wipe(WindowId.PAGE2, 6)
        assertEquals(v0, screen.version)
        screen.pane(WindowId.PAGE1).put(1, 1, 3)
        val v1 = screen.version
        assertEquals(v0 + 1, v1)
        screen.wipe(WindowId.PAGE1, 2)
        assertEquals(v1 + Screen.WIDTH * Screen.HEIGHT, screen.version)
    }

    @Test fun `wipe fills only the pane`() {
        val sub = screen.assignSubwindow(owner, WindowId.PAGE1, 1, 2, 3, 4)
        screen.wipe(sub, 9)
        assertEquals(9, screen.page1[1, 2])
        assertEquals(9, screen.page1[3, 4])
        assertEquals(9, screen.page1.pixels.count { it == 9.toByte() })
    }

    @Test fun `reset releases windows and clears both pages`() {
        val w = screen.assignWindow(owner, 0, 0, 9, 9)
        screen.pane(WindowId.PAGE1).put(1, 1, 5)
        screen.pane(WindowId.PAGE2).put(2, 2, 6)
        screen.reset()

        assertEquals("$w is not assigned", assertFailsWith<VmFault> { screen.pane(w) }.message)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.page1.pixels)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.pane(WindowId.PAGE2).buffer.pixels)
        assertEquals(WindowId(4), screen.assignWindow(owner, 0, 0, 1, 1))
    }

    @Test fun `reset bumps both page versions`() {
        val page2 = screen.pane(WindowId.PAGE2).buffer
        val v1 = screen.page1.version
        val v2 = page2.version
        screen.reset()
        assertEquals(v1 + 1, screen.page1.version)
        assertEquals(v2 + 1, page2.version)
    }

    @Test fun `wipe of a subwindow outside its parent buffer fills only the clipped part`() {
        val w = screen.assignWindow(owner, 100, 50, 109, 59)
        val sub = screen.assignSubwindow(owner, w, 105, 55, 120, 70)
        screen.wipe(sub, 7)
        val buffer = screen.pane(w).buffer
        assertEquals(7, buffer[5, 5])
        assertEquals(25, buffer.pixels.count { it == 7.toByte() })
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.page1.pixels)
    }

    @Test fun `paneOrNull is null for missing ids and pane read rejects outside points`() {
        assertNull(screen.paneOrNull(WindowId(-1)))
        assertNull(screen.paneOrNull(WindowId(4)))
        assertNull(screen.paneOrNull(WindowId(256)))
        assertEquals(320, screen.paneOrNull(WindowId.PAGE1)!!.width)
        assertEquals(
            "(-1,0) is outside the pane",
            assertFailsWith<IllegalArgumentException> { screen.pane(WindowId.PAGE1).read(-1, 0) }.message,
        )
        assertEquals(
            "(0,200) is outside the pane",
            assertFailsWith<IllegalArgumentException> { screen.pane(WindowId.PAGE1).read(0, 200) }.message,
        )

        val w = screen.assignWindow(owner, 100, 50, 109, 59)
        val sub = screen.assignSubwindow(owner, w, 105, 55, 120, 70)
        screen.pane(w).buffer[5, 5] = 7
        assertEquals(7, screen.pane(sub).read(0, 0))
        assertEquals(
            "(5,0) is outside the pane",
            assertFailsWith<IllegalArgumentException> { screen.pane(sub).read(5, 0) }.message,
        )
    }

    @Test fun `releasing an out-of-range window id fails`() {
        val high = assertFailsWith<VmFault> { screen.release(WindowId(256)) }
        assertEquals("window 256 is out of range", high.message)
        val low = assertFailsWith<VmFault> { screen.release(WindowId(-1)) }
        assertEquals("window -1 is out of range", low.message)
    }

    @Test fun `releasing a free window is a no-op`() {
        screen.release(WindowId(4))
        assertNull(screen.paneOrNull(WindowId(4)))
        assertEquals(WindowId(4), screen.assignWindow(owner, 0, 0, 1, 1))
    }

    @Test fun `a released or never assigned window is a fault`() {
        assertEquals("window 4 is not assigned", assertFailsWith<VmFault> { screen.pane(WindowId(4)) }.message)
        assertEquals("window 2 is not assigned", assertFailsWith<VmFault> { screen.pane(WindowId(2)) }.message)
        assertEquals("window 256 is out of range", assertFailsWith<VmFault> { screen.pane(WindowId(256)) }.message)
        assertEquals("window -1 is out of range", assertFailsWith<VmFault> { screen.pane(WindowId(-1)) }.message)
        val w = screen.assignWindow(owner, 0, 0, 9, 9)
        screen.release(w)
        assertEquals("$w is not assigned", assertFailsWith<VmFault> { screen.pane(w) }.message)
        assertEquals("$w is not assigned", assertFailsWith<VmFault> { screen.wipe(w, 0) }.message)
        assertEquals(
            "$w is not assigned",
            assertFailsWith<VmFault> { screen.assignSubwindow(owner, w, 0, 0, 1, 1) }.message,
        )
    }

    @Test fun `refresh with a released window is a fault`() {
        val w = screen.assignWindow(owner, 0, 0, 9, 9)
        screen.release(w)
        assertEquals("$w is not assigned", assertFailsWith<VmFault> { screen.refresh(w, WindowId.PAGE1) }.message)
        assertEquals("$w is not assigned", assertFailsWith<VmFault> { screen.refresh(WindowId.PAGE1, w) }.message)
    }

    @Test fun `the 257th window is a fault`() {
        val first = screen.assignSubwindow(owner, WindowId.PAGE1, 0, 0, 9, 9)
        repeat(251) { screen.assignSubwindow(owner, WindowId.PAGE1, 0, 0, 9, 9) }
        val err = assertFailsWith<VmFault> { screen.assignWindow(owner, 0, 0, 9, 9) }
        assertEquals("out of windows", err.message)
        screen.release(first)
        assertEquals(first, screen.assignWindow(owner, 0, 0, 9, 9))
        assertEquals(
            "out of windows",
            assertFailsWith<VmFault> { screen.assignSubwindow(owner, WindowId.PAGE1, 0, 0, 9, 9) }.message,
        )
    }

    @Test fun `releaseOwnedBy frees only that owner's windows above page 2`() {
        val other = ObjectIndex(6)
        val mine = screen.assignWindow(owner, 0, 0, 9, 9)
        val mySub = screen.assignSubwindow(owner, mine, 0, 0, 4, 4)
        val theirs = screen.assignSubwindow(other, WindowId.PAGE1, 0, 0, 9, 9)
        screen.releaseOwnedBy(owner)
        assertEquals("$mine is not assigned", assertFailsWith<VmFault> { screen.pane(mine) }.message)
        assertEquals("$mySub is not assigned", assertFailsWith<VmFault> { screen.pane(mySub) }.message)
        screen.pane(theirs)
        screen.pane(WindowId.PAGE1)
        screen.pane(WindowId.PAGE2)
    }

    @Test fun `releaseEntityWindows frees owners below 2000 only`() {
        val entity = screen.assignWindow(ObjectIndex(1999), 0, 0, 9, 9)
        val program = screen.assignWindow(ObjectIndex(2000), 0, 0, 9, 9)
        screen.releaseEntityWindows()
        assertNull(screen.paneOrNull(entity))
        screen.pane(program)
    }

    @Test fun `pages cannot be released`() {
        val page1 = assertFailsWith<VmFault> { screen.release(WindowId.PAGE1) }
        assertEquals("window 0 is a page and cannot be released", page1.message)
        val page2 = assertFailsWith<VmFault> { screen.release(WindowId.PAGE2) }
        assertEquals("window 1 is a page and cannot be released", page2.message)
    }

    @Test fun `a one-pixel window has a one-pixel buffer`() {
        val w = screen.assignWindow(owner, 5, 5, 5, 5)
        val pane = screen.pane(w)
        assertEquals(1, pane.width)
        assertEquals(1, pane.height)
        assertEquals(1, pane.buffer.width)
        assertEquals(1, pane.buffer.height)
    }

    @Test fun `a window with no pixels is a fault`() {
        val err = assertFailsWith<VmFault> { screen.assignWindow(owner, 10, 0, 9, 9) }
        assertEquals("window (10,0)-(9,9) has no pixels", err.message)
    }

    @Test fun `a window whose bottom is above its top is a fault`() {
        val err = assertFailsWith<VmFault> { screen.assignWindow(owner, 10, 10, 20, 9) }
        assertEquals("window (10,10)-(20,9) has no pixels", err.message)
    }

    @Test fun `Pane put outside the pane does not bump its buffer version`() {
        val parent = screen.assignWindow(owner, 10, 10, 19, 19)
        val sub = screen.assignSubwindow(owner, parent, 5, 5, 15, 15)
        val before = screen.pane(parent).buffer.version
        screen.pane(sub).put(-1, 0, 9)
        screen.pane(sub).put(11, 0, 9)
        screen.pane(sub).put(0, 11, 9)
        assertEquals(before, screen.pane(parent).buffer.version)
        screen.pane(sub).put(5, 5, 9)
        assertEquals(before + 1, screen.pane(parent).buffer.version)
    }

    @Test fun `Pane read reports the point outside the pane`() {
        val sub = screen.assignWindow(owner, 10, 20, 19, 29)
        val err = assertFailsWith<IllegalArgumentException> { screen.pane(sub).read(10, 0) }
        assertEquals("(10,0) is outside the pane", err.message)
    }

    @Test fun `visible ranges of a reversed pane are null`() {
        val fresh = Screen()
        val pane = fresh.pane(WindowId.PAGE1)
        pane.x0 = 20
        pane.x1 = 10
        assertNull(pane.visibleXRange())
        assertEquals(0..Screen.HEIGHT - 1, pane.visibleYRange())
        pane.x0 = 0
        pane.x1 = Screen.WIDTH - 1
        pane.y0 = 20
        pane.y1 = 10
        assertEquals(0..Screen.WIDTH - 1, pane.visibleXRange())
        assertNull(pane.visibleYRange())
    }

    @Test fun `Pane read outside its parent buffer is rejected`() {
        val parent = screen.assignWindow(owner, 10, 10, 19, 19)
        val sub = screen.assignSubwindow(owner, parent, 5, 5, 15, 15)
        val err = assertFailsWith<IllegalArgumentException> { screen.pane(sub).read(0, 5) }
        assertEquals("(0,5) is outside the pane", err.message)
    }

    @Test fun `pane faults distinguish out-of-range and free ids`() {
        val out = assertFailsWith<VmFault> { screen.pane(WindowId(WindowId.LIMIT)) }
        assertEquals("window ${WindowId.LIMIT} is out of range", out.message)
        val free = assertFailsWith<VmFault> { screen.pane(WindowId(99)) }
        assertEquals("window 99 is not assigned", free.message)
    }

    @Test fun `a subwindow of a free parent is a fault`() {
        val err = assertFailsWith<VmFault> { screen.assignSubwindow(owner, WindowId(99), 0, 0, 1, 1) }
        assertEquals("window 99 is not assigned", err.message)
    }

    @Test fun `a full-screen window is allowed and one pixel wider is too large`() {
        val full = screen.assignWindow(owner, 0, 0, Screen.WIDTH - 1, Screen.HEIGHT - 1)
        assertEquals(Screen.WIDTH, screen.pane(full).width)
        assertEquals(Screen.HEIGHT, screen.pane(full).height)
        val wide = assertFailsWith<VmFault> { screen.assignWindow(owner, 0, 0, Screen.WIDTH, Screen.HEIGHT - 1) }
        assertEquals("window (0,0)-(${Screen.WIDTH},${Screen.HEIGHT - 1}) is too large", wide.message)
        val sub = assertFailsWith<VmFault> {
            screen.assignSubwindow(owner, WindowId.PAGE1, 0, 0, Screen.WIDTH, Screen.HEIGHT - 1)
        }
        assertEquals("window (0,0)-(${Screen.WIDTH},${Screen.HEIGHT - 1}) is too large", sub.message)
    }

    @Test fun `a window whose size overflows an int is a fault`() {
        val parent = screen.assignWindow(owner, 0, 0, 9, 9)
        val wide = assertFailsWith<VmFault> { screen.assignWindow(owner, Int.MIN_VALUE, 0, Int.MAX_VALUE, 0) }
        assertEquals("window (${Int.MIN_VALUE},0)-(${Int.MAX_VALUE},0) is too large", wide.message)
        val tall = assertFailsWith<VmFault> { screen.assignWindow(owner, 0, Int.MIN_VALUE, 0, Int.MAX_VALUE) }
        assertEquals("window (0,${Int.MIN_VALUE})-(0,${Int.MAX_VALUE}) is too large", tall.message)
        val sub = assertFailsWith<VmFault> {
            screen.assignSubwindow(owner, parent, Int.MIN_VALUE, 0, Int.MAX_VALUE, 0)
        }
        assertEquals("window (${Int.MIN_VALUE},0)-(${Int.MAX_VALUE},0) is too large", sub.message)
        val square = assertFailsWith<VmFault> { screen.assignWindow(owner, 0, 0, 49999, 49999) }
        assertEquals("window (0,0)-(49999,49999) is too large", square.message)
        val subSquare = assertFailsWith<VmFault> { screen.assignSubwindow(owner, parent, 0, 0, 49999, 49999) }
        assertEquals("window (0,0)-(49999,49999) is too large", subSquare.message)
    }

    @Test fun `a subwindow with reversed bounds is a fault`() {
        val parent = screen.assignWindow(owner, 0, 0, 9, 9)
        assertEquals(
            "window (5,5)-(4,6) has no pixels",
            assertFailsWith<VmFault> { screen.assignSubwindow(owner, parent, 5, 5, 4, 6) }.message,
        )
        assertEquals(
            "window (5,5)-(6,4) has no pixels",
            assertFailsWith<VmFault> { screen.assignSubwindow(owner, parent, 5, 5, 6, 4) }.message,
        )
    }

    @Test fun `Bitmap8 rejects negative dimensions`() {
        assertEquals(
            "-1x2 over 0 bytes",
            assertFailsWith<IllegalArgumentException> { Bitmap8(-1, 2, ByteArray(0)) }.message,
        )
        assertEquals(
            "2x-1 over 0 bytes",
            assertFailsWith<IllegalArgumentException> { Bitmap8(2, -1, ByteArray(0)) }.message,
        )
    }

    @Test fun `a new screen starts at version zero`() {
        assertEquals(0L, Screen().version)
    }

    @Test fun `WindowId toString names the window number`() {
        assertEquals("window 5", WindowId(5).toString())
    }

    @Test fun `reserved window three cannot be released but first free window can`() {
        val err = assertFailsWith<VmFault> { screen.release(WindowId(3)) }
        assertEquals("window 3 is reserved and cannot be released", err.message)
        val window = screen.assignWindow(owner, 0, 0, 1, 1)
        assertEquals(WindowId(WindowId.FIRST_FREE), window)
        screen.release(window)
        assertNull(screen.paneOrNull(window))
    }

    @Test fun `a pane width and height include both edges`() {
        val w = screen.assignWindow(owner, 10, 20, 19, 24)
        assertEquals(10, screen.pane(w).width)
        assertEquals(5, screen.pane(w).height)
    }

    @Test fun `window page ids are zero and one`() {
        assertEquals(0, WindowId.PAGE1.value)
        assertEquals(1, WindowId.PAGE2.value)
    }

    @Test fun `filling black still bumps Bitmap8 version`() {
        val bmp = Bitmap8(2, 2)
        bmp.fill(0)
        assertEquals(1L, bmp.version)
    }

    @Test fun `Pane put outside parent buffer leaves version unchanged`() {
        val parent = screen.assignWindow(owner, 10, 10, 19, 19)
        val sub = screen.assignSubwindow(owner, parent, 5, 5, 15, 15)
        val version = screen.pane(parent).buffer.version
        screen.pane(sub).put(10, 0, 7)
        assertEquals(version, screen.pane(parent).buffer.version)
        screen.pane(sub).put(5, 5, 9)
        assertEquals(version + 1, screen.pane(parent).buffer.version)
    }

    @Test fun `visible ranges handle Int extreme pane edges without overflow`() {
        val w = screen.assignWindow(owner, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE + 9, Int.MIN_VALUE + 9)
        val pane = screen.pane(w)
        pane.x1 = Int.MAX_VALUE
        pane.y1 = Int.MAX_VALUE
        assertEquals(0..9, pane.visibleXRange())
        assertEquals(0..9, pane.visibleYRange())
        screen.wipe(w, 7)
        assertContentEquals(ByteArray(100) { 7 }, pane.buffer.pixels)

        val edge = screen.assignWindow(owner, Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        val edgePane = screen.pane(edge)
        edgePane.x0 = -1
        edgePane.y0 = -1
        assertNull(edgePane.visibleXRange())
        assertNull(edgePane.visibleYRange())
        val version = edgePane.buffer.version
        screen.wipe(edge, 7)
        assertEquals(0, edgePane.buffer[0, 0])
        assertEquals(version, edgePane.buffer.version)
    }

    @Test fun `refresh with an offscreen subwindow does not write either pane`() {
        val page = screen.page1
        page.fill(5)
        val version = page.version
        val off = screen.assignSubwindow(owner, WindowId.PAGE1, 400, 0, 409, 9)
        val visible = screen.assignWindow(owner, 0, 0, 9, 9)
        val target = screen.pane(visible).buffer
        target.fill(0)
        val targetVersion = target.version

        screen.refresh(off, visible)
        assertEquals(0, target[0, 0])
        assertEquals(targetVersion, target.version)

        screen.refresh(visible, off)
        assertEquals(version, page.version)
    }
}
