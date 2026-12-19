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
    private val codeRegion = vm.codeRegion(slot.program)
    private var pc = 0
    private var sp = 0

    private class Return(val pc: Int, val sp: Int, val fptr: Int)

    private val returns = mutableListOf<Return>()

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
                Opcode.AIM -> { val scale = fetchU16(); index { (it and 0xFFFF) * scale and 0xFFFF } }
                Opcode.AIS -> { val shift = fetchU8(); index { (it and 0xFFFF) shl shift } }

                Opcode.LTBA -> top = load(table(fetchU16()) + signed16(top), BYTE)
                Opcode.LTWA -> top = load(table(fetchU16()) + signed16(top), WORD)
                Opcode.LTDA -> top = load(table(fetchU16()) + signed16(top), DWORD)
                Opcode.LETA, Opcode.LECA -> top = table(fetchU16()).raw

                Opcode.LAB -> top = load(auto(fetchU16()), BYTE)
                Opcode.LAW -> top = load(auto(fetchU16()), WORD)
                Opcode.LAD -> top = load(auto(fetchU16()), DWORD)
                Opcode.SAB -> store(auto(fetchU16()), BYTE, top)
                Opcode.SAW -> store(auto(fetchU16()), WORD, top)
                Opcode.SAD -> store(auto(fetchU16()), DWORD, top)
                Opcode.LABA -> top = load(auto(fetchU16()) + signed16(top), BYTE)
                Opcode.LAWA -> top = load(auto(fetchU16()) + signed16(top), WORD)
                Opcode.LADA -> top = load(auto(fetchU16()) + signed16(top), DWORD)
                Opcode.SABA -> storeAt(BYTE) { auto(fetchU16()) + signed16(it) }
                Opcode.SAWA -> storeAt(WORD) { auto(fetchU16()) + signed16(it) }
                Opcode.SADA -> storeAt(DWORD) { auto(fetchU16()) + signed16(it) }
                Opcode.LEAA -> top = auto(fetchU16()).raw

                Opcode.LSB -> top = load(static(fetchU16()), BYTE)
                Opcode.LSW -> top = load(static(fetchU16()), WORD)
                Opcode.LSD -> top = load(static(fetchU16()), DWORD)
                Opcode.SSB -> store(static(fetchU16()), BYTE, top)
                Opcode.SSW -> store(static(fetchU16()), WORD, top)
                Opcode.SSD -> store(static(fetchU16()), DWORD, top)
                Opcode.LSBA -> top = loadStaticArray(fetchU16(), top, BYTE)
                Opcode.LSWA -> top = loadStaticArray(fetchU16(), top, WORD)
                Opcode.LSDA -> top = loadStaticArray(fetchU16(), top, DWORD)
                Opcode.SSBA -> storeAt(BYTE) { static(fetchU16()) + (it and 0xFFFF) }
                Opcode.SSWA -> storeAt(WORD) { static(fetchU16()) + (it and 0xFFFF) }
                Opcode.SSDA -> storeAt(DWORD) { static(fetchU16()) + (it and 0xFFFF) }
                Opcode.LESA -> top = static(fetchU16()).raw

                Opcode.LXB -> top = loadExtern(fetchU16(), top, 0, BYTE, at)
                Opcode.LXW -> top = loadExtern(fetchU16(), top, 0, WORD, at)
                Opcode.LXD -> top = loadExtern(fetchU16(), top, 0, DWORD, at)
                Opcode.SXB -> storeExtern(BYTE, fetchU16(), array = false)
                Opcode.SXW -> storeExtern(WORD, fetchU16(), array = false)
                Opcode.SXD -> storeExtern(DWORD, fetchU16(), array = false)
                Opcode.LXBA -> top = loadExtern(fetchU16(), top, top ushr 16, BYTE, at)
                Opcode.LXWA -> top = loadExtern(fetchU16(), top, top ushr 16, WORD, at)
                Opcode.LXDA -> top = loadExtern(fetchU16(), top, top ushr 16, DWORD, at)
                Opcode.SXBA -> storeExtern(BYTE, fetchU16(), array = true)
                Opcode.SXWA -> storeExtern(WORD, fetchU16(), array = true)
                Opcode.SXDA -> storeExtern(DWORD, fetchU16(), array = true)
                Opcode.LEXA -> top = extern(fetchU16(), top, at).raw
                Opcode.SXAS -> { val offset = top and 0xFFFF; sp += 4; top = (top and 0xFFFF) or (offset shl 16) }

                Opcode.RCRS -> top = vm.nativeSlot(nativeAt(fetchU16(), at))
                Opcode.CALL -> {
                    val args = popArgs(fetchU8())
                    val name = vm.nativeName(top) ?: fault("CALL through ${top}, which is no native", at)
                    top = vm.callNative(name, args, sp)
                }
                Opcode.SEND -> {
                    val count = fetchU8()
                    val message = MessageNumber(fetchU16())
                    val base = sp
                    val args = popArgs(count)
                    top = vm.send(base, ObjectIndex(top), message, args)
                }
                Opcode.PASS -> {
                    val count = fetchU8()
                    if (index + 1 < handlers.size) {
                        val base = sp
                        val args = popArgs(count)
                        top = vm.execute(base, instance, handlers, index + 1, args)
                    }
                }
                Opcode.JSR -> {
                    val target = fetchU16()
                    returns += Return(pc, sp, fptr)
                    fptr = sp
                    enterFrame(target)
                }
                Opcode.RTS -> {
                    val result = top
                    val back = returns.removeLastOrNull() ?: fault("RTS with no JSR", at)
                    pc = back.pc
                    sp = back.sp
                    fptr = back.fptr
                    top = result
                }
                Opcode.SOLE -> top = vm.objects.getOrNull(top and 0xFFFF)?.memory?.raw ?: -1
                Opcode.BRK -> fault("BRK", at)

                Opcode.END -> return top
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

    /** The top [count] slots, the deepest first: the order the script wrote them in. */
    private fun popArgs(count: Int): List<Int> {
        val args = List(count) { i -> memory.u32(stackAt(sp + 4 * (count - 1 - i))) }
        sp += 4 * count
        return args
    }

    private fun nativeAt(fixup: Int, at: Int): String =
        slot.nativeFixups[fixup] ?: fault("${slot.code} imports no native at $fixup", at)

    /** Pops an array index, scales it with [scale], and adds it to the base beneath. */
    private inline fun index(scale: (Int) -> Int) {
        val offset = scale(top)
        sp += 4
        top += offset
    }

    /** A variable `offset` bytes below the frame pointer; zero and negative offsets reach the arguments. */
    private fun auto(offset: Int) = stackAt(fptr - signed16(offset))

    private fun static(offset: Int) = instance.memory + slot.staticBase + offset

    private fun table(offset: Int) = VmPointer.of(codeRegion, offset)

    /**
     * The variable this class imported at [fixup], inside the object whose index is the low half of
     * [slotValue]; an array access keeps its offset in the high half.
     */
    private fun extern(fixup: Int, slotValue: Int, at: Int): VmPointer {
        val offset = externOffset(fixup)
        return externOwner(fixup, slotValue, at).memory + offset
    }

    private fun externOffset(fixup: Int): Int =
        slot.externFixups[fixup] ?: throw VmFault("${slot.code} imports nothing at extern $fixup")

    private fun externOwner(fixup: Int, slotValue: Int, at: Int): Instance {
        val target = slotValue and 0xFFFF
        return vm.objects.getOrNull(target) ?: fault("extern $fixup reaches #$target, which is empty", at)
    }

    /**
     * Pops a slot and stores the value on top into the extern variable it names. A store aimed at an
     * empty object, e.g. a party slot holding -1, is dropped.
     */
    private fun storeExtern(width: Int, fixup: Int, array: Boolean) {
        val offset = externOffset(fixup)
        val value = top
        sp += 4
        val slotValue = top
        val owner = vm.objects.getOrNull(slotValue and 0xFFFF)
        if (owner != null) store(owner.memory + offset + (if (array) slotValue ushr 16 else 0), width, value)
        top = value
    }

    /**
     * Reads an extern variable on [slotValue]. Scripts that scan `0..999` (e.g. `dungeon`) read
     * entity fields on non-entity globals whose instance is shorter; return 0 past the instance end.
     */
    private fun loadExtern(fixup: Int, slotValue: Int, extraOffset: Int, width: Int, at: Int): Int {
        val offset = externOffset(fixup)
        val owner = externOwner(fixup, slotValue, at)
        val total = offset + extraOffset
        if (total + width > owner.cls.instanceSize) return 0
        return load(owner.memory + total, width)
    }

    /**
     * Reads a static array element. Like [loadExtern], a script may run a dynamic index past
     * the instance end (e.g. `dungeon.lvlmap` for view rays outside the map); those reads see 0.
     */
    private fun loadStaticArray(field: Int, index: Int, width: Int): Int {
        val total = slot.staticBase + field + (index and 0xFFFF)
        if (total + width > instance.cls.instanceSize) return 0
        return load(instance.memory + total, width)
    }

    private fun load(p: VmPointer, width: Int): Int = when (width) {
        BYTE -> memory.u8(p).toByte().toInt()
        WORD -> memory.u16(p).toShort().toInt()
        else -> memory.u32(p)
    }

    private fun store(p: VmPointer, width: Int, value: Int) = when (width) {
        BYTE -> memory.setU8(p, value)
        WORD -> memory.setU16(p, value)
        else -> memory.setU32(p, value)
    }

    /** Pops the value, finds where it goes from the index beneath, and leaves the value in its place. */
    private inline fun storeAt(width: Int, where: (index: Int) -> VmPointer) {
        val value = top
        sp += 4
        store(where(top), width, value)
        top = value
    }

    private fun signed16(value: Int) = value.toShort().toInt()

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

    private fun stackAt(offset: Int): VmPointer {
        if (offset !in 0 until Vm.STACK_SIZE) throw VmFault("stack offset $offset is outside the stack in ${instance.cls.name}")
        return VmPointer.of(vm.stack, offset)
    }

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

    private companion object {
        const val BYTE = 1
        const val WORD = 2
        const val DWORD = 4
    }
}
