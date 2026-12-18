package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class ResFileTest {
    @Test fun `truncated input fails loudly`() {
        for (size in listOf(20, 35)) {
            val err = assertFailsWith<ResFormatException> { ResFile(ByteArray(size)) }
            assertEquals("EYE.RES: needs 36 bytes at 0, has $size", err.message)
        }
    }

    @Test fun `a built file reads back by name`() {
        val file = SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Thing" to "5")),
            5 to byteArrayOf(1, 2, 3),
        ))
        val at = ResFile(file).entries().single { it.id == 5 }.offset
        file.putU32(at, 0x11223344L)
        file.putU32(at + 4, 0x55667788L)
        val r = ResFile(file)
        assertEquals(listOf<Byte>(1, 2, 3), r.bytesOf("Thing").toList())
        assertEquals(listOf<Byte>(1, 2, 3), r.bytesOf(5).toList())
        assertEquals(listOf(0, 5), r.entries().map { it.id })
        assertEquals(1, r.directoryBlockCount)
        assertEquals("AESOP/16 V1.00", r.signature)
        assertEquals(3, r.entries().single { it.id == 5 }.size)
        assertEquals(0x11223344L, r.entries().single { it.id == 5 }.timestamp)
        assertEquals(0x55667788L, r.entries().single { it.id == 5 }.attributes)
        val bytes = r.bytesOf("Thing")
        bytes[0] = 9
        assertEquals(1, r.bytesOf("Thing")[0].toInt())
    }

    @Test fun `bytesOf rejects an unknown name or id`() {
        val r = ResFile(SyntheticRes.build(mapOf(ResFile.ROED to dictionary(emptyList()), 5 to byteArrayOf(1))))
        val nameErr = assertFailsWith<IllegalArgumentException> { r.bytesOf("missing") }
        assertEquals("no resource named \"missing\"", nameErr.message)
        val idErr = assertFailsWith<IllegalArgumentException> { r.bytesOf(99) }
        assertEquals("no resource 99", idErr.message)
    }

    @Test fun `bytesOf returns a copy of the resource payload`() {
        val res = ResFile(SyntheticRes.build(mapOf(5 to byteArrayOf(1, 2, 3))))
        val first = res.bytesOf(5)
        first[0] = 9
        assertEquals(listOf<Byte>(1, 2, 3), res.bytesOf(5).toList())
    }

    @Test fun `contains reports present and absent resource ids`() {
        val r = ResFile(SyntheticRes.build(mapOf(5 to byteArrayOf(1))))
        assertTrue(5 in r)
        assertTrue(99 !in r)
    }

    @Test fun `a deleted slot is skipped`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1, 2)))
        bytes[SyntheticRes.BLOCK_AT + 4 + 5] = 2
        val r = ResFile(bytes)
        assertTrue(r.entries().none { it.id == 5 })
        assertFalse(5 in r)
    }

    @Test fun `a slot flagged unused and deleted is skipped`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1, 2)))
        bytes[SyntheticRes.BLOCK_AT + 4 + 5] = 3
        val r = ResFile(bytes)
        assertTrue(r.entries().none { it.id == 5 })
        assertFalse(5 in r)
    }

    @Test fun `a bad signature or declared file size fails loudly`() {
        val badSignature = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        badSignature[0] = 'X'.code.toByte()
        val sigErr = assertFailsWith<ResFormatException> { ResFile(badSignature) }
        assertEquals("EYE.RES: signature is \"XESOP/16 V1.00\", not AESOP", sigErr.message)

        val badSize = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        badSize.putU32(16, 999L)
        val sizeErr = assertFailsWith<ResFormatException> { ResFile(badSize) }
        assertEquals("EYE.RES: header says 999 bytes, have ${badSize.size}", sizeErr.message)
    }

    @Test fun `a first directory block inside the header fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        bytes.putU32(24, 10)
        assertEquals(
            "EYE.RES: directory block at 10 is inside the header",
            assertFailsWith<ResFormatException> { ResFile(bytes) }.message,
        )
    }

    @Test fun `table on an empty resource fails loudly`() {
        val r = ResFile(SyntheticRes.build(mapOf(5 to ByteArray(0))))
        assertEquals(
            "resource 5: needs 2 bytes at 0, has 0",
            assertFailsWith<ResFormatException> { r.table(5) }.message,
        )
    }

    @Test fun `table on a missing resource fails loudly`() {
        // Missing ids are IllegalArgumentException; malformed dictionary data is ResFormatException.
        val r = ResFile(SyntheticRes.build(emptyMap()))
        val err = assertFailsWith<IllegalArgumentException> { r.table(5) }
        assertEquals("no resource 5", err.message)
    }

    @Test fun `bytesOf can return an empty resource`() {
        val r = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Empty" to "5")),
            5 to ByteArray(0),
        )))
        assertEquals(0, r.bytesOf("Empty").size)
    }

    @Test fun `an empty resource file has no entries`() {
        val r = ResFile(SyntheticRes.build(emptyMap()))
        assertTrue(r.entries().isEmpty())
        assertEquals(1, r.directoryBlockCount)
        assertTrue(0 !in r)
    }

    @Test fun `entries and nameToId do not expose internal state`() {
        val r = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Thing" to "5", "Other" to "6")),
            5 to byteArrayOf(1),
            6 to byteArrayOf(2),
        )))
        val firstEntries = r.entries()
        val secondEntries = r.entries()
        assertNotSame(firstEntries, secondEntries)
        assertEquals(listOf(0, 5, 6), secondEntries.map { it.id })
        assertNotSame(r.nameToId(), r.nameToId())
        assertEquals(mapOf("Thing" to 5, "Other" to 6), r.nameToId())
    }

    @Test fun `nameToId maps every name in the resource table`() {
        val r = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Thing" to "5", "Other" to "6")),
            5 to byteArrayOf(1),
            6 to byteArrayOf(2),
        )))
        assertEquals(mapOf("Thing" to 5, "Other" to 6), r.nameToId())
        assertEquals(listOf("Other" to "6", "Thing" to "5"), r.table(ResFile.ROED).sortedBy { it.first })
    }

    @Test fun `an empty name table maps no names`() {
        val r = ResFile(SyntheticRes.build(mapOf(ResFile.ROED to dictionary(emptyList()))))
        assertEquals(emptyMap(), r.nameToId())
    }

    @Test fun `a name table value that is not a number fails loudly`() {
        val r = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("Thing" to "abc")),
            5 to byteArrayOf(1),
        )))
        val err = assertFailsWith<ResFormatException> { r.nameToId() }
        assertEquals("EYE.RES: name \"Thing\" maps to \"abc\", not a number", err.message)
    }

    @Test fun `an entry inside the header fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        bytes.putU32(SyntheticRes.slotOffsetAt(5), 24)
        assertEquals(
            "EYE.RES: resource 5 is inside the header",
            assertFailsWith<ResFormatException> { ResFile(bytes) }.message,
        )
    }

    @Test fun `a dictionary with no hash chains fails loudly`() {
        assertEquals(
            "test: has no hash chains",
            assertFailsWith<ResFormatException> {
                ResFile.parseDictionary(dictionary(listOf("a" to "1"), modulus = 0), "test")
            }.message,
        )
    }

    @Test fun `a file without a name table fails on lookup by name`() {
        val r = ResFile(SyntheticRes.build(mapOf(5 to byteArrayOf(1))))
        assertEquals(
            "EYE.RES: has no name table (resource 0)",
            assertFailsWith<ResFormatException> { r.bytesOf("Thing") }.message,
        )
    }

    @Test fun `a looping directory chain fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        bytes.putU32(SyntheticRes.BLOCK_AT, SyntheticRes.BLOCK_AT.toLong())
        val err = assertFailsWith<ResFormatException> { ResFile(bytes) }
        assertEquals("EYE.RES: directory chain loops at ${SyntheticRes.BLOCK_AT}", err.message)
    }

    @Test fun `a second directory block numbers its resources from 128`() {
        val blockSize = ResFile.BLOCK_SIZE
        val firstBlock = 36
        val secondBlock = firstBlock + blockSize
        val entriesAt = firstBlock + 2 * blockSize
        val secondEntry = entriesAt + 13
        val data = Le().latin1("AESOP/16 V1.00").bytes(0, 0)
            .u32((secondEntry + 13).toLong()).u32(0).u32(firstBlock.toLong()).u32(0).u32(0)
            .u32(secondBlock.toLong())
            .apply { repeat(128) { u8(if (it == 0) 0 else 1) } }
            .apply { repeat(128) { u32(if (it == 0) entriesAt.toLong() else 0L) } }
            .u32(0)
            .apply { repeat(128) { u8(if (it == 0) 0 else 1) } }
            .apply { repeat(128) { u32(if (it == 0) secondEntry.toLong() else 0L) } }
            .u32(1).u32(0).u32(1).bytes(0xAA)
            .u32(2).u32(0).u32(1).bytes(0xBB)
            .toByteArray()
        val r = ResFile(data)
        assertEquals(2, r.directoryBlockCount)
        assertEquals(listOf(0, 128), r.entries().map { it.id })
        assertEquals(listOf<Byte>(0xAA.toByte()), r.bytesOf(0).toList())
        assertEquals(listOf<Byte>(0xBB.toByte()), r.bytesOf(128).toList())
    }

    @Test fun `a resource running past the end fails loudly`() {
        val bytes = SyntheticRes.build(mapOf(5 to byteArrayOf(1)))
        val entryAt = SyntheticRes.BLOCK_AT + ResFile.BLOCK_SIZE
        bytes.putU32(entryAt + 8, 999_999L)
        assertEquals(
            "EYE.RES: resource 5 runs past the end",
            assertFailsWith<ResFormatException> { ResFile(bytes) }.message,
        )
    }

    @Test fun `a truncated dictionary fails loudly`() {
        assertEquals(
            "test: needs 2 bytes at 1026, has 2",
            assertFailsWith<ResFormatException> { ResFile.parseDictionary(byteArrayOf(0, 1), "test") }.message,
        )
        val truncated = Le().u16(1).u32(6).u16(2).latin1("a").toByteArray()
        assertEquals(
            "test: needs 2 bytes at 8, has 9",
            assertFailsWith<ResFormatException> { ResFile.parseDictionary(truncated, "test") }.message,
        )
        val shortValue = Le().u16(1).u32(6).u16(2).latin1("a").u8(0).u16(3).latin1("1").u8(0).toByteArray()
        assertEquals(
            "test: needs 3 bytes at 12, has 14",
            assertFailsWith<ResFormatException> { ResFile.parseDictionary(shortValue, "test") }.message,
        )
    }

    @Test fun `a dictionary entry with an empty key reads as an empty string`() {
        // Key length 1 (the NUL alone), value length 2 ("v" and its NUL), chain end and final 0.
        assertEquals(listOf("" to "v"), ResFile.parseDictionary(dictionary(listOf("" to "v")), "test"))
    }

    @Test fun `a dictionary entry with an empty value reads as an empty string`() {
        // modulus 1, chain at 6: key "a" (length 2 with NUL), zero-length value, chain end and final 0.
        val data = Le().u16(1).u32(6).u16(2).latin1("a").u8(0).u16(0).u16(0).u16(0).toByteArray()
        assertEquals(listOf("a" to ""), ResFile.parseDictionary(data, "test"))
    }

    @Test fun `an empty dictionary parses to no entries`() {
        assertTrue(ResFile.parseDictionary(dictionary(emptyList()), "test").isEmpty())
    }

    @Test fun `a dictionary with entries in two chained buckets reads both`() {
        val data = Le().u16(2).u32(10).u32(20)
            .u16(2).latin1("a").u8(0).u16(2).latin1("1").u8(0)
            .u16(0)
            .u16(2).latin1("b").u8(0).u16(2).latin1("2").u8(0)
            .u16(0).u16(0)
            .toByteArray()
        assertEquals(listOf("a" to "1", "b" to "2"), ResFile.parseDictionary(data, "test"))
    }

    @Test fun `a dictionary with two hash chains reads its entries`() {
        val pairs = listOf("alpha" to "1", "beta" to "2")
        assertEquals(pairs, ResFile.parseDictionary(dictionary(pairs, modulus = 2), "test"))
    }
}
