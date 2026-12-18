package dev.pelotasplus.eob3.engine.save

import kotlin.test.Test
import kotlin.test.assertEquals

class TransferFileTest {
    private fun createSav(configure: (ByteArray) -> Unit): ByteArray {
        val bytes = ByteArray(0x886 + 500 * 14)
        configure(bytes)
        return bytes
    }

    private fun putU16(bytes: ByteArray, at: Int, value: Int) {
        bytes[at] = (value and 0xFF).toByte()
        bytes[at + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putItem(bytes: ByteArray, id: Int, type: Int, bits: Int = 0, value: Int = 0) {
        val at = 0x886 + id * 14
        bytes[at + 2] = bits.toByte()
        bytes[at + 4] = type.toByte()
        bytes[at + 13] = value.toByte()
    }

    private fun putName(bytes: ByteArray, pc: Int, name: String) {
        val at = 0x16 + pc * 345
        name.forEachIndexed { i, c -> bytes[at + i] = c.code.toByte() }
    }

    @Test fun `player attributes read little-endian bytes from the opened record`() {
        val bytes = createSav { b ->
            putName(b, pc = 1, name = "Jack")
            b[0x16 + 345 + 12] = 11
            putU16(b, 0x16 + 345 + 27, 140)
        }
        val transfer = TransferFile(mapOf("CHARGEN\\CREATE.SAV" to bytes))
        assertEquals(bytes.size, transfer.open("CHARGEN/CREATE.SAV"))
        assertEquals('J'.code, transfer.playerAttrib(1, 2, 1))
        assertEquals(11, transfer.playerAttrib(1, 14, 1))
        assertEquals(140, transfer.playerAttrib(1, 29, 2))
        assertEquals(0, transfer.playerAttrib(0, 2, 1))
        assertEquals(0, transfer.playerAttrib(4, 2, 1))
        assertEquals(0, transfer.playerAttrib(1, -1, 1))
        assertEquals(0, transfer.playerAttrib(1, 2, 3))
    }

    @Test fun `player attributes sign extend bytes and words`() {
        val bytes = createSav { b ->
            b[0x14 + 12] = 0xFE.toByte()
            putU16(b, 0x14 + 27, 0xFFFF)
            b[0x14 + 30] = 0x7F
        }
        val transfer = TransferFile(mapOf("CREATE.SAV" to bytes))
        transfer.open("CREATE.SAV")
        assertEquals(-2, transfer.playerAttrib(0, 12, 1))
        assertEquals(-1, transfer.playerAttrib(0, 27, 2))
        assertEquals(0x7F, transfer.playerAttrib(0, 30, 1))
    }

    @Test fun `open maps NPC portraits, clamps signed portraits and title-cases names`() {
        val bytes = createSav { b ->
            putName(b, 0, "INSAL")
            b[0x14 + 345 * 0 + 36] = 5
            putName(b, 1, "SAN-RAAL")
            b[0x14 + 345 * 1 + 36] = 0xFE.toByte()
            putName(b, 2, "ALL CAPS")
            b[0x14 + 345 * 2 + 36] = 100
            putName(b, 3, "BOB")
            b[0x14 + 345 * 3 + 36] = 17
        }
        val transfer = TransferFile(mapOf("CREATE.SAV" to bytes))
        transfer.open("CREATE.SAV")
        assertEquals("Insal", transfer.playerAttrib(0, 2, 1).toChar().toString() + (1 until 5).joinToString("") { transfer.playerAttrib(0, 2 + it, 1).toChar().toString() })
        assertEquals(81, transfer.playerAttrib(0, 36, 1))
        assertEquals("San-Raal", (0 until 8).joinToString("") { transfer.playerAttrib(1, 2 + it, 1).toChar().toString() })
        assertEquals(84, transfer.playerAttrib(1, 36, 1))
        assertEquals("All Caps", (0 until 8).joinToString("") { transfer.playerAttrib(2, 2 + it, 1).toChar().toString() })
        assertEquals(86, transfer.playerAttrib(2, 36, 1))
        assertEquals("Bob", (0 until 3).joinToString("") { transfer.playerAttrib(3, 2 + it, 1).toChar().toString() })
        assertEquals(17, transfer.playerAttrib(3, 36, 1))
        assertEquals("INSAL", (0 until 5).joinToString("") { bytes[0x16 + it].toInt().toChar().toString() })

        val negative = createSav { b ->
            putName(b, 3, "BOB")
            b[0x14 + 345 * 3 + 36] = 0xFE.toByte()
        }
        val clamped = TransferFile(mapOf("CREATE.SAV" to negative))
        clamped.open("CREATE.SAV")
        assertEquals(86, clamped.playerAttrib(3, 36, 1))
    }

    @Test fun `items map through the original slot table and signed attributes`() {
        val bytes = createSav { b ->
            putItem(b, 1, type = 22, bits = 5, value = -3)
            putItem(b, 2, type = 1, bits = 7, value = 2)
            putItem(b, 3, type = 0xFE, bits = 0, value = -1)
            putItem(b, 4, type = 0xFE, bits = 0xFF, value = -1)
            val inv = 0x16 + 219
            putU16(b, inv + 2 * 2, 1) // slot 0 -> CS slot 2
            putU16(b, inv + 0 * 2, 2) // slot 16 -> CS slot 0
            putU16(b, inv + 17 * 2, 2) // slot 14 -> CS slot 17
            putU16(b, inv + 26 * 2, 4) // slot 18 -> CS slot 26
            putU16(b, inv + 1 * 2, 3) // slot 20 -> CS slot 1
            putU16(b, inv + 3 * 2, 0xFFFF) // slot 1 empty sentinel
        }
        val transfer = TransferFile(mapOf("CHARGEN\\CREATE.SAV" to bytes))
        assertEquals(bytes.size, transfer.open("CHARGEN\\CREATE.SAV"))
        assertEquals(5, transfer.itemAttrib(0, 0, 0))
        assertEquals(22, transfer.itemAttrib(0, 0, 1))
        assertEquals(-3, transfer.itemAttrib(0, 0, 2))
        assertEquals(-1, transfer.itemAttrib(0, 0, 7))
        assertEquals(1, transfer.itemAttrib(0, 16, 1))
        assertEquals(2, transfer.itemAttrib(0, 14, 2))
        assertEquals(255, transfer.itemAttrib(0, 18, 0))
        assertEquals(-2, transfer.itemAttrib(0, 18, 1))
        assertEquals(-1, transfer.itemAttrib(0, 18, 2))
        assertEquals(-2, transfer.itemAttrib(0, 20, 1))
        assertEquals(-1, transfer.itemAttrib(0, 1, 0))
        assertEquals(-1, transfer.itemAttrib(0, 1, 1))
        assertEquals(-1, transfer.itemAttrib(0, 1, 2))
        assertEquals(-1, transfer.itemAttrib(0, 26, 1))
        assertEquals(-1, transfer.itemAttrib(0, -1, 1))
        assertEquals(-1, transfer.itemAttrib(4, 0, 1))
    }

    @Test fun `arrow_count walks low-id chains and treats negative links as empty`() {
        val bytes = createSav { b ->
            putItem(b, 1, type = 16)
            putItem(b, 2, type = 16)
            putItem(b, 3, type = 16)
            putItem(b, 4, type = 16)
            putItem(b, 5, type = 16)
            val inv = 0x16 + 219
            putU16(b, inv + 16 * 2, 1)
            putU16(b, 0x886 + 1 * 14 + 10, 2)
            putU16(b, 0x886 + 2 * 14 + 10, 3)
            putU16(b, 0x886 + 3 * 14 + 10, 1)
            putU16(b, inv + 345 + 16 * 2, 0xFFFF)
            putU16(b, inv + 2 * 345 + 16 * 2, 4)
            putU16(b, 0x886 + 4 * 14 + 10, 4)
            putU16(b, inv + 3 * 345 + 16 * 2, 5)
            putU16(b, 0x886 + 5 * 14 + 10, 0xFFFF)
        }
        val transfer = TransferFile(mapOf("CREATE.SAV" to bytes))
        transfer.open("CREATE.SAV")
        assertEquals(3, transfer.arrowCount(0))
        assertEquals(0, transfer.arrowCount(1))
        assertEquals(1, transfer.arrowCount(2))
        assertEquals(1, transfer.arrowCount(3))
        assertEquals(0, transfer.arrowCount(-1))
        assertEquals(0, transfer.arrowCount(4))
    }

    @Test fun `missing and closed transfer files read empty`() {
        val bytes = createSav { b -> putName(b, 0, "Joe") }
        val transfer = TransferFile(mapOf("CHARGEN\\CREATE.SAV" to bytes))
        assertEquals(0, transfer.open("TRANSFER.SAV"))
        assertEquals(-1, transfer.itemAttrib(0, 0, 1))
        assertEquals(0, transfer.playerAttrib(0, 2, 1))
        assertEquals(bytes.size, transfer.open("CHARGEN\\CREATE.SAV"))
        assertEquals('J'.code, transfer.playerAttrib(0, 2, 1))
        transfer.close()
        assertEquals(0, transfer.playerAttrib(0, 2, 1))
    }
}
