package dev.pelotasplus.eob3.engine.save

import kotlin.test.Test
import kotlin.test.assertEquals

class TransferFileTest {
    private fun createSav(configure: (ByteArray) -> Unit): ByteArray {
        val bytes = ByteArray(0x894 + 10 * 14)
        configure(bytes)
        return bytes
    }

    private fun putU16(bytes: ByteArray, at: Int, value: Int) {
        bytes[at] = (value and 0xFF).toByte()
        bytes[at + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putItem(bytes: ByteArray, id: Int, type: Int, bits: Int = 0, value: Int = 0) {
        val at = 0x894 + (id - 434) * 14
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

    @Test fun `items are classified into equipment slots and read back`() {
        val bytes = createSav { b ->
            putItem(b, 434, type = 22, bits = 5, value = -3)
            putItem(b, 435, type = 41)
            putItem(b, 436, type = 13)
            putItem(b, 437, type = 2)
            putItem(b, 438, type = 28)
            putItem(b, 439, type = 16)
            putItem(b, 440, type = 99)
            val inv = 0x16 + 219
            listOf(434, 435, 436, 437, 438, 439, 440).forEachIndexed { i, id ->
                putU16(b, inv + i * 2, id)
            }
        }
        val transfer = TransferFile(mapOf("CHARGEN\\CREATE.SAV" to bytes))
        assertEquals(bytes.size, transfer.open("CHARGEN\\CREATE.SAV"))
        assertEquals(5, transfer.itemAttrib(0, 14, 0))
        assertEquals(22, transfer.itemAttrib(0, 14, 1))
        assertEquals(-3, transfer.itemAttrib(0, 14, 2))
        assertEquals(41, transfer.itemAttrib(0, 0, 1))
        assertEquals(-1, transfer.itemAttrib(0, 1, 1))
        assertEquals(13, transfer.itemAttrib(0, 16, 1))
        assertEquals(2, transfer.itemAttrib(0, 20, 1))
        assertEquals(28, transfer.itemAttrib(0, 21, 1))
        assertEquals(16, transfer.itemAttrib(0, 22, 1))
        assertEquals(-1, transfer.itemAttrib(0, 2, 1))
        assertEquals(0, transfer.itemAttrib(0, 14, 7))
    }

    @Test fun `two-handed sword blocks the left hand slot`() {
        val bytes = createSav { b ->
            putItem(b, 440, type = 45)
            putItem(b, 441, type = 5)
            putU16(b, 0x16 + 219, 440)
            putU16(b, 0x16 + 219 + 2, 441)
        }
        val transfer = TransferFile(mapOf("CREATE.SAV" to bytes))
        assertEquals(bytes.size, transfer.open("CREATE.SAV"))
        assertEquals(45, transfer.itemAttrib(0, 16, 1))
        assertEquals(-1, transfer.itemAttrib(0, 20, 1))
        assertEquals(0, transfer.itemAttrib(0, 20, 0))
        assertEquals(5, transfer.itemAttrib(0, 0, 1))
    }

    @Test fun `arrow_count walks the quiver chain from inventory slot 16`() {
        val bytes = createSav { b ->
            putItem(b, 434, type = 16)
            putItem(b, 435, type = 16)
            putItem(b, 436, type = 16)
            val inv = 0x16 + 219
            putU16(b, inv + 16 * 2, 434)
            putU16(b, 0x894 + (434 - 434) * 14 + 10, 435)
            putU16(b, 0x894 + (435 - 434) * 14 + 10, 436)
            putU16(b, 0x894 + (436 - 434) * 14 + 10, 434)
        }
        val transfer = TransferFile(mapOf("CREATE.SAV" to bytes))
        transfer.open("CREATE.SAV")
        assertEquals(3, transfer.arrowCount(0))
        assertEquals(0, transfer.arrowCount(1))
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
