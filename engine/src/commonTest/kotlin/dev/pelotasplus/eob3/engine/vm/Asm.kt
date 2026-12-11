package dev.pelotasplus.eob3.engine.vm

/**
 * Builds handlers for a program's body. Branch targets are offsets into the whole code resource,
 * so every position counts from the end of the program's header.
 */
class Asm {
    private val labels = mutableMapOf<Label, Int>()
    private val fixups = mutableListOf<Pair<Int, Label>>()
    private val bytes = mutableListOf<Byte>()

    class Label

    /** Where the next handler starts, as an export's value gives it. */
    val here: Int get() = Program.HEADER_SIZE + bytes.size

    fun handler(autoSize: Int): Int = here.also { u16(autoSize) }

    fun label() = Label()
    fun mark(label: Label) { labels[label] = here }

    fun op(op: Opcode) = apply { u8(op.ordinal) }
    fun u8(v: Int) = apply { bytes += v.toByte() }
    fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
    fun u32(v: Int) = apply { u16(v); u16(v ushr 16) }
    fun target(label: Label) = apply { fixups += bytes.size to label; u16(0) }

    fun push() = op(Opcode.PUSH)
    fun shtc(v: Int) = op(Opcode.SHTC).u8(v)
    fun intc(v: Int) = op(Opcode.INTC).u16(v)
    fun lngc(v: Int) = op(Opcode.LNGC).u32(v)
    fun end() = op(Opcode.END)

    /** [left] op [right]: left first, then a new slot for right, then the operator. */
    fun binary(left: Int, operator: Opcode, right: Int) = lngc(left).push().lngc(right).op(operator)

    fun build(): ByteArray {
        for ((at, label) in fixups) {
            val target = labels[label] ?: error("label never marked")
            bytes[at] = target.toByte()
            bytes[at + 1] = (target ushr 8).toByte()
        }
        return bytes.toByteArray()
    }
}
