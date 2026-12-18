package dev.pelotasplus.eob3.engine.save

/**
 * Reads the character-transfer save opened by `open_transfer_file`
 * (`CHARGEN\CREATE.SAV` for "Gather a New Party", `TRANSFER.SAV` for an Eye II
 * import). The file has four fixed 345-byte PC records at 0x16 and a party item
 * array of 14-byte EOB1 records at 0x886 for item 0 (item 1 at 0x894).
 */
class TransferFile(files: Map<String, ByteArray> = emptyMap()) {
    private val files: Map<String, ByteArray> = files.mapKeys { normalize(it.key) }
    private var data: ByteArray = ByteArray(0)

    /** Opens [name], returning its byte size, or 0 when it is missing or empty. */
    fun open(name: String): Int {
        data = files[normalize(name)]?.copyOf() ?: ByteArray(0)
        applyIdentityFixups()
        return data.size
    }

    fun close() {
        data = ByteArray(0)
    }

    fun playerAttrib(pc: Int, attr: Int, size: Int): Int {
        if (pc !in 0 until PC_COUNT || attr < 0 || (size != 1 && size != 2 && size != 4)) return 0
        val start = PC_BASE + pc * PC_STRIDE + attr
        var value = 0
        for (i in 0 until size) {
            val at = start + i
            if (at >= data.size) break
            value = value or ((data[at].toInt() and 0xFF) shl (8 * i))
        }
        return when (size) {
            1 -> value.toByte().toInt()
            2 -> value.toShort().toInt()
            else -> value
        }
    }

    fun itemAttrib(pc: Int, slot: Int, attr: Int): Int {
        if (pc !in 0 until PC_COUNT || slot !in SLOT_XLAT.indices || attr !in 0..2) return -1
        val id = itemId(pc, SLOT_XLAT[slot])
        if (id <= 0) return -1
        val record = ITEM_ARRAY_BASE + id * ITEM_RECORD_SIZE
        if (record + ITEM_RECORD_SIZE > data.size) return -1
        return when (attr) {
            0 -> data[record + 2].toInt() and 0xFF
            1 -> data[record + 4].toInt()
            2 -> data[record + 13].toInt()
            else -> -1
        }
    }

    fun arrowCount(pc: Int): Int {
        if (pc !in 0 until PC_COUNT) return 0
        val head = itemId(pc, QUIVER_SLOT)
        if (head <= 0) return 0
        var current = head
        var count = 0
        while (count < MAX_ARROW_CHAIN) {
            val record = ITEM_ARRAY_BASE + current * ITEM_RECORD_SIZE
            if (current <= 0 || record + ITEM_RECORD_SIZE > data.size) break
            val next = s16(record + NEXT_INDEX_OFFSET)
            count++
            if (next == head || next <= 0) break
            current = next
        }
        return count
    }

    private fun applyIdentityFixups() {
        for (pc in 0 until PC_COUNT) {
            val base = PC_BASE + pc * PC_STRIDE
            val nameAt = base + 2
            val portraitAt = base + 36
            if (portraitAt >= data.size) continue
            val name = readName(nameAt)
            val mapped = NPC_PORTRAITS[name.uppercase()]
            if (mapped != null) {
                data[portraitAt] = mapped.toByte()
            } else {
                val portrait = data[portraitAt].toInt()
                if (portrait < 0 || portrait > MAX_PORTRAIT) data[portraitAt] = MAX_PORTRAIT.toByte()
            }
            for (i in 1 until name.length) {
                val at = nameAt + i
                val prev = data[nameAt + i - 1].toInt() and 0xFF
                val c = data[at].toInt() and 0xFF
                if (isAsciiLetter(prev) && c in 'A'.code..'Z'.code) {
                    data[at] = (c + 32).toByte()
                }
            }
        }
    }

    private fun readName(at: Int): String {
        val chars = StringBuilder()
        val limit = minOf(data.size, at + MAX_NAME_LEN)
        for (i in at until limit) {
            val b = data[i].toInt() and 0xFF
            if (b == 0) break
            chars.append(b.toChar())
        }
        return chars.toString()
    }

    private fun isAsciiLetter(c: Int): Boolean = c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code

    private fun itemId(pc: Int, rawSlot: Int): Int {
        val slotAt = PC_BASE + 2 + pc * PC_STRIDE + INV_OFFSET + rawSlot * 2
        if (slotAt + 1 >= data.size) return 0
        return s16(slotAt)
    }

    private fun u16(at: Int): Int =
        (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

    private fun s16(at: Int): Int = u16(at).toShort().toInt()

    private companion object {
        const val PC_COUNT = 4
        const val PC_START = 0x16
        const val PC_BASE = PC_START - 2
        const val PC_STRIDE = 345
        const val INV_OFFSET = 219
        const val ITEM_ARRAY_BASE = 0x886
        const val ITEM_RECORD_SIZE = 14
        const val QUIVER_SLOT = 16
        const val NEXT_INDEX_OFFSET = 10
        const val MAX_ARROW_CHAIN = 600
        const val MAX_NAME_LEN = 32
        const val MAX_PORTRAIT = 86
        val NPC_PORTRAITS = mapOf(
            "INSAL" to 81,
            "CALANDRA" to 82,
            "SHORN" to 83,
            "SAN-RAAL" to 84,
            "TANGLOR" to 85,
            "AMBER" to 86,
        )
        val SLOT_XLAT = intArrayOf(
            2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 17, 18,
            0, 25, 26, 21, 1, 22, 23, 24, 20, 19,
        )

        fun normalize(name: String): String = name.replace('\\', '/').trimStart('/').uppercase()
    }
}
