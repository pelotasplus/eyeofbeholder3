package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Expected values follow 32-bit two's complement arithmetic. */
class ValueOpcodesTest {
    private suspend fun eval(body: Asm.() -> Unit): Int =
        Vm(oneHandler { handler(2); body(); end() }, RecordingNatives()).runCreate()

    private suspend fun binary(left: Int, operator: Opcode, right: Int) = eval { binary(left, operator, right) }

    @Test fun `DIV of -7 by 2 is -3, MOD of -7 by 2 is -1`() = runTest {
        assertEquals(-3, binary(-7, DIV, 2))
        assertEquals(-1, binary(-7, MOD, 2))
        assertEquals(3, binary(7, DIV, 2))
        assertEquals(-3, binary(7, DIV, -2))
    }

    @Test fun `DIV by zero and MIN_VALUE by -1 raise VmFault`() = runTest {
        assertEquals(
            "divide 1 by 0 at res 10 offset 27 in thing",
            assertFailsWith<VmFault> { binary(1, DIV, 0) }.message,
        )
        assertEquals(
            "divide 1 by 0 at res 10 offset 27 in thing",
            assertFailsWith<VmFault> { binary(1, MOD, 0) }.message,
        )
        assertEquals(
            "divide -2147483648 by -1 at res 10 offset 27 in thing",
            assertFailsWith<VmFault> { binary(Int.MIN_VALUE, DIV, -1) }.message,
        )
        assertEquals(
            "divide -2147483648 by -1 at res 10 offset 27 in thing",
            assertFailsWith<VmFault> { binary(Int.MIN_VALUE, MOD, -1) }.message,
        )
    }

    @Test fun `LT compares signed`() = runTest {
        assertEquals(1, binary(-1, LT, 1))
        assertEquals(0, binary(1, LT, -1))
        assertEquals(1, binary(2, LE, 2))
        assertEquals(1, binary(3, GT, -3))
        assertEquals(0, binary(-3, GE, 3))
        assertEquals(1, binary(-3, NE, 3))
        assertEquals(1, binary(-3, EQ, -3))
    }

    @Test fun `SHR of a negative value shifts in zeros`() = runTest {
        assertEquals(0x7FFFFFFF, binary(-1, SHR, 1))
        assertEquals(-2, binary(-1, SHL, 1))
    }

    @Test fun `ADD wraps at 32 bits`() = runTest {
        assertEquals(Int.MIN_VALUE, binary(Int.MAX_VALUE, ADD, 1))
        assertEquals(Int.MAX_VALUE, binary(Int.MIN_VALUE, SUB, 1))
        assertEquals(-6, binary(-2, MUL, 3))
    }

    @Test fun `EXP raises to the power of the low half of the top value`() = runTest {
        assertEquals(1, binary(5, EXP, 0))
        assertEquals(125, binary(5, EXP, 3))
        assertEquals(-8, binary(-2, EXP, 3))
    }

    @Test fun `EXP uses only the low half of the exponent`() = runTest {
        assertEquals(1, binary(5, EXP, 0x10000))
        assertEquals(5, binary(5, EXP, 0x10001))
    }

    @Test fun `bitwise and logical operators`() = runTest {
        assertEquals(0b1000, binary(0b1100, BAND, 0b1010))
        assertEquals(0b1110, binary(0b1100, BOR, 0b1010))
        assertEquals(0b0110, binary(0b1100, XOR, 0b1010))
        assertEquals(-1, eval { lngc(0).op(BNOT) })
        assertEquals(1, eval { lngc(0).op(NOT) })
        assertEquals(0, eval { lngc(0x10000).op(NOT) })
        assertEquals(1, eval { lngc(0x10000).op(SETB) })
        assertEquals(-5, eval { lngc(5).op(NEG) })
        assertEquals(6, eval { lngc(5).op(INC) })
        assertEquals(4, eval { lngc(5).op(DEC) })
    }

    @Test fun `unary ops at Int bounds`() = runTest {
        assertEquals(Int.MIN_VALUE, eval { lngc(Int.MAX_VALUE).op(INC) })
        assertEquals(Int.MAX_VALUE, eval { lngc(Int.MIN_VALUE).op(DEC) })
        assertEquals(Int.MIN_VALUE, eval { lngc(Int.MIN_VALUE).op(NEG) })
        assertEquals(Int.MIN_VALUE, eval { lngc(Int.MAX_VALUE).op(BNOT) })
    }

