package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class VariableOpcodesTest {
    private suspend fun eval(autoSize: Int = 16, staticSize: Int = 8, args: List<Int> = emptyList(), body: Asm.() -> Unit): Pair<Vm, Int> {
        val vm = Vm(oneHandler(staticSize = staticSize) { handler(autoSize); body(); end() }, RecordingNatives())
        return vm to vm.runCreate(args = args)
    }

    private suspend fun value(autoSize: Int = 16, staticSize: Int = 8, args: List<Int> = emptyList(), body: Asm.() -> Unit) =
        eval(autoSize, staticSize, args, body).second

    private fun Asm.at(op: Opcode, offset: Int) = op(op).u16(offset)

    @Test fun `a byte load of 0xFF and a word load of 0xFFFF sign-extend, for auto, static and table`() = runTest {
        assertEquals(-1, value { shtc(0xFF).at(SAB, 8).shtc(0).at(LAB, 8) })
        assertEquals(-1, value { intc(0xFFFF).at(SAW, 8).shtc(0).at(LAW, 8) })
        assertEquals(-1, value { shtc(0xFF).at(SSB, 0).shtc(0).at(LSB, 0) })
        assertEquals(-1, value { intc(0xFFFF).at(SSW, 0).shtc(0).at(LSW, 0) })
        assertEquals(-1, value { val t = label(); shtc(0).op(LTBA).target(t).end(); mark(t); u8(0xFF) })
        assertEquals(-1, value { val t = label(); shtc(0).op(LTWA).target(t).end(); mark(t); u16(0xFFFF) })
        assertEquals(0x12345678, value { val t = label(); shtc(4).op(LTDA).target(t).end(); mark(t); u32(0); u32(0x12345678) })
    }

    @Test fun `a store then load round-trips each width, and the stored value stays on the stack`() = runTest {
        assertEquals(0x12345678, value { lngc(0x12345678).at(SAW, 8) })
        assertEquals(0x5678, value { lngc(0x12345678).at(SAW, 8).shtc(0).at(LAW, 8) })
        assertEquals(0x78, value { lngc(0x12345678).at(SAB, 8).shtc(0).at(LAB, 8) })
        assertEquals(0x12345678, value { lngc(0x12345678).at(SAD, 8).shtc(0).at(LAD, 8) })
        assertEquals(0x12345678, value { lngc(0x12345678).at(SSD, 4).shtc(0).at(LSD, 4) })
        assertEquals(0x12345678, value { lngc(0x12345678).at(SSW, 2) })
    }

    @Test fun `AIM multiplies the low 16 bits of the index and adds it to the base beneath`() = runTest {
        assertEquals(110, value { lngc(100).push().lngc(0x30002).op(AIM).u16(5) })
        assertEquals(100, value { lngc(100).push().intc(0x1000).op(AIM).u16(0x20) })
        assertEquals(100 + 0x20000, value { lngc(100).push().intc(0x1000).op(AIS).u8(5) })
    }

    @Test fun `AIM wraps the scaled index to 16 bits`() = runTest {
        assertEquals(100 + 0xFFFE, value { lngc(100).push().lngc(-1).op(AIM).u16(2) })
    }

    @Test fun `SSDA stores a dword at a static array index and leaves the value`() = runTest {
        assertEquals(0x12345678, value { shtc(4).push().lngc(0x12345678).at(SSDA, 0) })
        assertEquals(0x12345678, value { shtc(4).push().lngc(0x12345678).at(SSDA, 0).shtc(0).at(LSD, 4) })
    }

    @Test fun `static array stores treat the index as unsigned`() = runTest {
        assertEquals(
            "1001:103: 1 bytes past the end of a 12-byte region",
            assertFailsWith<VmFault> { value { shtc(0xFFFF).push().shtc(0x41).at(SSBA, 0) } }.message,
        )
        assertEquals(
            "1001:103: 4 bytes past the end of a 12-byte region",
            assertFailsWith<VmFault> { value { shtc(0xFFFF).push().lngc(0x12345678).at(SSDA, 0) } }.message,
        )
    }

    @Test fun `SSBA stores a byte at a static array index and leaves the value`() = runTest {
        assertEquals(0x41, value { shtc(2).push().shtc(0x41).at(SSBA, 0) })
        assertEquals(0x41, value { shtc(2).push().shtc(0x41).at(SSBA, 0).shtc(0).at(LSB, 2) })
    }

    @Test fun `LSDA loads a dword through the static array base`() = runTest {
        assertEquals(0x12345678, value { lngc(0x12345678).at(SSD, 4).shtc(4).at(LSDA, 0) })
    }

    @Test fun `LAWA loads a sign-extended word from an auto array offset`() = runTest {
        assertEquals(-1, value { intc(0xFFFF).at(SAW, 6).shtc(2).at(LAWA, 8) })
    }

    @Test fun `an auto array index is signed, a static one unsigned`() = runTest {
        assertEquals(0x66, value { shtc(0x66).at(SAB, 4).intc(0xFFFF).at(LABA, 3) })
        assertEquals(0x55, value { shtc(0x55).at(SAB, 6).shtc(2).at(LABA, 8) })
        assertEquals(7, value { shtc(7).at(SSB, 1).shtc(1).at(LSBA, 0) })
        assertEquals(0, value { shtc(7).at(SSB, 0).intc(0xFFFF).at(LSBA, 1) })
        assertEquals(
            "1001:5 + 65535 leaves its region",
            assertFailsWith<VmFault> { value { lngc(0xFFFF).push().shtc(0x41).at(SSBA, 1) } }.message,
        )
    }

    @Test fun `static array loads past the instance end return zero for each width`() = runTest {
        assertEquals(0, value { shtc(20).at(LSBA, 0) })
        assertEquals(0, value { lngc(-60).at(LSBA, 0) })
        assertEquals(0, value { lngc(-1).at(LSBA, 0) })
        assertEquals(0, value { shtc(7).at(LSWA, 0) })
        assertEquals(0, value { shtc(8).at(LSDA, 0) })
        assertEquals(0, value { shtc(7).at(LSBA, 2) })
    }

    @Test fun `static array loads at the last valid element and straddling the end`() = runTest {
        assertEquals(0x5A, value { shtc(0x5A).at(SSB, 7).shtc(7).at(LSBA, 0) })
        assertEquals(0, value { shtc(0x5A).at(SSB, 7).shtc(8).at(LSBA, 0) })
        assertEquals(0x1234, value { intc(0x1234).at(SSW, 6).shtc(6).at(LSWA, 0) })
        assertEquals(0, value { intc(0x1234).at(SSW, 6).shtc(7).at(LSWA, 0) })
        assertEquals(0x12345678, value { lngc(0x12345678).at(SSD, 4).shtc(4).at(LSDA, 0) })
        assertEquals(0, value { lngc(0x12345678).at(SSD, 4).shtc(5).at(LSDA, 0) })
    }

    @Test fun `an array store pops the value, writes it at base plus index, and leaves the value`() = runTest {
        assertEquals(0x41, value { shtc(2).push().shtc(0x41).at(SABA, 8) })
        assertEquals(0x41, value { shtc(2).push().shtc(0x41).at(SABA, 8).shtc(0).at(LAB, 6) })
        assertEquals(0x4142, value { shtc(2).push().intc(0x4142).at(SSWA, 0).shtc(2).at(LSWA, 0) })
        assertEquals(-3, value { shtc(4).push().lngc(-3).at(SADA, 12).shtc(4).at(LADA, 12) })
    }

    @Test fun `SAWA stores a word at an indexed auto offset and leaves the value`() = runTest {
        assertEquals(0x4142, value { shtc(2).push().intc(0x4142).at(SAWA, 8) })
        assertEquals(0x4142, value { shtc(2).push().intc(0x4142).at(SAWA, 8).shtc(0).at(LAW, 6) })
    }

    @Test fun `a frame too big for the stack is a fault, not a wrap onto live frames`() = runTest {
        // STACK_SIZE 16384; sp = 16384 - 0xFFF0 - 4 = -49140, and 0x8000 + 16384 = 49152.
        assertEquals(
            "stack offset -49140 is outside the stack in thing",
            assertFailsWith<VmFault> { value(autoSize = 0xFFF0) { shtc(1) } }.message,
        )
        assertEquals(
            "stack offset 49152 is outside the stack in thing",
            assertFailsWith<VmFault> { value { at(LEAA, 0x8000) } }.message,
        )
    }

    @Test fun `this is readable at auto offset 2`() = runTest {
        assertEquals(1, value { at(LAW, 2) })
    }

    @Test fun `an argument is readable at a non-positive auto offset`() = runTest {
        assertEquals(5, value(args = listOf(5, 6)) { at(LAD, 0) })
        assertEquals(6, value(args = listOf(5, 6)) { at(LAD, 0xFFFC) })
    }

    @Test fun `LEAA's pointer, read through memory, sees what SAW stored there`() = runTest {
        val (vm, p) = eval { intc(0x1234).at(SAW, 4).at(LEAA, 4) }
        assertEquals(RegionKind.STACK, vm.memory.kindOf(VmPointer(p)))
        assertEquals(0x1234, vm.memory.u16(VmPointer(p)))
    }

    @Test fun `LESA points at the static the store wrote`() = runTest {
        val (vm, p) = eval { intc(0x4321).at(SSW, 2).at(LESA, 2) }
        assertEquals(RegionKind.INSTANCE, vm.memory.kindOf(VmPointer(p)))
        assertEquals(0x4321, vm.memory.u16(VmPointer(p)))
    }

    @Test fun `LECA and LETA point into the handler's code resource`() = runTest {
        for (op in listOf(LECA, LETA)) {
            val (vm, p) = eval { val t = label(); op(op).target(t).end(); mark(t); u8(0x99) }
            assertEquals(RegionKind.CODE, vm.memory.kindOf(VmPointer(p)))
            assertEquals(0x99, vm.memory.u8(VmPointer(p)))
        }
    }
}
