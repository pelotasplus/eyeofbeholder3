package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * An owner (code 10, object 3) exports `B:mood` at 0, `W:hp` at 2, `L:gold` at 4 and `B:bag` (an
 * array) at 8; with the 4-byte header in front, they sit at 4, 6, 8 and 12 of the owner. The reader
 * (code 11, object 1) imports them at fixup offsets 0, 2, 4 and 6.
 */
class ExternOpcodesTest {
    private val owner = ObjectSpec(
        code = 10, name = "owner", staticSize = 16,
        exports = listOf("B:mood" to "0", "W:hp" to "2", "L:gold" to "4", "B:bag" to "8,8"),
    )

    private suspend fun play(body: Asm.() -> Unit): Pair<Vm, Int> {
        val asm = Asm()
        val create = asm.here
        asm.handler(4)
        asm.body()
        asm.end()
        val reader = ObjectSpec(
            code = 11, name = "reader",
            exports = listOf("M:0" to "$create"),
            imports = listOf("B:mood" to "0,10", "W:hp" to "2,10", "L:gold" to "4,10", "B:bag" to "6,10"),
            body = asm.build(),
        )
        val vm = Vm(syntheticGame(listOf(owner, reader)), RecordingNatives())
        vm.createInstance(ObjectIndex(3), ResourceId(10))
        vm.createInstance(ObjectIndex(1), ResourceId(11))
        return vm to vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
    }

    private suspend fun value(body: Asm.() -> Unit) = play(body).second

    private fun Asm.at(op: Opcode, fixup: Int) = op(op).u16(fixup)

    private fun Vm.ownerAt(offset: Int) = objects[3]!!.memory + offset

    @Test fun `an extern load reads the exporting instance's static, sign-extending narrow values`() = runTest {
        assertEquals(-1, value { shtc(3).push().shtc(0xFF).at(SXB, 0).shtc(3).at(LXB, 0) })
        assertEquals(-1, value { shtc(3).push().intc(0xFFFF).at(SXW, 2).shtc(3).at(LXW, 2) })
        assertEquals(0x12345678, value { shtc(3).push().lngc(0x12345678).at(SXD, 4).shtc(3).at(LXD, 4) })
    }

    @Test fun `an extern store writes the exporting instance's static and leaves the value`() = runTest {
        val (vm, result) = play { shtc(3).push().intc(0x1234).at(SXW, 2) }
        assertEquals(0x1234, result)
        assertEquals(0x1234, vm.memory.u16(vm.ownerAt(6)))
    }

    @Test fun `the object index is the low half of the slot`() = runTest {
        assertEquals(0x77, value { shtc(3).push().shtc(0x77).at(SXB, 0).lngc(0x7FFF0003).at(LXB, 0) })
    }

    @Test fun `SXAS packs the array offset into the high half of the index slot, and the next array access uses it`() = runTest {
        val (vm, result) = play {
            shtc(3).push().shtc(5).op(SXAS)
            push().shtc(0x42).at(SXBA, 6)
            shtc(3).push().shtc(5).op(SXAS).at(LXBA, 6)
        }
        assertEquals(0x42, result)
        assertEquals(0x42, vm.memory.u8(vm.ownerAt(12 + 5)))
        assertEquals(0x50003, value { shtc(3).push().shtc(5).op(SXAS) })
    }

    @Test fun `word array extern store and load use the packed byte offset`() = runTest {
        val (vm, result) = play {
            shtc(3).push().shtc(2).op(SXAS)
            push().intc(0xFFFF).at(SXWA, 6)
            shtc(3).push().shtc(2).op(SXAS).at(LXWA, 6)
        }
        assertEquals(-1, result)
        assertEquals(0xFFFF, vm.memory.u16(vm.ownerAt(12 + 2)))
    }

    @Test fun `dword array extern store and load use the packed byte offset`() = runTest {
        val (vm, result) = play {
            shtc(3).push().shtc(4).op(SXAS)
            push().lngc(0x12345678).at(SXDA, 6)
            shtc(3).push().shtc(4).op(SXAS).at(LXDA, 6)
        }
        assertEquals(0x12345678, result)
        assertEquals(0x12345678, vm.memory.u32(vm.ownerAt(12 + 4)))
    }

    @Test fun `an extern load clamps at the exporting instance's last byte`() = runTest {
        val (vm, result) = play {
            shtc(3).push().shtc(7).op(SXAS)
            push().shtc(0x5A).at(SXBA, 6)
            shtc(3).push().shtc(7).op(SXAS).at(LXBA, 6)
        }
        assertEquals(0x5A, result)
        assertEquals(0x5A, vm.memory.u8(vm.ownerAt(12 + 7)))
        val (_, word) = play {
            shtc(3).push().shtc(7).op(SXAS)
            push().shtc(0x5A).at(SXBA, 6)
            shtc(3).push().shtc(7).op(SXAS).at(LXWA, 6)
        }
        assertEquals(0, word)
    }

    @Test fun `LEXA points at the variable inside the exporting instance`() = runTest {
        val (vm, p) = play { shtc(3).at(LEXA, 4) }
        assertEquals(vm.ownerAt(8), VmPointer(p))
    }

    @Test fun `an extern load or address on an empty slot raises VmFault where it ran`() = runTest {
        assertEquals(
            "extern 0 reaches #9, which is empty at res 11 offset 18 in reader",
            assertFailsWith<VmFault> { value { shtc(9).at(LXB, 0) } }.message,
        )
        assertEquals(
            "extern 4 reaches #9, which is empty at res 11 offset 18 in reader",
            assertFailsWith<VmFault> { value { shtc(9).at(LEXA, 4) } }.message,
        )
    }

    @Test fun `an extern store on an empty slot is dropped, pops the slot and leaves the value`() = runTest {
        assertEquals(15, value { shtc(10).push().intc(0xFFFF).push().shtc(5).at(SXB, 0).op(ADD) })
        assertEquals(0x1234, value { intc(0xFFFF).push().intc(0x1234).at(SXW, 2) })
        assertEquals(0x5A, value { shtc(9).push().shtc(5).op(SXAS).push().shtc(0x5A).at(SXBA, 6) })
    }

    @Test fun `an extern store on an empty slot still needs the import`() = runTest {
        assertEquals(
            "res 11 imports nothing at extern 8",
            assertFailsWith<VmFault> { value { intc(0xFFFF).push().shtc(1).at(SXB, 8) } }.message,
        )
    }

    @Test fun `an extern at an offset the class never imported raises VmFault`() = runTest {
        assertEquals(
            "res 11 imports nothing at extern 8",
            assertFailsWith<VmFault> { value { shtc(3).at(LXB, 8) } }.message,
        )
    }
}
