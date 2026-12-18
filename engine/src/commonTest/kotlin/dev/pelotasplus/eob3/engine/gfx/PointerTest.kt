package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PointerTest {
    private fun singleFrameShape(colour: Int = 7): ByteArray {
        // 2x2 frame: colour at (0,0), colour 9 at (1,1), uncovered elsewhere
        val frame = Le()
            .u16(2).u16(2)
            .u8(0).u16(0 or 0x8000).u8(1).u8(2).u8(0).u8(colour)
            .u8(1).u16(1 or 0x8000).u8(1).u8(2).u8(0).u8(9)
            .u8(0xFF)
            .toByteArray()
        val total = 10 + frame.size
        return Le().u32(total.toLong()).u16(1).u32(10L).bytes(frame).toByteArray()
    }

    private fun pointerRes(): ResFile = ResFile(SyntheticRes.build(mapOf(10 to singleFrameShape())))

    @Test fun `the pointer is drawn at its hot spot over a copy of page 1, not into it`() {
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, hotX = 1, hotY = 1)
        pointer.show()

        val out = pointer.composite(page, 5, 5)
        assertEquals(7, out[4, 4])
        assertEquals(1, out[5, 4])
        assertEquals(1, out[4, 5])
        assertEquals(9, out[5, 5])
        assertEquals(1, page[4, 4])
        assertEquals(1, page[5, 5])
    }

    private fun twoFramePointer(): ByteArray {
        fun frame(colour: Int) = Le()
            .u16(2).u16(2)
            .u8(0).u16(0 or 0x8000).u8(1).u8(2).u8(0).u8(colour)
            .u8(0xFF)
            .toByteArray()
        val frame0 = frame(7)
        val frame1 = frame(5)
        val total = 14 + frame0.size + frame1.size
        return Le().u32(total.toLong()).u16(2).u32(14L).u32((14 + frame0.size).toLong())
            .bytes(frame0).bytes(frame1).toByteArray()
    }

    @Test fun `setting another frame of the same table draws that frame`() {
        val res = ResFile(SyntheticRes.build(mapOf(10 to twoFramePointer())))
        val page = Bitmap8(4, 4)
        page.fill(1)
        val pointer = Pointer(res)
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.set(ResourceId(10), 1, 0, 0)
        pointer.show()
        assertEquals(5, pointer.composite(page, 0, 0)[0, 0])
    }

    @Test fun `a shown pointer with no frame composites an independent copy of the page`() {
        val page = Bitmap8(2, 2)
        page.fill(4)
        val pointer = Pointer(pointerRes())
        pointer.show()
        assertFalse(pointer.visible)
        val out = pointer.composite(page, 1, 1)
        assertContentEquals(page.pixels, out.pixels)
        out[0, 0] = 9
        assertEquals(4, page[0, 0])
    }

    @Test fun `a hidden pointer with a sprite composites an independent copy of the page`() {
        val page = Bitmap8(2, 2)
        page.fill(3)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        assertFalse(pointer.visible)
        val out = pointer.composite(page, 0, 0)
        assertContentEquals(page.pixels, out.pixels)
        out[0, 0] = 7
        assertEquals(3, page[0, 0])
    }

    @Test fun `an early hide is counted once a frame is set`() {
        val pointer = Pointer(pointerRes())
        pointer.hide()
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        assertFalse(pointer.visible)
        pointer.show()
        assertTrue(pointer.visible)
    }

    @Test fun `setting the same pointer table again updates the hot spot`() {
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.set(ResourceId(10), 0, 1, 1)
        pointer.show()
        assertEquals(7, pointer.composite(page, 5, 5)[4, 4])
    }

    @Test fun `setting a different pointer table reloads its frames`() {
        val res = ResFile(SyntheticRes.build(mapOf(10 to singleFrameShape(), 11 to singleFrameShape(5))))
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(res)
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        pointer.set(ResourceId(11), 0, 1, 1)
        val out = pointer.composite(page, 5, 5)
        assertEquals(5, out[4, 4])
        assertEquals(1, out[5, 4])
    }

    @Test fun `show and hide bump the pointer version`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        val before = pointer.version
        pointer.show()
        assertEquals(before + 1, pointer.version)
        val shown = pointer.version
        pointer.hide()
        assertEquals(shown + 1, pointer.version)
    }

    @Test fun `show while already visible does not bump the version`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        val version = pointer.version
        pointer.show()
        assertEquals(version, pointer.version)
        assertTrue(pointer.visible)
    }

    @Test fun `a new pointer is not visible`() {
        assertFalse(Pointer(pointerRes()).visible)
    }

    @Test fun `hidden twice needs two shows`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        assertTrue(pointer.visible)

        pointer.hide()
        pointer.hide()
        assertFalse(pointer.visible)

        pointer.show()
        assertFalse(pointer.visible)

        pointer.show()
        assertTrue(pointer.visible)
    }

    @Test fun `shown twice then hidden once is hidden`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        pointer.show()
        assertTrue(pointer.visible)

        pointer.hide()
        assertFalse(pointer.visible)
    }

    @Test fun `setting a pointer from a missing resource is a VM fault`() {
        val pointer = Pointer(pointerRes())
        val err = assertFailsWith<VmFault> { pointer.set(ResourceId(99), 0, 0, 0) }
        assertEquals("res 99 does not exist", err.message)
        val frameErr = assertFailsWith<VmFault> { pointer.set(ResourceId(10), 1, 0, 0) }
        assertEquals("pointer frame 1 out of bounds for res 10", frameErr.message)
        val negativeErr = assertFailsWith<VmFault> { pointer.set(ResourceId(10), -1, 0, 0) }
        assertEquals("pointer frame -1 out of bounds for res 10", negativeErr.message)
    }

    @Test fun `a failed pointer frame keeps the previous frame`() {
        val page = Bitmap8(2, 2)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        val version = pointer.version
        assertEquals(
            "pointer frame 5 out of bounds for res 10",
            assertFailsWith<VmFault> { pointer.set(ResourceId(10), 5, 1, 1) }.message,
        )
        assertEquals(version, pointer.version)
        pointer.show()
        assertEquals(7, pointer.composite(page, 0, 0)[0, 0])
    }

    @Test fun `a failed set from another table keeps the previous frame`() {
        val bytes = SyntheticRes.build(mapOf(10 to singleFrameShape(), 11 to singleFrameShape(5)))
        val res = ResFile(bytes)
        val page = Bitmap8(4, 4)
        page.fill(1)
        val pointer = Pointer(res)
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        val version = pointer.version
        assertEquals(
            "pointer frame 5 out of bounds for res 11",
            assertFailsWith<VmFault> { pointer.set(ResourceId(11), 5, 1, 1) }.message,
        )
        assertEquals(version, pointer.version)
        assertEquals(7, pointer.composite(page, 0, 0)[0, 0])

        // entry header 12 + pointer header 10 (size, count, offset) + frame bytes before its colour 10.
        val at = res.entries().single { it.id == 11 }.offset
        bytes[at + 12 + 10 + 10] = 6
        pointer.set(ResourceId(11), 0, 0, 0)
        assertEquals(6, pointer.composite(page, 0, 0)[0, 0])
    }

    @Test fun `a malformed new pointer table keeps the previous pointer`() {
        val malformed = byteArrayOf(1, 2, 3)
        val res = ResFile(SyntheticRes.build(mapOf(10 to singleFrameShape(), 11 to malformed)))
        val page = Bitmap8(4, 4)
        page.fill(1)
        val pointer = Pointer(res)
        pointer.set(ResourceId(10), 0, hotX = 0, hotY = 0)
        pointer.show()
        val version = pointer.version
        assertEquals(
            "bitmap: needs 4 bytes at 0, has 3",
            assertFailsWith<ResFormatException> { pointer.set(ResourceId(11), 0, hotX = 2, hotY = 2) }.message,
        )
        assertEquals(version, pointer.version)
        assertEquals(7, pointer.composite(page, 0, 0)[0, 0])
    }

    @Test fun `the pointer is clipped at the screen edges`() {
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, hotX = 1, hotY = 1)
        pointer.show()

        val topLeft = pointer.composite(page, 0, 0)
        assertEquals(9, topLeft[0, 0])
        assertEquals(1, topLeft[1, 1])
        val bottomRight = pointer.composite(page, 9, 9)
        assertEquals(7, bottomRight[8, 8])
        assertEquals(9, bottomRight[9, 9])
    }

    @Test fun `the pointer is clipped at the right and bottom edges`() {
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, hotX = 0, hotY = 0)
        pointer.show()
        val out = pointer.composite(page, 9, 9)
        assertEquals(7, out[9, 9])
        assertEquals(1, out[8, 8])
        assertEquals(1, out[0, 0])
    }

    @Test fun `a pointer fully outside the screen leaves the page unchanged`() {
        val page = Bitmap8(10, 10)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.show()
        for ((hotX, hotY) in listOf(15 to 15, -15 to 0, 0 to -15)) {
            pointer.set(ResourceId(10), 0, hotX = hotX, hotY = hotY)
            for ((x, y) in listOf(0 to 0, 9 to 9, 1 to 9, 9 to 1)) {
                assertContentEquals(page.pixels, pointer.composite(page, x, y).pixels)
            }
        }
    }

    @Test fun `an extreme hot spot and coordinate clip instead of wrapping onto the page`() {
        val page = Bitmap8(4, 4)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.show()
        for ((hotX, hotY, x, y) in listOf(
            listOf(Int.MIN_VALUE, 0, Int.MAX_VALUE, 0),
            listOf(0, Int.MIN_VALUE, 0, Int.MAX_VALUE),
        )) {
            pointer.set(ResourceId(10), 0, hotX = hotX, hotY = hotY)
            assertContentEquals(page.pixels, pointer.composite(page, x, y).pixels)
        }
    }

    @Test fun `a frameless composite keeps the page size and starts a fresh version`() {
        val page = Bitmap8(10, 7)
        page.fill(2)
        val pointer = Pointer(pointerRes())
        pointer.show()
        val out = pointer.composite(page, 3, 4)
        assertEquals(10, out.width)
        assertEquals(7, out.height)
        assertEquals(0, out.version)
        assertContentEquals(page.pixels, out.pixels)
    }

    @Test fun `setWait stores the wait pointer without changing visibility or frame`() {
        val page = Bitmap8(4, 4)
        page.fill(1)
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        assertEquals(-1, pointer.waitNumber)
        val version = pointer.version
        pointer.setWait(3, 10, 20)
        assertEquals(version, pointer.version)
        assertEquals(3, pointer.waitNumber)
        assertEquals(10, pointer.waitHotX)
        assertEquals(20, pointer.waitHotY)
        assertEquals(7, pointer.composite(page, 0, 0)[0, 0])
        pointer.setWait(-1, 0, 0)
        assertEquals(version, pointer.version)
        assertEquals(-1, pointer.waitNumber)
        assertTrue(pointer.visible)
    }

    @Test fun `reset hides it at -1`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.setWait(3, 10, 20)
        pointer.show()
        assertTrue(pointer.visible)

        val before = pointer.version
        pointer.reset()
        assertEquals(before + 1, pointer.version)
        assertFalse(pointer.visible)
        assertEquals(-1, pointer.waitNumber)
        assertEquals(0, pointer.waitHotX)
        assertEquals(0, pointer.waitHotY)
        pointer.set(ResourceId(10), 0, 0, 0)
        assertFalse(pointer.visible)
        pointer.show()
        assertTrue(pointer.visible)
    }

    @Test fun `reset on a visible pointer hides it and bumps version`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        assertTrue(pointer.visible)
        val before = pointer.version
        pointer.reset()
        assertEquals(before + 1, pointer.version)
        assertFalse(pointer.visible)
    }

    @Test fun `a fresh pointer starts at version zero`() {
        assertEquals(0L, Pointer(pointerRes()).version)
    }

    @Test fun `frameless composite of a one pixel page is one pixel`() {
        val page = Bitmap8(1, 1)
        page.fill(3)
        val out = Pointer(pointerRes()).composite(page, 0, 0)
        assertEquals(1, out.width)
        assertEquals(1, out.height)
        assertEquals(3, out[0, 0])
    }

    @Test fun `hide hides a shown pointer and show brings it back`() {
        val pointer = Pointer(pointerRes())
        pointer.set(ResourceId(10), 0, 0, 0)
        pointer.show()
        assertTrue(pointer.visible)
        pointer.hide()
        assertFalse(pointer.visible)
        pointer.show()
        assertTrue(pointer.visible)
    }
}
