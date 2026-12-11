package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResFileTest {
    @Test fun `truncated input fails loudly`() {
        assertFailsWith<ResFormatException> { ResFile(ByteArray(100)) }
    }

    @Test fun `a built file reads back by name`() {
        val r = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Thing" to "5")),
            5 to byteArrayOf(1, 2, 3),
        )))
        assertEquals(listOf<Byte>(1, 2, 3), r.bytesOf("Thing").toList())
        assertEquals(listOf(0, 5), r.entries().map { it.id })
    }

    @Test fun `a first directory block inside the header fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        bytes.putU32(24, 10)
        assertFailsWith<ResFormatException> { ResFile(bytes) }
    }

    @Test fun `an entry inside the header fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        bytes.putU32(SyntheticRes.slotOffsetAt(5), 24)
        assertFailsWith<ResFormatException> { ResFile(bytes) }
    }

    @Test fun `a dictionary with no hash chains fails loudly`() {
        assertFailsWith<ResFormatException> { ResFile.parseDictionary(dictionary(listOf("a" to "1"), modulus = 0), "test") }
    }

    @Test fun `a file without a name table fails on lookup by name`() {
        val r = ResFile(SyntheticRes.build(mapOf(5 to byteArrayOf(1))))
        assertFailsWith<ResFormatException> { r.bytesOf("Thing") }
    }
}
