package dev.pelotasplus.eob3.engine.vm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class MemoryTest {
    @Test fun `a reused region takes the new kind`() {
        val memory = Memory()
        val first = memory.allocate(RegionKind.INSTANCE, 1)
        memory.free(first.region)
        val second = memory.allocate(RegionKind.STACK, 1)
        assertEquals(first.region, second.region)
        assertEquals(RegionKind.STACK, memory.kindOf(second))
    }

    @Test fun `kindOf reports the kind of an allocated region`() {
        val memory = Memory()
        assertEquals(RegionKind.STACK, memory.kindOf(memory.allocate(RegionKind.STACK, 4)))
    }

    @Test fun `u16 on a one-byte region faults`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 1)
        val err = assertFailsWith<VmFault> { memory.u16(p) }
        assertEquals("1000:0: 2 bytes past the end of a 1-byte region", err.message)
    }

    @Test fun `setU8 writes the last byte and faults past the end`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 2)
        memory.setU8(p + 1, 0x7F)
        assertEquals(0x7F, memory.u8(p + 1))
        assertEquals(
            "1000:2: 1 bytes past the end of a 2-byte region",
            assertFailsWith<VmFault> { memory.setU8(p + 2, 1) }.message,
        )
    }

    @Test fun `setU16 that does not fit a one-byte region faults`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 1)
        assertEquals(
            "1000:0: 2 bytes past the end of a 1-byte region",
            assertFailsWith<VmFault> { memory.setU16(p, 0x1234) }.message,
        )
        assertEquals(0, memory.u8(p))
    }

    @Test fun `setU32 that does not fit leaves the region bytes unchanged`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 3)
        memory.setU8(p, 1)
        memory.setU8(p + 1, 2)
        memory.setU8(p + 2, 3)
        assertEquals(
            "1000:0: 4 bytes past the end of a 3-byte region",
            assertFailsWith<VmFault> { memory.setU32(p, 0x11223344) }.message,
        )
        assertEquals(listOf(1, 2, 3), (0..2).map { memory.u8(p + it) })

        val q = memory.allocate(RegionKind.BUFFER, 4)
        for (i in 0..3) memory.setU8(q + i, i + 1)
        assertEquals(
            "1001:1: 4 bytes past the end of a 4-byte region",
            assertFailsWith<VmFault> { memory.setU32(q + 1, 0x11223344) }.message,
        )
        assertEquals(listOf(1, 2, 3, 4), (0..3).map { memory.u8(q + it) })
    }

    @Test fun `u32 on a three-byte region faults for four bytes`() {
        val memory = Memory()
        val q = memory.allocate(RegionKind.BUFFER, 3)
        val err = assertFailsWith<VmFault> { memory.u32(q) }
        assertEquals("1000:0: 4 bytes past the end of a 3-byte region", err.message)
    }

    @Test fun `a byte at the end of a region is addressable`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 1)
        memory.setU8(p, 0x77)
        assertEquals(0x77, memory.u8(p))
        assertEquals(
            "1000:1: 1 bytes past the end of a 1-byte region",
            assertFailsWith<VmFault> { memory.setU8(p + 1, 0) }.message,
        )
    }

    @Test fun `a freed full region is allocated again zeroed`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.INSTANCE, 65536)
        memory.setU8(p + 65535, 0x5A)
        memory.free(p.region)
        val again = memory.allocate(RegionKind.INSTANCE, 65536)
        assertEquals(p.region, again.region)
        assertEquals(0, memory.u8(again + 65535))
    }

    @Test fun `a full 64K allocation can write its last byte`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 65536)
        memory.setU8(p + 65535, 0x5A)
        assertEquals(0x5A, memory.u8(p + 65535))
        assertEquals(
            "1000:ffff: 2 bytes past the end of a 65536-byte region",
            assertFailsWith<VmFault> { memory.setU16(p + 65535, 0) }.message,
        )
    }

    @Test fun `two zero-length allocations get different regions`() {
        val memory = Memory()
        assertNotEquals(
            memory.allocate(RegionKind.BUFFER, 0).region,
            memory.allocate(RegionKind.BUFFER, 0).region,
        )
    }

    @Test fun `kindOf reports low memory at region zero`() {
        assertEquals(RegionKind.LOW_MEMORY, Memory().kindOf(VmPointer(0)))
    }

    @Test fun `u8 faults on an unallocated region`() {
        val err = assertFailsWith<VmFault> { Memory().u8(VmPointer.of(RegionId(7), 0)) }
        assertEquals("7:0: region 7 is not allocated", err.message)
    }

    @Test fun `kindOf faults on an unallocated region`() {
        val err = assertFailsWith<VmFault> { Memory().kindOf(VmPointer.of(RegionId(7), 0)) }
        assertEquals("7:0: region 7 is not allocated", err.message)
    }

    @Test fun `default low memory at 0x100 is zeroed`() {
        assertEquals(0, Memory().u32(VmPointer(0x100)))
    }

    @Test fun `empty low memory cString is empty`() {
        assertEquals("", Memory().cString(VmPointer(0)))
    }

    @Test fun `the last low memory byte is readable`() {
        val low = ByteArray(65536)
        low[65535] = 0xA5.toByte()
        assertEquals(0xA5, Memory(low).u8(VmPointer(65535)))
    }

    @Test fun `low memory must be exactly one region long`() {
        for (size in listOf(10, Memory.REGION_LIMIT - 1, Memory.REGION_LIMIT + 1)) {
            val err = assertFailsWith<IllegalArgumentException> { Memory(ByteArray(size)) }
            assertEquals("low memory is $size bytes, not ${Memory.REGION_LIMIT}", err.message)
        }
    }

    @Test fun `a literal 0x4F0 reads the low-memory word written there`() {
        val low = ByteArray(65536)
        low[0x4F0] = 0x34
        low[0x4F1] = 0x12
        assertEquals(0x1234, Memory(low).u16(VmPointer(0x4F0)))
    }

    @Test fun `low memory setU32 writes little-endian bytes into the shared array`() {
        val low = ByteArray(65536)
        val memory = Memory(low)
        memory.setU32(VmPointer(0x4F0), 0x12345678)
        assertEquals(0x78, low[0x4F0].toInt() and 0xFF)
        assertEquals(0x56, low[0x4F1].toInt() and 0xFF)
        assertEquals(0x34, low[0x4F2].toInt() and 0xFF)
        assertEquals(0x12, low[0x4F3].toInt() and 0xFF)
        assertEquals(0x12345678, memory.u32(VmPointer(0x4F0)))
    }

    @Test fun `low memory setU16 writes little-endian bytes into the shared array`() {
        val low = ByteArray(65536)
        val memory = Memory(low)
        memory.setU16(VmPointer(0x4F0), 0x1234)
        assertEquals(0x34, low[0x4F0].toInt() and 0xFF)
        assertEquals(0x12, low[0x4F1].toInt() and 0xFF)
        assertEquals(0x1234, memory.u16(VmPointer(0x4F0)))
    }

    @Test fun `low memory u32 reads four bytes at an offset`() {
        val low = ByteArray(65536)
        low[0x4F0] = 0x78
        low[0x4F1] = 0x56
        low[0x4F2] = 0x34
        low[0x4F3] = 0x12
        assertEquals(0x12345678, Memory(low).u32(VmPointer(0x4F0)))
    }

    @Test fun `low memory cString reads from an offset`() {
        val low = ByteArray(65536)
        low[0x100] = 'a'.code.toByte()
        low[0x101] = 'b'.code.toByte()
        low[0x102] = 0
        low[0x103] = 'c'.code.toByte()
        assertEquals("ab", Memory(low).cString(VmPointer(0x100)))
        assertEquals("c", Memory(low).cString(VmPointer(0x103)))
    }

    @Test fun `low memory cString stops at the end of the region`() {
        val low = ByteArray(65536)
        low[65535] = 'Z'.code.toByte()
        assertEquals("Z", Memory(low).cString(VmPointer(65535)))
        low[65535] = 0
        assertEquals("", Memory(low).cString(VmPointer(65535)))
    }

    @Test fun `two memories on one low-memory array share it`() {
        val low = ByteArray(65536)
        Memory(low).setU32(VmPointer(0x4F0), 0x7F)
        assertEquals(0x7F, Memory(low).u32(VmPointer(0x4F0)))
    }

    @Test fun `a dword written at the end of a region that does not fit fails loudly`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 6)
        memory.setU32(p + 2, 1)
        assertEquals(
            "1000:3: 4 bytes past the end of a 6-byte region",
            assertFailsWith<VmFault> { memory.setU32(p + 3, 1) }.message,
        )
        assertEquals(
            "1000:6: 1 bytes past the end of a 6-byte region",
            assertFailsWith<VmFault> { memory.u8(p + 6) }.message,
        )
    }

    @Test fun `freed regions are not readable, and their id is reused`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.INSTANCE, 8)
        memory.free(p.region)
        assertEquals(
            "$p: ${p.region} is not allocated",
            assertFailsWith<VmFault> { memory.u8(p) }.message,
        )
        assertEquals(p.region, memory.allocate(RegionKind.INSTANCE, 4).region)
    }

    @Test fun `freed region ids are reused lowest first`() {
        val memory = Memory()
        val a = memory.allocate(RegionKind.INSTANCE, 1)
        val b = memory.allocate(RegionKind.INSTANCE, 1)
        val c = memory.allocate(RegionKind.INSTANCE, 1)
        memory.allocate(RegionKind.INSTANCE, 1)
        assertEquals(0x1000, a.region.value)
        assertEquals(0x1001, b.region.value)
        assertEquals(0x1002, c.region.value)
        memory.free(b.region)
        memory.free(c.region)
        memory.free(a.region)
        assertEquals(a.region, memory.allocate(RegionKind.INSTANCE, 1).region)
        assertEquals(b.region, memory.allocate(RegionKind.INSTANCE, 1).region)
        assertEquals(c.region, memory.allocate(RegionKind.INSTANCE, 1).region)
    }

    @Test fun `freeing a fallback region does not pull lowestFree below the high range`() {
        val memory = Memory()
        val high = memory.allocate(RegionKind.INSTANCE, 1)
        var fallback: RegionId? = null
        repeat(0xFFFD) {
            val p = memory.allocate(RegionKind.INSTANCE, 1)
            if (fallback == null && p.region.value < 0x1000) fallback = p.region
        }
        assertNotNull(fallback)
        memory.free(fallback!!)
        memory.free(high.region)
        assertEquals(high.region, memory.allocate(RegionKind.INSTANCE, 1).region)
    }

    @Test fun `moving a pointer past its region's 64K is a fault, not the next region`() {
        val p = VmPointer.of(RegionId(3), 0xFFF0)
        assertEquals(VmPointer.of(RegionId(3), 0xFFFF), p + 0xF)
        assertEquals("3:fff0 + 16 leaves its region", assertFailsWith<VmFault> { p + 0x10 }.message)
        assertEquals(
            "3:0 + -1 leaves its region",
            assertFailsWith<VmFault> { VmPointer.of(RegionId(3), 0) + -1 }.message,
        )
    }

    @Test fun `VmPointer plus rejects a huge positive move that overflows`() {
        val p = VmPointer.of(RegionId(3), 0xFFF0)
        val err = assertFailsWith<VmFault> { p + Int.MAX_VALUE }
        assertEquals("3:fff0 + 2147483647 leaves its region", err.message)
    }

    @Test fun `VmPointer plus moves backwards within its region and faults below zero`() {
        val p = VmPointer.of(RegionId(3), 5)
        assertEquals(VmPointer.of(RegionId(3), 0), p + -5)
        val err = assertFailsWith<VmFault> { p + -6 }
        assertEquals("3:5 + -6 leaves its region", err.message)
    }

    @Test fun `region 0 cannot be freed`() {
        val err = assertFailsWith<VmFault> { Memory().free(RegionId(0)) }
        assertEquals("low memory cannot be freed", err.message)
    }

    @Test fun `freeing a region twice or an unallocated one is a fault, and a zero-byte region holds nothing`() {
        val memory = Memory()
        val missing = assertFailsWith<VmFault> { memory.free(RegionId(7)) }
        assertEquals("region 7 is not allocated", missing.message)
        val high = assertFailsWith<VmFault> { memory.free(RegionId(65535)) }
        assertEquals("region 65535 is not allocated", high.message)
        val negative = assertFailsWith<VmFault> { memory.free(RegionId(-1)) }
        assertEquals("region -1 is not allocated", negative.message)
        val p = memory.allocate(RegionKind.BUFFER, 0)
        assertEquals(
            "1000:0: 1 bytes past the end of a 0-byte region",
            assertFailsWith<VmFault> { memory.u8(p) }.message,
        )
        memory.free(p.region)
        assertEquals(
            "${p.region} is not allocated",
            assertFailsWith<VmFault> { memory.free(p.region) }.message,
        )
        assertEquals(
            "cannot allocate -1 bytes in one region",
            assertFailsWith<VmFault> { memory.allocate(RegionKind.BUFFER, -1) }.message,
        )
    }

    @Test fun `a region holds at most 64K`() {
        val negative = assertFailsWith<VmFault> { Memory().allocate(RegionKind.BUFFER, -1) }
        assertEquals("cannot allocate -1 bytes in one region", negative.message)
        val tooBig = assertFailsWith<VmFault> { Memory().allocate(RegionKind.BUFFER, 65537) }
        assertEquals("cannot allocate 65537 bytes in one region", tooBig.message)
    }

    @Test fun `a refused allocation does not consume the next region`() {
        val memory = Memory()
        val first = memory.allocate(RegionKind.BUFFER, 1)
        assertEquals(
            "cannot allocate -1 bytes in one region",
            assertFailsWith<VmFault> { memory.allocate(RegionKind.BUFFER, -1) }.message,
        )
        assertEquals(
            "cannot allocate 65537 bytes in one region",
            assertFailsWith<VmFault> { memory.allocate(RegionKind.BUFFER, 65537) }.message,
        )
        val second = memory.allocate(RegionKind.BUFFER, 1)
        assertEquals(first.region.value + 1, second.region.value)
    }

    @Test fun `no region is numbered so that a pointer to it reads as -1`() {
        val memory = Memory()
        repeat(0xFFFE) { memory.allocate(RegionKind.BUFFER, 1) }
        val err = assertFailsWith<VmFault> { memory.allocate(RegionKind.BUFFER, 1) }
        assertEquals("out of regions", err.message)
    }

    @Test fun `unaligned dword write spans four bytes`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 5)
        memory.setU32(p + 1, 0x11223344)
        assertEquals(listOf(0, 0x44, 0x33, 0x22, 0x11), (0 until 5).map { memory.u8(p + it) })
    }

    @Test fun `VmPointer of masks the offset to sixteen bits`() {
        val p = VmPointer.of(RegionId(3), 0x10005)
        assertEquals(RegionId(3), p.region)
        assertEquals(5, p.offset)
        assertEquals(0xFFFF, VmPointer.of(RegionId(3), -1).offset)
    }

    @Test fun `values are little-endian`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 4)
        memory.setU32(p, 0x11223344)
        assertEquals(listOf(0x44, 0x33, 0x22, 0x11), (0 until 4).map { memory.u8(p + it) })
        assertEquals(0x3344, memory.u16(p))
        memory.setU16(p + 1, 0xABCD)
        assertEquals(0xABCD, memory.u16(p + 1))
        assertEquals(listOf(0x44, 0xCD, 0xAB, 0x11), (0 until 4).map { memory.u8(p + it) })
    }

    @Test fun `cString stops at a NUL or the region end and reads empty at a leading NUL`() {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 4)
        memory.setU8(p, 'a'.code)
        memory.setU8(p + 1, 'b'.code)
        memory.setU8(p + 2, 0)
        memory.setU8(p + 3, 'c'.code)
        assertEquals("ab", memory.cString(p))
        assertEquals("", memory.cString(p + 2))
        assertEquals("c", memory.cString(p + 3))

        val q = memory.allocate(RegionKind.BUFFER, 2)
        memory.setU8(q, 'x'.code)
        memory.setU8(q + 1, 'y'.code)
        assertEquals("xy", memory.cString(q))
        assertEquals(
            "1001:2: 1 bytes past the end of a 2-byte region",
            assertFailsWith<VmFault> { memory.cString(q + 2) }.message,
        )
    }

    @Test fun `cString decodes high bytes as latin1`() {
        val memory = Memory()
        memory.setU8(VmPointer(0x100), 0xE9)
        memory.setU8(VmPointer(0x101), 0)
        assertEquals("\u00E9", memory.cString(VmPointer(0x100)))
    }

    @Test fun `u16 and u32 enforce the low-memory end boundary`() {
        val memory = Memory()
        assertEquals(
            "0:ffff: 2 bytes past the end of a 65536-byte region",
            assertFailsWith<VmFault> { memory.u16(VmPointer(0xFFFF)) }.message,
        )
        assertEquals(
            "0:fffd: 4 bytes past the end of a 65536-byte region",
            assertFailsWith<VmFault> { memory.u32(VmPointer(0xFFFD)) }.message,
        )
        memory.setU16(VmPointer(0xFFFE), 0xABCD)
        assertEquals(0xABCD, memory.u16(VmPointer(0xFFFE)))
        memory.setU32(VmPointer(0xFFFC), 0x12345678)
        assertEquals(0x12345678, memory.u32(VmPointer(0xFFFC)))
    }

    @Test fun `load refuses data larger than a region and accepts a full region`() {
        val memory = Memory()
        val tooBig = assertFailsWith<VmFault> { memory.load(RegionKind.CODE, ByteArray(65537)) }
        assertEquals("cannot allocate 65537 bytes in one region", tooBig.message)
        val full = memory.load(RegionKind.BUFFER, ByteArray(65536))
        memory.setU8(full + 65535, 0xAB)
        assertEquals(0xAB, memory.u8(full + 65535))
        val empty = memory.load(RegionKind.CODE, ByteArray(0))
        assertEquals(RegionKind.CODE, memory.kindOf(empty))
        assertEquals(
            "$empty: 1 bytes past the end of a 0-byte region",
            assertFailsWith<VmFault> { memory.u8(empty) }.message,
        )
    }

    @Test fun `a loaded region holds a copy of the bytes`() {
        val memory = Memory()
        val source = byteArrayOf(9, 8, 7)
        val p = memory.load(RegionKind.CODE, source)
        source[0] = 0
        assertEquals(9, memory.u8(p))
        assertNotEquals(RegionId(0), p.region)
    }

    @Test fun `VmPointer toString prints region and offset as hex`() {
        assertEquals("a:1f", VmPointer.of(RegionId(10), 31).toString())
    }

    @Test fun `fresh low memory string at zero is empty`() {
        assertEquals("", Memory().cString(VmPointer(0)))
    }

    @Test fun `memory region limit is 64K`() {
        assertEquals(65536, Memory.REGION_LIMIT)
    }

    @Test fun `uploading zero bytes allocates an empty code region`() {
        val memory = Memory()
        val p = memory.load(RegionKind.CODE, ByteArray(0))
        assertEquals(RegionKind.CODE, memory.kindOf(p))
        assertEquals(
            "1000:0: 1 bytes past the end of a 0-byte region",
            assertFailsWith<VmFault> { memory.u8(p) }.message,
        )
    }

    @Test fun `fresh low memory last byte is zero`() {
        assertEquals(0, Memory().u8(VmPointer(65535)))
    }

    @Test fun `allocate zero bytes twice gives distinct regions`() {
        val memory = Memory()
        val a = memory.allocate(RegionKind.BUFFER, 0)
        val b = memory.allocate(RegionKind.BUFFER, 0)
        assertNotEquals(a.region, b.region)
    }
}
