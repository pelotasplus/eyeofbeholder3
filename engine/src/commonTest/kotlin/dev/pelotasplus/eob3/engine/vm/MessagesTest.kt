package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A parent class (code 10) in objects 0 and 3, a child (code 11) in object 2, and a caller (code 12) in
 * object 1 whose CREATE handler is the code under test.
 */
class MessagesTest {
    private val natives = listOf("rnd", "beep", "poke")

    private fun parent() = Asm().run {
        val five = handler(2)
        op(LAW).u16(2).push().shtc(100).op(MUL)
        push().op(LAD).u16(0).push().shtc(10).op(MUL).op(ADD)
        push().op(LAD).u16(0xFFFC).op(ADD).end()
        val seven = handler(2)
        op(LAD).u16(0).push().shtc(2).op(MUL).end()
        val eight = handler(2)
        op(LAD).u16(0).op(INC).end()
        ObjectSpec(10, "parent", exports = listOf("M:5" to "$five", "M:7" to "$seven", "M:8" to "$eight"), body = build())
    }

    private fun child() = Asm().run {
        val seven = handler(2)
        shtc(0).push().op(LAD).u16(0).op(PASS).u8(1).push().intc(1000).op(ADD).end()
        val six = handler(2)
        shtc(7).push().shtc(9).op(PASS).u8(1).op(ADD).end()
        ObjectSpec(11, "child", parent = 10, exports = listOf("M:7" to "$seven", "M:6" to "$six"), body = build())
    }

