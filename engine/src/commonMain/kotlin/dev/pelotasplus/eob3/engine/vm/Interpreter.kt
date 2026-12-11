package dev.pelotasplus.eob3.engine.vm

/**
 * One handler running.
 *
 * The stack grows down in the VM's stack region, four bytes a slot, and [sp] is the slot on top.
 * The top slot is a working register: constants and loads overwrite it, only PUSH and DUP make a
 * new one, a binary operator pops one and overwrites the next, and stores and tests leave it alone.
 *
 * A frame starts at [fptr]: arguments at `fptr`, `fptr + 4`, …; the object's own index as a word at
 * `fptr - 2`; the handler's automatic variables below that; then the first slot.
 */
internal class Execution(
    private val vm: Vm,
    private val instance: Instance,
    private val handlers: List<Handler>,
    private val index: Int,
    private var fptr: Int,
) {
    private val handler = handlers[index]
    private val slot = handler.slot
    private val code = slot.program.bytes
    private val memory = vm.memory
    private var pc = 0
    private var sp = 0

    suspend fun run(): Int {
        enterFrame(handler.offset)
        while (true) {
            vm.budget.step()
            val at = pc
            val op = Opcode.entries.getOrNull(fetchU8()) ?: fault("opcode ${code[at].toInt() and 0xFF}", at)
            when (op) {
                Opcode.BRT -> branchIf(top != 0)
                Opcode.BRF -> branchIf(top == 0)
                Opcode.BRA -> pc = fetchU16()
                Opcode.CASE -> case()
                Opcode.PUSH -> push(0)
                Opcode.DUP -> push(top)
                Opcode.NOT -> top = if (top == 0) 1 else 0
                Opcode.SETB -> top = if (top != 0) 1 else 0
                Opcode.NEG -> top = -top
                Opcode.ADD -> binary { a, b -> a + b }
                Opcode.SUB -> binary { a, b -> a - b }
                Opcode.MUL -> binary { a, b -> a * b }
                Opcode.DIV -> binary { a, b -> divide(a, b, at) { x, y -> x / y } }
                Opcode.MOD -> binary { a, b -> divide(a, b, at) { x, y -> x % y } }
                Opcode.EXP -> binary { a, b -> power(a, b and 0xFFFF) }
                Opcode.BAND -> binary { a, b -> a and b }
                Opcode.BOR -> binary { a, b -> a or b }
                Opcode.XOR -> binary { a, b -> a xor b }
                Opcode.BNOT -> top = top.inv()
                Opcode.SHL -> binary { a, b -> a shl b }
                Opcode.SHR -> binary { a, b -> a ushr b }
                Opcode.LT -> binary { a, b -> truth(a < b) }
                Opcode.LE -> binary { a, b -> truth(a <= b) }
                Opcode.EQ -> binary { a, b -> truth(a == b) }
                Opcode.NE -> binary { a, b -> truth(a != b) }
                Opcode.GE -> binary { a, b -> truth(a >= b) }
                Opcode.GT -> binary { a, b -> truth(a > b) }
                Opcode.INC -> top += 1
                Opcode.DEC -> top -= 1
                Opcode.SHTC -> top = fetchU8()
                Opcode.INTC -> top = fetchU16()
                Opcode.LNGC -> top = fetchU32()
                Opcode.END -> return top
                else -> fault("opcode $op", at)
            }
        }
    }

    private fun enterFrame(handlerOffset: Int) {
        val autoSize = u16(handlerOffset)
        memory.setU16(stackAt(fptr - 2), instance.index.value)
        sp = fptr - autoSize - 4
        pc = handlerOffset + 2
    }

    private var top: Int
        get() = memory.u32(stackAt(sp))
        set(value) = memory.setU32(stackAt(sp), value)

    private fun push(value: Int) {
        sp -= 4
        top = value
    }

    /** [operation] gets the value below the top first, the top second; its result replaces both. */
    private inline fun binary(operation: (Int, Int) -> Int) {
        val right = top
        sp += 4
        top = operation(top, right)
    }

    private fun branchIf(taken: Boolean) {
        val target = fetchU16()
        if (taken) pc = target
    }

    /** `u16 n`, then n of `(u32 value, u16 target)`, then the default target. */
    private fun case() {
        val value = top
        val count = fetchU16()
        repeat(count) {
            if (fetchU32() == value) {
                pc = u16(pc)
                return
            }
            pc += 2
        }
        pc = u16(pc)
    }

    private inline fun divide(dividend: Int, divisor: Int, at: Int, operation: (Int, Int) -> Int): Int {
        if (divisor == 0 || (dividend == Int.MIN_VALUE && divisor == -1)) fault("divide $dividend by $divisor", at)
        return operation(dividend, divisor)
    }

    private fun power(base: Int, exponent: Int): Int {
        var result = 1
        repeat(exponent) { result *= base }
        return result
    }

    private fun truth(value: Boolean) = if (value) 1 else 0

    private fun stackAt(offset: Int) = VmPointer.of(vm.stack, offset)

    private fun fetchU8(): Int = u8(pc).also { pc += 1 }
    private fun fetchU16(): Int = u16(pc).also { pc += 2 }
    private fun fetchU32(): Int = (u16(pc) or (u16(pc + 2) shl 16)).also { pc += 4 }

    private fun u8(at: Int): Int {
        if (at !in code.indices) fault("code read past the end", at)
        return code[at].toInt() and 0xFF
    }

    private fun u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

    private fun fault(what: String, at: Int): Nothing =
        throw VmFault("$what at ${slot.code} offset $at in ${instance.cls.name}")
}
