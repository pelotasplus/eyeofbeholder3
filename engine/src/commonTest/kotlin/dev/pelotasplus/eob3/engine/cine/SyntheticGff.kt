package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.audio.cat
import dev.pelotasplus.eob3.engine.audio.chunk
import dev.pelotasplus.eob3.engine.audio.form
import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.putU32

fun gffOf(vararg chunks: Triple<ChunkType, Int, ByteArray>): ByteArray {
    val dataAt = 28
    val data = Le()
    val offsets = mutableListOf<Long>()
    var at = dataAt.toLong()
    chunks.forEach { (_, _, bytes) -> offsets += at; data.bytes(bytes); at += bytes.size }
    val types = chunks.map { it.first }.distinct()
    val toc = Le().u32(0).u32(0).u16(types.size)
    types.forEach { type ->
        val ofType = chunks.indices.filter { chunks[it].first == type }
        toc.latin1(type.tag).u32(ofType.size.toLong())
        ofType.forEach { toc.u32(chunks[it].second.toLong()).u32(offsets[it]).u32(chunks[it].third.size.toLong()) }
    }
    val dataBytes = data.toByteArray()
    val tocBytes = toc.toByteArray()
    return Le().latin1("GFFI").u32(0x30000).u32(dataAt.toLong()).u32(dataAt.toLong() + dataBytes.size)
        .u32(tocBytes.size.toLong()).u32(0).u32(0).bytes(dataBytes).bytes(tocBytes).toByteArray()
}

/** A bitmap resource of [width]×[height] frames, each one row-long run per line of [colours]. */
fun bitmapResource(width: Int, height: Int, vararg colours: Int): ByteArray {
    val bodies = colours.map { colour ->
        val frame = Le().u16(width).u16(height)
        for (y in 0 until height) frame.u8(y).u16(0x8000).u8(width).u8(2).bytes((width - 1) shl 1 or 1, colour)
        frame.u8(0xFF).toByteArray()
    }
    val le = Le().u32(0).u16(colours.size)
    var at = 6L + 4 * colours.size
    bodies.forEach { le.u32(at); at += it.size }
    bodies.forEach { le.bytes(it) }
    return le.toByteArray().also { it.putU32(0, it.size.toLong()) }
}

/** An XMIDI sequence whose only events are frame callbacks at [ticks], 120 to a second. */
fun beatSequence(vararg ticks: Int, value: Int = 127): ByteArray {
    val evnt = mutableListOf<Byte>()
    var at = 0
    for (tick in ticks) {
        var delay = tick - at
        while (delay > 0) {
            val step = minOf(delay, 0x7F)
            evnt += step.toByte()
            delay -= step
        }
        evnt += listOf(0xB0.toByte(), 119, value.toByte())
        at = tick
    }
    evnt += listOf(0xFF.toByte(), 0x2F, 0)
    return form("XDIR", chunk("INFO", byteArrayOf(1, 0))) + cat("XMID", form("XMID", chunk("EVNT", evnt.toByteArray())))
}

fun acf(vararg ops: IntArray): ByteArray = Le().also { le -> ops.forEach { op -> le.bytes(*op) } }.toByteArray()

/** One instruction: [op] with 16-bit [args]. */
fun op(op: Int, vararg args: Int): IntArray =
    intArrayOf(2 + args.size * 2, op) + args.flatMap { listOf(it and 0xFF, it shr 8 and 0xFF) }