    private suspend fun play(
        nativesAnswer: suspend (NativeCall, String, List<Int>) -> Int = { _, _, _ -> 0 },
        budget: StepBudget = StepBudget {},
        body: Asm.() -> Unit,
    ): Triple<Vm, Int, RecordingNatives> {
        val asm = Asm()
        val create = asm.handler(4)
        asm.body()
        asm.end()
        val caller = ObjectSpec(
            12, "caller", exports = listOf("M:0" to "$create"),
            imports = listOf("C:beep" to "4", "C:poke" to "8"), body = asm.build(),
        )
        val recording = RecordingNatives(nativesAnswer)
        val vm = Vm(syntheticGame(listOf(parent(), child(), caller), natives), recording, budget)
        vm.createInstance(ObjectIndex(0), ResourceId(10))
        vm.createInstance(ObjectIndex(3), ResourceId(10))
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.createInstance(ObjectIndex(1), ResourceId(12))
        return Triple(vm, vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()), recording)
    }

    private suspend fun value(body: Asm.() -> Unit) = play(body = body).second

    private fun Asm.send(argc: Int, message: Int) = op(SEND).u8(argc).u16(message)

    @Test fun `a send runs the target's handler with this and its arguments, and returns its result into the target slot`() = runTest {
        // this * 100 + first * 10 + second, added to the 77 below the target slot.
        assertEquals(77 + 345, value { shtc(77).push().shtc(3).push().shtc(4).push().shtc(5).send(2, 5).op(ADD) })
    }

    @Test fun `a send to -1, to an empty slot, or with no handler returns -1`() = runTest {
        assertEquals(-1, value { intc(0xFFFF).send(0, 5) })
        assertEquals(-1, value { lngc(-1).send(0, 5) })
        assertEquals(-1, value { shtc(9).send(0, 5) })
        assertEquals(-1, value { shtc(3).send(0, 99) })
    }

    @Test fun `a send to a child runs its parent's handler`() = runTest {
        val (vm, _, _) = play { shtc(0) }
        // this=2: 2*100 + 4*10 + 5, parent's M:5
        assertEquals(245, vm.send(ObjectIndex(2), MessageNumber(5), listOf(4, 5)))
    }

    @Test fun `a send from the host lays out arguments as a send from a handler does`() = runTest {
        val (vm, _, _) = play { shtc(0) }
        assertEquals(345, vm.send(ObjectIndex(3), MessageNumber(5), listOf(4, 5)))
    }

    @Test fun `PASS runs the next handler up the chain with the same arguments`() = runTest {
        val (vm, _, _) = play { shtc(0) }
        assertEquals(21 * 2 + 1000, vm.send(ObjectIndex(2), MessageNumber(7), listOf(21)))
    }

    @Test fun `PASS with nothing above leaves the stack as it was`() = runTest {
        val (vm, _, _) = play { shtc(0) }
        assertEquals(16, vm.send(ObjectIndex(2), MessageNumber(6), emptyList()))
    }

    @Test fun `a CALL hands the native its arguments in the order written and overwrites the RCRS slot`() = runTest {
        val (_, result, natives) = play(nativesAnswer = { _, _, _ -> 99 }) {
            shtc(50).push().op(RCRS).u16(4).push().shtc(1).push().shtc(2).op(CALL).u8(2).op(ADD)
        }
        assertEquals(149, result)
        assertEquals(listOf("beep" to listOf(1, 2)), natives.calls)
    }

    @Test fun `RCRS with a fixup the program does not import faults`() = runTest {
        val err = assertFailsWith<VmFault> { value { op(RCRS).u16(99) } }
        assertEquals("res 12 imports no native at 99 at res 12 offset 16 in caller", err.message)
    }

    @Test fun `JSR and RTS return to the caller with the result on top`() = runTest {
        assertEquals(5 + 60, value {
            val sub = label(); val done = label()
            shtc(5).push().shtc(6).op(JSR).target(sub).op(ADD).op(BRA).target(done)
            mark(sub); u16(2); op(LAD).u16(0).push().shtc(10).op(MUL).op(RTS)
            mark(done)
        })
    }

    @Test fun `nested JSR frames return to the right caller`() = runTest {
        val result = value {
            val sub1 = label(); val sub2 = label()
            shtc(100).push().shtc(23)
            op(JSR).target(sub1)
            op(ADD)
            op(END)
            mark(sub1)
            u16(2)
            op(JSR).target(sub2)
            op(INC)
            op(RTS)
            mark(sub2)
            u16(2)
            shtc(23)
            op(RTS)
        }
        assertEquals(124, result)
    }

    @Test fun `RTS with no open JSR raises VmFault`() = runTest {
        val err = assertFailsWith<VmFault> { value { op(RTS) } }
        assertEquals("RTS with no JSR at res 12 offset 16 in caller", err.message)
    }

    @Test fun `SOLE answers -1 for an empty slot, and something true for a live one, slot 0 included`() = runTest {
        assertEquals(-1, value { shtc(9).op(SOLE) })
        assertEquals(1, value { shtc(3).op(SOLE).op(SETB) })
        assertEquals(1, value { shtc(0).op(SOLE).op(SETB) })
        assertEquals(0x10010000, value { shtc(0).op(SOLE) })
    }

    @Test fun `SOLE ignores the high bits of the slot value`() = runTest {
        assertEquals(0x10020000, value { shtc(3).op(SOLE) })
        assertEquals(value { shtc(3).op(SOLE) }, value { lngc(0x10000 or 3).op(SOLE) })
    }

    @Test fun `BRK raises VmFault`() = runTest {
        assertEquals(
            "BRK at res 12 offset 16 in caller",
            assertFailsWith<VmFault> { value { op(BRK) } }.message,
        )
    }

    @Test fun `a native that sends back into the VM nests, and the outer handler resumes after it`() = runTest {
        val (_, result, natives) = play(nativesAnswer = { call, name, args ->
            if (name == "poke") call.send(ObjectIndex(3), MessageNumber(8), args) * 2 else 0
        }) {
            shtc(1).push().op(RCRS).u16(8).push().shtc(7).op(CALL).u8(1).op(ADD)
        }
        assertEquals(1 + (7 + 1) * 2, result)
        assertEquals(listOf("poke" to listOf(7)), natives.calls)
    }

    @Test fun `a step budget that suspends every 10 steps, inside a nested send, resumes to the same result as an unlimited budget`() = runTest {
        val answer: suspend (NativeCall, String, List<Int>) -> Int = { call, name, args ->
            if (name == "poke") call.send(ObjectIndex(2), MessageNumber(7), args) else 0
        }
        val body: Asm.() -> Unit = {
            shtc(1).push().op(RCRS).u16(8).push().shtc(7).op(CALL).u8(1).op(ADD)
            push().op(RCRS).u16(4).push().shtc(3).op(CALL).u8(1).op(ADD)
        }
        var steps = 0
        val (_, slow, slowCalls) = play(answer, StepBudget { if (++steps % 10 == 0) yield() }, body)
        val (_, fast, fastCalls) = play(answer, body = body)
        assertEquals(fast, slow)
        assertEquals(1 + 7 * 2 + 1000, fast)
        assertEquals(fastCalls.calls, slowCalls.calls)
        assertTrue(steps > 20)
    }
}
