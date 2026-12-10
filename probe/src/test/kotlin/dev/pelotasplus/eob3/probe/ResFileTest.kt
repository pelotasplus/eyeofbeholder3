package dev.pelotasplus.eob3.probe

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResFileTest {
    private val res = GameData.res

    @Test fun `header matches the shipped file`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals("AESOP/16 V1.00", r.signature)
        assertEquals(4_405_066, r.fileSize)
        assertEquals(20, r.directoryBlockCount)
    }

    @Test fun `entries and names resolve to the expected resources`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals(2448, r.entries().size)
        assertEquals(2443, r.nameToId().size)
        assertEquals(189, r.nameToId()["Reward"])
        assertEquals(209, r.nameToId()["Troll"])
        assertEquals(335, r.nameToId()["Fixed palette"])
        assertEquals(184, r.nameToId()["6x8 font"])
    }

    @Test fun `a resource by name is the same bytes as by id`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals(r.bytesOf(335).toList(), r.bytesOf("Fixed palette").toList())
    }

    @Test fun `truncated input fails loudly`() {
        assertFailsWith<ResFormatException> { ResFile(ByteArray(100)) }
    }

    @Test fun `a file cut short after the header fails loudly`() {
        assumeTrue(GameData.eyeRes.exists(), "game data not staged")
        val head = GameData.eyeRes.readBytes().copyOf(1000)
        assertFailsWith<ResFormatException> { ResFile(head) }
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

    @Test fun `unknown name is an error, not null`() {
        assumeTrue(res != null, "game data not staged")
        assertFailsWith<IllegalArgumentException> { res!!.bytesOf("no such resource") }
    }
}
