package dev.pelotasplus.eob3.engine.res

/** Little-endian bytes built by hand, so a test can spell out a file and the answer it must give. */
class Le {
    private val out = ArrayList<Byte>()
    val size: Int get() = out.size

    fun u8(v: Int) = apply { out.add(v.toByte()) }
    fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
    fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()); u16((v ushr 16 and 0xFFFF).toInt()) }
    fun bytes(vararg b: Int) = apply { b.forEach { u8(it) } }
    fun bytes(b: ByteArray) = apply { b.forEach { out.add(it) } }
    fun latin1(s: String) = apply { s.forEach { u8(it.code) } }
    fun toByteArray(): ByteArray = out.toByteArray()
}

fun ByteArray.putU16(at: Int, v: Int) {
    this[at] = v.toByte()
    this[at + 1] = (v ushr 8).toByte()
}

fun ByteArray.putU32(at: Int, v: Long) {
    putU16(at, (v and 0xFFFF).toInt())
    putU16(at + 2, (v ushr 16 and 0xFFFF).toInt())
}

/** A dictionary with every pair in the first of [modulus] chains. */
fun dictionary(pairs: List<Pair<String, String>>, modulus: Int = 1): ByteArray {
    val le = Le().u16(modulus)
    repeat(modulus) { i -> le.u32(if (i == 0) 2L + modulus * 4 else 0L) }
    for ((k, v) in pairs) {
        le.u16(k.length + 1).latin1(k).u8(0)
        le.u16(v.length + 1).latin1(v).u8(0)
    }
    return le.u16(0).u16(0).toByteArray()
}

/** A resource file with one directory block straight after the header. */
object SyntheticRes {
    const val BLOCK_AT = ResFile.HEADER_SIZE

    fun slotOffsetAt(slot: Int) = BLOCK_AT + 4 + ResFile.SLOTS_PER_BLOCK + slot * 4

    fun build(resources: Map<Int, ByteArray>): ByteArray {
        val entriesAt = BLOCK_AT + ResFile.BLOCK_SIZE
        val offsets = mutableMapOf<Int, Int>()
        val body = Le()
        for ((id, payload) in resources.entries.sortedBy { it.key }) {
            require(id < ResFile.SLOTS_PER_BLOCK)
            offsets[id] = entriesAt + body.size
            body.u32(0).u32(0).u32(payload.size.toLong()).bytes(payload)
        }
        val file = Le().latin1("AESOP/16 V1.00").bytes(0, 0)
            .u32((entriesAt + body.size).toLong()).u32(0).u32(BLOCK_AT.toLong()).u32(0).u32(0)
            .u32(0)
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u8(if (slot in offsets) 0 else 1) }
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u32((offsets[slot] ?: 0).toLong()) }
        return file.bytes(body.toByteArray()).toByteArray()
    }
}
