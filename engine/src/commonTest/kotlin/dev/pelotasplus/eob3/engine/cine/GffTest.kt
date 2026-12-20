package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFormatException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GffTest {
    /** Two chunk types: `PAL ` with chunk 1, `BMP ` with chunks 1 and 3. */
    private fun sample(palLength: Long = 3): ByteArray {
        val data = Le().bytes(10, 11, 12).bytes(20, 21).bytes(30).toByteArray()
        val dataAt = 28
        val tocAt = dataAt + data.size
        val toc = Le().u32(0).u32(0).u16(2)
            .latin1("PAL ").u32(1).u32(1).u32(dataAt.toLong()).u32(palLength)
            .latin1("BMP ").u32(2)
            .u32(1).u32(dataAt + 3L).u32(2)
            .u32(3).u32(dataAt + 5L).u32(1)
            .toByteArray()
        return Le().latin1("GFFI").u32(0x30000).u32(dataAt.toLong()).u32(tocAt.toLong()).u32(toc.size.toLong())
            .u32(0).u32(0).bytes(data).bytes(toc).toByteArray()
    }

    @Test fun `chunks are found by type and id`() {
        val gff = Gff(sample())
        assertContentEquals(byteArrayOf(10, 11, 12), gff.chunk(ChunkType.PAL, 1))
        assertContentEquals(byteArrayOf(20, 21), gff.chunk(ChunkType.BMP, 1))
        assertContentEquals(byteArrayOf(30), gff.chunk(ChunkType.BMP, 3))
    }

    @Test fun `a missing chunk is null`() {
        val gff = Gff(sample())
        assertNull(gff.chunk(ChunkType.BMP, 2))
        assertNull(gff.chunk(ChunkType.ACF, 1))
    }

    @Test fun `ids of a type list in file order`() {
        assertEquals(listOf(1, 3), Gff(sample()).ids(ChunkType.BMP))
    }

    @Test fun `a file without the GFFI magic is rejected`() {
        val bytes = sample().also { it[0] = 'X'.code.toByte() }
        assertFailsWith<ResFormatException> { Gff(bytes) }
    }

    @Test fun `a chunk running past the end is rejected`() {
        assertFailsWith<ResFormatException> { Gff(sample(palLength = 1000)) }
    }
}
