package dev.pelotasplus.eob3.engine.save

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SaveStoreTest {
    @Test fun `readDirectory parses 12 CRLF titles and truncates to 26 chars`() {
        val longTitle = "123456789012345678901234567890"
        val dir = buildString {
            append("Quick Start Party\r\n")
            append("$longTitle\r\n")
            repeat(10) { append("Empty\r\n") }
        }.encodeToByteArray()

        val store = SaveStore(mapOf("savegame.dir" to dir))
        store.readDirectory()

        assertEquals("Quick Start Party", store.title(SaveSlot(0)))
        assertEquals(longTitle.take(26), store.title(SaveSlot(1)))
        assertEquals("Empty", store.title(SaveSlot(11)))
    }

    @Test fun `readDirectory accepts LF lines and pads missing slots with blank titles`() {
        val store = SaveStore(mapOf("SAVEGAME.DIR" to "First\nSecond".encodeToByteArray()))
        store.readDirectory()
        assertEquals("First", store.title(SaveSlot(0)))
        assertEquals("Second", store.title(SaveSlot(1)))
        assertEquals("", store.title(SaveSlot(2)))
        assertEquals("", store.title(SaveSlot(11)))
    }

    @Test fun `high-byte directory titles round-trip as single bytes`() {
        val raw = byteArrayOf('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        val store = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to raw))
        store.readDirectory()
        assertEquals("Caf\u00E9", store.title(SaveSlot(0)))
        store.writeDirectory()
        val written = store.read(SaveStore.SAVEDIR_NAME)!!
        assertEquals(listOf<Byte>('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), '\r'.code.toByte(), '\n'.code.toByte()), written.take(6))
    }

    @Test fun `an empty SAVEGAME DIR file leaves every title blank`() {
        val store = SaveStore(mapOf("SAVEGAME.DIR" to ByteArray(0)))
        store.setTitle(SaveSlot(0), "Old")
        store.setTitle(SaveSlot(11), "Old")
        store.readDirectory()
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) assertEquals("", store.title(SaveSlot(slot)))
    }

    @Test fun `readDirectory keeps a title of exactly the maximum length`() {
        val title = "X".repeat(SaveSlot.MAX_TITLE_LEN)
        val store = SaveStore(mapOf("SAVEGAME.DIR" to title.encodeToByteArray()))
        store.readDirectory()
        assertEquals(title, store.title(SaveSlot(0)))
    }

    @Test fun `readDirectory ignores lines beyond the twelve slots`() {
        val lines = (0 until 13).joinToString("\r\n") { "Slot$it" }
        val store = SaveStore(mapOf("SAVEGAME.DIR" to lines.encodeToByteArray()))
        store.readDirectory()
        assertEquals(
            (0 until SaveSlot.NUM_SAVEGAMES).map { "Slot$it" },
            (0 until SaveSlot.NUM_SAVEGAMES).map { store.title(SaveSlot(it)) },
        )
    }

    @Test fun `setTitle and writeDirectory round-trip through SaveStore`() {
        val store = SaveStore()
        store.setTitle(SaveSlot(0), "Quick Start Party")
        store.setTitle(SaveSlot(3), "Temple Level 1")
        store.writeDirectory()

        val reloaded = SaveStore(mapOf("SAVEGAME.DIR" to store.read("savegame.dir")!!))
        reloaded.readDirectory()

        assertEquals("Quick Start Party", reloaded.title(SaveSlot(0)))
        assertEquals("Temple Level 1", reloaded.title(SaveSlot(3)))
        assertEquals("", reloaded.title(SaveSlot(1)))
    }

    @Test fun `writeDirectory round-trips all twelve titles`() {
        val titles = (0 until SaveSlot.NUM_SAVEGAMES).map {
            if (it == 0) "X".repeat(SaveSlot.MAX_TITLE_LEN) else "Slot $it"
        }
        val store = SaveStore()
        for (i in 0 until SaveSlot.NUM_SAVEGAMES) store.setTitle(SaveSlot(i), titles[i])
        store.writeDirectory()
        val reloaded = SaveStore(mapOf("SAVEGAME.DIR" to store.read("SAVEGAME.DIR")!!))
        reloaded.readDirectory()
        for (i in 0 until SaveSlot.NUM_SAVEGAMES) assertEquals(titles[i], reloaded.title(SaveSlot(i)))
    }

    @Test fun `file lookup is case-insensitive and strips path prefixes`() {
        val store = SaveStore(mapOf("SAVEGAME/items_00.bin" to byteArrayOf(1, 2, 3)))
        assertContentEquals(byteArrayOf(1, 2, 3), store.read("ITEMS_00.BIN"))
        assertNull(store.read("MISSING.BIN"))
    }

    @Test fun `windows backslash path prefixes are stripped on read, exists and copy`() {
        val store = SaveStore(mapOf("C:\\EOB3\\SAVEGAME\\items_00.bin" to byteArrayOf(4, 5, 6)))
        assertTrue(store.exists("items_00.bin"))
        assertContentEquals(byteArrayOf(4, 5, 6), store.read("SAVEGAME\\ITEMS_00.BIN"))
        assertTrue(store.copy("C:\\SAVES\\ITEMS_00.BIN", "DEST\\ITEMS_01.BIN"))
        assertContentEquals(byteArrayOf(4, 5, 6), store.read("ITEMS_01.BIN"))
        assertTrue(store.exists("C:\\EOB3\\OTHER\\ITEMS_00.BIN"))
        assertContentEquals(byteArrayOf(4, 5, 6), store.read("ITEMS_00.BIN"))
        assertFalse(store.exists("OTHER.BIN"))
    }

    @Test fun `missing SAVEGAME DIR and out-of-range slot fault`() {
        val store = SaveStore()
        val dirErr = assertFailsWith<VmFault> { store.readDirectory() }
        assertEquals("SAVEGAME.DIR is missing", dirErr.message)
        val high = assertFailsWith<VmFault> { SaveSlot(SaveSlot.NUM_SAVEGAMES) }
        assertEquals("save slot ${SaveSlot.NUM_SAVEGAMES} is out of range", high.message)
        val low = assertFailsWith<VmFault> { SaveSlot(-1) }
        assertEquals("save slot -1 is out of range", low.message)
    }

    @Test fun `onWrite callback receives normalized filename and defensive copy`() {
        val written = mutableListOf<Pair<String, ByteArray>>()
        val store = SaveStore(onWrite = { name, bytes -> written += name to bytes })
        val payload = byteArrayOf(10, 20, 30)
        store.write("savegame\\items_01.bin", payload)
        payload[0] = 99

        assertEquals(1, written.size)
        assertEquals("ITEMS_01.BIN", written[0].first)
        assertContentEquals(byteArrayOf(10, 20, 30), written[0].second)
    }

    @Test fun `copy isolates destination from source and returns false when source is missing`() {
        val written = mutableListOf<String>()
        val store = SaveStore(
            mapOf("LVL01_00.BIN" to byteArrayOf(1, 2, 3)),
            onWrite = { name, _ -> written += name },
        )
        assertFalse(store.copy("MISSING.BIN", "LVL01.TMP"))
        assertTrue(store.copy("lvl01_00.bin", "LVL01.TMP"))
        assertEquals(listOf("LVL01.TMP"), written)

        store.write("LVL01.TMP", byteArrayOf(9, 9, 9))
        assertContentEquals(byteArrayOf(1, 2, 3), store.read("LVL01_00.BIN"))
        assertContentEquals(byteArrayOf(9, 9, 9), store.read("LVL01.TMP"))
    }

    @Test fun `writeDirectory and readDirectory round-trip high bytes in every slot`() {
        val store = SaveStore()
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            store.setTitle(SaveSlot(slot), "Slot$slot\u00E9")
        }
        store.writeDirectory()
        val raw = store.read(SaveStore.SAVEDIR_NAME)!!
        assertEquals(SaveSlot.NUM_SAVEGAMES, raw.count { it == '\n'.code.toByte() })
        assertEquals(SaveSlot.NUM_SAVEGAMES, raw.count { it == 0xE9.toByte() })
        val reloaded = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to raw)).also { it.readDirectory() }
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            assertEquals("Slot$slot\u00E9", reloaded.title(SaveSlot(slot)), "slot $slot")
        }
    }

    @Test fun `setTitle writes 26 latin1 characters as single bytes`() {
        val store = SaveStore()
        store.setTitle(SaveSlot(0), "\u00E9".repeat(26))
        store.writeDirectory()
        val raw = store.read(SaveStore.SAVEDIR_NAME)!!
        assertEquals(List(26) { 0xE9.toByte() } + listOf('\r'.code.toByte(), '\n'.code.toByte()), raw.take(28))
    }

    @Test fun `setTitle rejects characters above latin1`() {
        val store = SaveStore()
        store.setTitle(SaveSlot(0), "Caf\u00E9")
        val err = assertFailsWith<VmFault> { store.setTitle(SaveSlot(0), "Caf\u20AC") }
        assertEquals("save title contains a character above 255", err.message)
        assertEquals("Caf\u00E9", store.title(SaveSlot(0)))
    }

    @Test fun `setTitle rejects carriage return and newline`() {
        val store = SaveStore()
        for (bad in listOf("A\nB", "A\rB")) {
            val err = assertFailsWith<VmFault> { store.setTitle(SaveSlot(0), bad) }
            assertEquals("save title contains a line break", err.message)
        }
        assertEquals("", store.title(SaveSlot(0)))
    }

    @Test fun `setTitle rejects a NUL character`() {
        val store = SaveStore()
        val err = assertFailsWith<VmFault> { store.setTitle(SaveSlot(0), "A\u0000B") }
        assertEquals("save title contains a NUL", err.message)
        assertEquals("", store.title(SaveSlot(0)))
    }

    @Test fun `readDirectory rejects NUL and bare carriage returns`() {
        val nul = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to "A\u0000B".encodeToByteArray()))
        val nulErr = assertFailsWith<VmFault> { nul.readDirectory() }
        assertEquals("save title contains a NUL", nulErr.message)
        val cr = SaveStore(mapOf(
            SaveStore.SAVEDIR_NAME to byteArrayOf('A'.code.toByte(), '\r'.code.toByte(), 'B'.code.toByte()),
        ))
        val crErr = assertFailsWith<VmFault> { cr.readDirectory() }
        assertEquals("save title contains a line break", crErr.message)
    }

    @Test fun `readDirectory ignores invalid extra lines beyond twelve slots`() {
        val text = (0 until 12).joinToString("\r\n") { "Slot$it" } + "\r\nBad\u0000Line\r\n"
        val store = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to text.encodeToByteArray()))
        store.readDirectory()
        assertEquals(
            (0 until SaveSlot.NUM_SAVEGAMES).map { "Slot$it" },
            (0 until SaveSlot.NUM_SAVEGAMES).map { store.title(SaveSlot(it)) },
        )
    }

    @Test fun `readDirectory leaves earlier titles unchanged when a later line is invalid`() {
        val store = SaveStore(mapOf(
            SaveStore.SAVEDIR_NAME to ("First\r\nSecond\r\n" + "\r\n".repeat(10)).encodeToByteArray(),
        ))
        store.readDirectory()
        store.write(SaveStore.SAVEDIR_NAME, "Changed\r\nA\u0000B\r\n".encodeToByteArray())
        assertEquals(
            "save title contains a NUL",
            assertFailsWith<VmFault> { store.readDirectory() }.message,
        )
        assertEquals("First", store.title(SaveSlot(0)))
        assertEquals("Second", store.title(SaveSlot(1)))
    }

    @Test fun `setTitle truncates to 26 chars`() {
        val store = SaveStore()
        store.setTitle(SaveSlot(0), "123456789012345678901234567890")
        assertEquals("12345678901234567890123456", store.title(SaveSlot(0)))
        val exact = "X".repeat(SaveSlot.MAX_TITLE_LEN)
        store.setTitle(SaveSlot(1), exact)
        assertEquals(exact, store.title(SaveSlot(1)))
    }

    @Test fun `constructor copies initial data`() {
        val source = byteArrayOf(1, 2, 3)
        val store = SaveStore(mapOf("A.BIN" to source))
        source[0] = 9
        assertContentEquals(byteArrayOf(1, 2, 3), store.read("A.BIN"))
    }

    @Test fun `read returns a defensive copy`() {
        val store = SaveStore(mapOf("A.BIN" to byteArrayOf(1, 2, 3)))
        val out = store.read("A.BIN")!!
        out[0] = 9
        assertContentEquals(byteArrayOf(1, 2, 3), store.read("A.BIN"))
    }

    @Test fun `write overrides initial data and reports the normalized key`() {
        val written = mutableListOf<String>()
        val store = SaveStore(mapOf("A.BIN" to byteArrayOf(1)), onWrite = { name, _ -> written += name })
        val newer = byteArrayOf(2, 3)
        store.write("savegame\\a.bin", newer)
        newer[0] = 9
        assertContentEquals(byteArrayOf(2, 3), store.read("A.BIN"))
        assertEquals(listOf("A.BIN"), written)
    }

    @Test fun `onWrite mutating its bytes does not change the store`() {
        val store = SaveStore(onWrite = { _, bytes -> bytes[0] = 99 })
        store.write("A.BIN", byteArrayOf(1, 2))
        assertContentEquals(byteArrayOf(1, 2), store.read("A.BIN"))
    }

    @Test fun `exists becomes true after writing a file`() {
        val store = SaveStore()
        assertFalse(store.exists("A.BIN"))
        store.write("a.bin", byteArrayOf(1))
        assertTrue(store.exists("A.BIN"))
    }

    @Test fun `exists is case-insensitive and strips path prefixes`() {
        val store = SaveStore(mapOf("SAVEGAME/items_00.bin" to byteArrayOf(1)))
        assertTrue(store.exists("ITEMS_00.BIN"))
        assertTrue(store.exists("savegame\\items_00.bin"))
        assertFalse(store.exists("ITEMS_01.BIN"))
    }

    @Test fun `writeDirectory writes twelve CRLF terminated lines`() {
        val store = SaveStore()
        store.setTitle(SaveSlot(0), "One")
        store.setTitle(SaveSlot(11), "Last")
        store.writeDirectory()
        val expected = "One" + "\r\n" + "\r\n".repeat(10) + "Last\r\n"
        assertContentEquals(expected.encodeToByteArray(), store.read(SaveStore.SAVEDIR_NAME))
    }

    @Test fun `case-insensitive self copy keeps the data`() {
        val store = SaveStore(mapOf("A.BIN" to byteArrayOf(1, 2)))
        assertTrue(store.copy("a.bin", "A.BIN"))
        assertContentEquals(byteArrayOf(1, 2), store.read("A.BIN"))
    }

    @Test fun `self copy notifies onWrite with the normalized destination`() {
        val written = mutableListOf<String>()
        val store = SaveStore(mapOf("A.BIN" to byteArrayOf(1, 2)), onWrite = { name, _ -> written += name })
        assertTrue(store.copy("a.bin", "dir\\A.BIN"))
        assertEquals(listOf("A.BIN"), written)
        assertContentEquals(byteArrayOf(1, 2), store.read("A.BIN"))
    }

    @Test fun `copy from a missing source does not call onWrite`() {
        var writes = 0
        val store = SaveStore(onWrite = { _, _ -> writes++ })
        assertFalse(store.copy("MISSING", "DEST"))
        assertEquals(0, writes)
    }

    @Test fun `copy from a missing source leaves the destination unchanged`() {
        val store = SaveStore(mapOf("DST.BIN" to byteArrayOf(9, 9)))
        assertFalse(store.copy("MISSING.BIN", "DST.BIN"))
        assertContentEquals(byteArrayOf(9, 9), store.read("DST.BIN"))
    }

    @Test fun `copy strips source path prefixes and normalizes the destination`() {
        val store = SaveStore(mapOf("dir\\A.BIN" to byteArrayOf(1, 2)))
        assertTrue(store.copy("other/a.bin", "out\\B.BIN"))
        assertContentEquals(byteArrayOf(1, 2), store.read("B.BIN"))
        assertContentEquals(byteArrayOf(1, 2), store.read("A.BIN"))
    }

    @Test fun `copy overwrites an existing destination`() {
        val store = SaveStore(mapOf(
            "SRC.BIN" to byteArrayOf(1, 2),
            "DST.BIN" to byteArrayOf(9, 9, 9),
        ))
        assertTrue(store.copy("src.bin", "dst.bin"))
        assertContentEquals(byteArrayOf(1, 2), store.read("DST.BIN"))
        assertContentEquals(byteArrayOf(1, 2), store.read("SRC.BIN"))
    }

    @Test fun `writeDirectory with no titles writes twelve blank lines`() {
        val store = SaveStore()
        store.writeDirectory()
        assertContentEquals("\r\n".repeat(12).encodeToByteArray(), store.read(SaveStore.SAVEDIR_NAME))
    }

    @Test fun `writeDirectory invokes onWrite for SAVEGAME DIR`() {
        val written = mutableListOf<Pair<String, ByteArray>>()
        val store = SaveStore(onWrite = { name, bytes -> written += name to bytes })
        store.setTitle(SaveSlot(0), "Test Party")
        store.writeDirectory()
        assertEquals("SAVEGAME.DIR", written.single().first)
        assertContentEquals(
            ("Test Party\r\n" + "\r\n".repeat(SaveSlot.NUM_SAVEGAMES - 1)).encodeToByteArray(),
            written.single().second,
        )
    }

    @Test fun `copy creates a destination visible to exists`() {
        val store = SaveStore()
        store.write("A.BIN", byteArrayOf(1))
        assertTrue(store.copy("a.bin", "b.bin"))
        assertTrue(store.exists("B.BIN"))
        assertContentEquals(byteArrayOf(1), store.read("B.BIN"))
    }

    @Test fun `a new store has blank titles`() {
        assertEquals("", SaveStore().title(SaveSlot(0)))
        assertEquals("", SaveStore().title(SaveSlot(11)))
    }

    @Test fun `save slot constants match the directory format`() {
        assertEquals(12, SaveSlot.NUM_SAVEGAMES)
        assertEquals(26, SaveSlot.MAX_TITLE_LEN)
    }

    @Test fun `save directory file name is fixed`() {
        assertEquals("SAVEGAME.DIR", SaveStore.SAVEDIR_NAME)
    }

    @Test fun `readDirectory accepts a final line without CRLF`() {
        val store = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to "A\r\nB".encodeToByteArray()))
        store.readDirectory()
        assertEquals("A", store.title(SaveSlot(0)))
        assertEquals("B", store.title(SaveSlot(1)))
        assertEquals("", store.title(SaveSlot(2)))
    }
}