    @Test fun `SHTC and INTC zero-extend, LNGC loads 32 bits, each overwriting the top slot`() = runTest {
        assertEquals(0xFF, eval { shtc(0xFF) })
        assertEquals(0xFFFF, eval { intc(0xFFFF) })
        assertEquals(-2, eval { lngc(-2) })
        assertEquals(8, eval { shtc(1).push().shtc(2).shtc(7).op(ADD) })
    }

    @Test fun `DUP copies the top into a new slot`() = runTest {
        assertEquals(14, eval { shtc(7).op(DUP).op(ADD) })
    }

    @Test fun `BRT and BRF leave the tested value on the stack`() = runTest {
        assertEquals(1, eval { val l = label(); shtc(1).op(BRT).target(l).shtc(50).mark(l) })
        assertEquals(50, eval { val l = label(); shtc(0).op(BRT).target(l).shtc(50).mark(l) })
        assertEquals(0, eval { val l = label(); shtc(0).op(BRF).target(l).shtc(50).mark(l) })
        assertEquals(50, eval { val l = label(); shtc(1).op(BRF).target(l).shtc(50).mark(l) })
        assertEquals(42, eval { val l = label(); shtc(0).op(BRA).target(l).shtc(50).end().mark(l); shtc(42) })
    }

    @Test fun `CASE picks the matching branch and the default otherwise`() = runTest {
        suspend fun select(value: Int) = eval {
            val one = label(); val two = label(); val other = label(); val done = label()
            lngc(value).op(CASE).u16(2)
            u32(-1).target(one)
            u32(0x10002).target(two)
            target(other)
            mark(one); shtc(11).op(BRA).target(done)
            mark(two); shtc(22).op(BRA).target(done)
            mark(other); op(DUP).op(ADD)
            mark(done)
        }
        assertEquals(11, select(-1))
        assertEquals(22, select(0x10002))
        assertEquals(6, select(3))
    }

    @Test fun `CASE uses the first matching entry`() = runTest {
        val result = eval {
            val one = label(); val two = label(); val other = label(); val done = label()
            lngc(7).op(CASE).u16(2)
            u32(7).target(one)
            u32(7).target(two)
            target(other)
            mark(one); shtc(11).op(BRA).target(done)
            mark(two); shtc(22).op(BRA).target(done)
            mark(other); shtc(33)
            mark(done)
        }
        assertEquals(11, result)
    }

    @Test fun `CASE with no entries takes the default`() = runTest {
        val result = eval {
            val other = label()
            val done = label()
            lngc(5).op(CASE).u16(0).target(other)
            shtc(11).op(BRA).target(done)
            mark(other)
            shtc(22)
            mark(done)
        }
        assertEquals(22, result)
    }

    @Test fun `an opcode past the table raises VmFault`() = runTest {
        assertEquals(
            "opcode 88 at res 10 offset 16 in thing",
            assertFailsWith<VmFault> { eval { u8(88) } }.message,
        )
    }

    // Fault messages pin the byte offset inside the assembled handler.
    @Test fun `reading past the end of the code faults`() = runTest {
        val vm = Vm(oneHandler { handler(2); u8(SHTC.ordinal) }, RecordingNatives())
        val err = assertFailsWith<VmFault> { vm.runCreate() }
        assertEquals("code read past the end at res 10 offset 17 in thing", err.message)
    }

    @Test fun `CASE with a truncated entry or missing default faults`() = runTest {
        val target = Vm(oneHandler { handler(2); lngc(-1).op(CASE).u16(1); u32(-1) }, RecordingNatives())
        val targetErr = assertFailsWith<VmFault> { target.runCreate() }
        assertEquals("code read past the end at res 10 offset 28 in thing", targetErr.message)

        val value = Vm(oneHandler { handler(2); lngc(-1).op(CASE).u16(1); u16(0) }, RecordingNatives())
        val valueErr = assertFailsWith<VmFault> { value.runCreate() }
        assertEquals("code read past the end at res 10 offset 26 in thing", valueErr.message)

        val default = Vm(oneHandler { handler(2); lngc(5).op(CASE).u16(1); u32(-1).u16(0) }, RecordingNatives())
        val defaultErr = assertFailsWith<VmFault> { default.runCreate() }
        assertEquals("code read past the end at res 10 offset 30 in thing", defaultErr.message)
    }

    @Test fun `CALL through a value that names no native raises VmFault`() = runTest {
        val err = assertFailsWith<VmFault> { eval { intc(999).op(CALL).u8(0) } }
        assertEquals("CALL through 999, which is no native at res 10 offset 19 in thing", err.message)
    }
}
