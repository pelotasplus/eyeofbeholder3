package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.res.Bytes

enum class ChunkType(val tag: String) { PAL("PAL "), BMP("BMP "), BMA("BMA "), ACF("ACF "), FSEQ("FSEQ"), LSEQ("LSEQ") }

/**
 * A cinematic's container: chunks of data, each named by a four-letter type and a number.
 *
 * ```
 * "GFFI", u32 version, u32 data offset, u32 table offset, u32 table length, u32 flags, u32
 * table: u32, u32, u16 type count
 *   per type: 4 chars, u32 n, n × (u32 id, u32 offset, u32 length)
 * ```
 */
class Gff(bytes: ByteArray) {
    private val b = Bytes(bytes, "GFF")
    private val chunks: Map<String, List<Entry>>

    init {
        if (b.cString(0, 4) != MAGIC) b.fail("no $MAGIC magic")
        var at = b.offset(12) + 8
        val types = b.u16(at)
        at += 2
        chunks = buildMap {
            repeat(types) {
                val tag = b.cString(at, 4)
                val n = b.u32(at + 4)
                if (n * ENTRY_SIZE > bytes.size) b.fail("type $tag claims $n chunks")
                at += 8
                put(tag, List(n.toInt()) {
                    val entry = Entry(b.id(at), b.offset(at + 4), b.offset(at + 8))
                    b.need(entry.offset, entry.length)
                    at += ENTRY_SIZE
                    entry
                })
            }
        }
    }

    fun chunk(type: ChunkType, id: Int): ByteArray? =
        chunks[type.tag]?.firstOrNull { it.id == id }?.let { b.slice(it.offset, it.length) }

    fun ids(type: ChunkType): List<Int> = chunks[type.tag].orEmpty().map { it.id }

    private class Entry(val id: Int, val offset: Int, val length: Int)

    private companion object {
        const val MAGIC = "GFFI"
        const val ENTRY_SIZE = 12
    }
}
