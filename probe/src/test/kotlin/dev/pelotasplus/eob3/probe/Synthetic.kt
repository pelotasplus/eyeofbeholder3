package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import java.io.ByteArrayOutputStream

/** Little-endian bytes built by hand, so a test can spell out a file and the answer it must give. */
internal class Le {
    private val out = ByteArrayOutputStream()
    val size: Int get() = out.size()

    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
    fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()); u16((v ushr 16 and 0xFFFF).toInt()) }
    fun bytes(vararg b: Int) = apply { b.forEach { u8(it) } }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun ByteArray.putU16(at: Int, v: Int) {
    this[at] = v.toByte()
    this[at + 1] = (v ushr 8).toByte()
}

internal fun ByteArray.putU32(at: Int, v: Long) {
    putU16(at, (v and 0xFFFF).toInt())
    putU16(at + 2, (v ushr 16 and 0xFFFF).toInt())
}

/** A dictionary with every pair in the first of [modulus] chains. */
internal fun dictionary(pairs: List<Pair<String, String>>, modulus: Int = 1): ByteArray {
    val le = Le().u16(modulus)
    repeat(modulus) { i -> le.u32(if (i == 0) 2L + modulus * 4 else 0L) }
    for ((k, v) in pairs) {
        le.u16(k.length + 1).bytes(k.toByteArray(Charsets.ISO_8859_1)).u8(0)
        le.u16(v.length + 1).bytes(v.toByteArray(Charsets.ISO_8859_1)).u8(0)
    }
    return le.u16(0).u16(0).toByteArray()
}

/** A resource file with one directory block straight after the header. */
internal object SyntheticRes {
    const val BLOCK_AT = ResFile.HEADER_SIZE

    fun slotOffsetAt(slot: Int) = BLOCK_AT + 4 + ResFile.SLOTS_PER_BLOCK + slot * 4

    fun build(resources: Map<Int, ByteArray>): ByteArray {
        val entriesAt = BLOCK_AT + ResFile.BLOCK_SIZE
        val offsets = mutableMapOf<Int, Int>()
        val body = Le()
        for ((id, payload) in resources.toSortedMap()) {
            require(id < ResFile.SLOTS_PER_BLOCK)
            offsets[id] = entriesAt + body.size
            body.u32(0).u32(0).u32(payload.size.toLong()).bytes(payload)
        }
        val signature = "AESOP/16 V1.00".toByteArray(Charsets.ISO_8859_1).copyOf(16)
        val file = Le().bytes(signature)
            .u32((entriesAt + body.size).toLong()).u32(0).u32(BLOCK_AT.toLong()).u32(0).u32(0)
            .u32(0)
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u8(if (slot in offsets) 0 else 1) }
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u32((offsets[slot] ?: 0).toLong()) }
        return file.bytes(body.toByteArray()).toByteArray()
    }

    /** Code resource 1 named [name], with its import table as resource 2 and export table as 3. */
    fun withObject(
        name: String,
        imports: List<String>,
        importId: Long = 2,
        exportId: Long = 3,
        parent: Long = 0xFFFFFFFFL,
        codeId: Int = 1,
    ): ByteArray {
        val names = dictionary(listOf(name to "$codeId", "$name.IMPT" to "2", "$name.EXPT" to "3"))
        val code = Le().u16(0).u32(importId).u32(exportId).u32(parent).toByteArray()
        return build(mapOf(
            ResFile.ROED to names,
            1 to code,
            2 to dictionary(imports.map { it to "0" }),
            3 to dictionary(emptyList()),
        ))
    }
}
