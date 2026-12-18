package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.ResFile
import java.io.ByteArrayOutputStream

internal class TestLe {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
    fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()); u16((v ushr 16 and 0xFFFF).toInt()) }
    fun bytes(vararg b: Int) = apply { b.forEach { u8(it) } }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun latin1(s: String) = apply { s.forEach { u8(it.code) } }
    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun testDictionary(pairs: List<Pair<String, String>>): ByteArray {
    val header = 2 + 4
    val le = TestLe().u16(1).u32(header.toLong())
    for ((k, v) in pairs) {
        le.u16(k.length + 1).latin1(k).u8(0)
        le.u16(v.length + 1).latin1(v).u8(0)
    }
    return le.u16(0).u16(0).toByteArray()
}

internal fun testBuildRes(resources: Map<Int, ByteArray>): ByteArray {
    val blockAt = ResFile.HEADER_SIZE
    val entriesAt = blockAt + ResFile.BLOCK_SIZE
    val offsets = mutableMapOf<Int, Int>()
    val body = TestLe()
    for ((id, payload) in resources.entries.sortedBy { it.key }) {
        offsets[id] = entriesAt + body.toByteArray().size
        body.u32(0).u32(0).u32(payload.size.toLong()).bytes(payload)
    }
    val file = TestLe().latin1("AESOP/16 V1.00").bytes(0, 0)
        .u32((entriesAt + body.toByteArray().size).toLong()).u32(0).u32(blockAt.toLong()).u32(0).u32(0)
        .u32(0)
    repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u8(if (slot in offsets) 0 else 1) }
    repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u32((offsets[slot] ?: 0).toLong()) }
    return file.bytes(body.toByteArray()).toByteArray()
}
