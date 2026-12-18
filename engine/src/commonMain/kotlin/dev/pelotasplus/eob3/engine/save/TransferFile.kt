package dev.pelotasplus.eob3.engine.save

/**
 * Reads the character-transfer save opened by `open_transfer_file`
 * (`CHARGEN\CREATE.SAV` for "Gather a New Party", `TRANSFER.SAV` for an Eye II
 * import). The file has four fixed 345-byte PC records at 0x16 and a party item
 * array of 14-byte EOB1 records at 0x894, indexed from item id 434.
 */
class TransferFile(files: Map<String, ByteArray> = emptyMap()) {
    private val files: Map<String, ByteArray> = files.mapKeys { normalize(it.key) }
    private var data: ByteArray = ByteArray(0)
    private val placement: Array<IntArray> = Array(PC_COUNT) { IntArray(INV_SLOTS) { EMPTY } }

    /** Opens [name], returning its byte size, or 0 when it is missing or empty. */
    fun open(name: String): Int {
        data = files[normalize(name)]?.copyOf() ?: ByteArray(0)
        rebuildPlacement()
        return data.size
    }

    fun close() {
        data = ByteArray(0)
        rebuildPlacement()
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
        return value
    }

    fun itemAttrib(pc: Int, slot: Int, attr: Int): Int {
        if (pc !in 0 until PC_COUNT || slot !in 0 until INV_SLOTS) return emptyValue(attr)
        val csSlot = placement[pc][slot]
        if (csSlot !in 0 until INV_SLOTS) return emptyValue(attr)
        val id = itemId(pc, csSlot)
        if (id < ITEM_ID_BASE) return emptyValue(attr)
        val record = ITEM_ARRAY_BASE + (id - ITEM_ID_BASE) * ITEM_RECORD_SIZE
        if (record + ITEM_RECORD_SIZE > data.size) return emptyValue(attr)
        return when (attr) {
            0 -> data[record + 2].toInt() and 0xFF
            1 -> data[record + 4].toInt() and 0xFF
            2 -> data[record + 13].toInt()
            else -> 0
        }
    }

    fun arrowCount(pc: Int): Int {
        if (pc !in 0 until PC_COUNT) return 0
        val slotAt = PC_BASE + 2 + pc * PC_STRIDE + INV_OFFSET + QUIVER_SLOT * 2
        if (slotAt + 1 >= data.size) return 0
        val head = u16(slotAt)
        if (head <= 0) return 0
        var current = head
        var count = 0
        while (count < MAX_ARROW_CHAIN) {
            val record = ITEM_ARRAY_BASE + (current - ITEM_ID_BASE) * ITEM_RECORD_SIZE
            if (current < ITEM_ID_BASE || record + ITEM_RECORD_SIZE > data.size) break
            val next = u16(record + NEXT_INDEX_OFFSET)
            count++
            if (next == head || next <= 0) break
            current = next
        }
        return count
    }

    private fun emptyValue(attr: Int) = if (attr == 1) -1 else 0

    private fun itemId(pc: Int, csSlot: Int): Int {
        val slotAt = PC_BASE + 2 + pc * PC_STRIDE + INV_OFFSET + csSlot * 2
        if (slotAt + 1 >= data.size) return 0
        return u16(slotAt)
    }

    private fun itemTypeAtCsSlot(pc: Int, csSlot: Int): Int {
        val id = itemId(pc, csSlot)
        if (id < ITEM_ID_BASE) return -1
        val record = ITEM_ARRAY_BASE + (id - ITEM_ID_BASE) * ITEM_RECORD_SIZE
        if (record + ITEM_RECORD_SIZE > data.size) return -1
        return data[record + 4].toInt() and 0xFF
    }

    private fun rebuildPlacement() {
        for (pc in 0 until PC_COUNT) placement[pc].fill(EMPTY)
        if (data.isEmpty()) return
        for (pc in 0 until PC_COUNT) {
            fun free(slot: Int) = placement[pc][slot] == EMPTY
            fun pick(slots: IntArray): Int = slots.firstOrNull { free(it) } ?: -1
            fun fallback(): Int = (0 until BACKPACK_SLOTS).firstOrNull { free(it) } ?: -1
            for (csSlot in 0 until INV_SLOTS) {
                val type = itemTypeAtCsSlot(pc, csSlot)
                if (type < 0) continue
                val itemClass = table123Class(type)
                if (itemClass == 0) continue
                var target = when (categoryForClass(itemClass)) {
                    SlotCategory.WEAPON, SlotCategory.RANGED -> pick(intArrayOf(16, 20))
                    SlotCategory.WEAPON_2H -> {
                        val t = pick(intArrayOf(16))
                        if (t == 16) placement[pc][20] = BLOCKED
                        t
                    }
                    SlotCategory.BODY -> pick(intArrayOf(14))
                    SlotCategory.HELMET -> pick(intArrayOf(25))
                    SlotCategory.SHIELD -> pick(intArrayOf(20, 16))
                    SlotCategory.BOOTS -> pick(intArrayOf(19))
                    SlotCategory.RING -> pick(intArrayOf(17, 18))
                    SlotCategory.BRACERS -> pick(intArrayOf(15))
                    SlotCategory.NECKLACE -> pick(intArrayOf(24))
                    SlotCategory.AMMO, SlotCategory.CARRIED -> pick(intArrayOf(21, 22, 23))
                    SlotCategory.NONE -> -1
                }
                if (target < 0) target = fallback()
                if (target >= 0) placement[pc][target] = csSlot
            }
        }
    }

    private enum class SlotCategory { NONE, WEAPON, WEAPON_2H, RANGED, AMMO, BODY, HELMET, SHIELD, BOOTS, RING, BRACERS, NECKLACE, CARRIED }

    private fun categoryForClass(cls: Int): SlotCategory = when (cls) {
        1323, 1324, 1325, 1326, 1328, 1329, 1330, 1331, 1332, 1354, 1356 -> SlotCategory.WEAPON
        1353 -> SlotCategory.WEAPON_2H
        1327, 1333 -> SlotCategory.RANGED
        1334, 1335, 1336 -> SlotCategory.AMMO
        1337, 1338, 1340, 1341, 1342, 1349 -> SlotCategory.BODY
        1339 -> SlotCategory.HELMET
        1343 -> SlotCategory.SHIELD
        1348 -> SlotCategory.BOOTS
        1350 -> SlotCategory.RING
        1351 -> SlotCategory.BRACERS
        1352, 1355 -> SlotCategory.NECKLACE
        1344, 1345, 1346, 1347 -> SlotCategory.CARRIED
        else -> SlotCategory.NONE
    }

    private fun u16(at: Int): Int =
        (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val PC_COUNT = 4
        const val PC_START = 0x16
        const val PC_BASE = PC_START - 2
        const val PC_STRIDE = 345
        const val INV_OFFSET = 219
        const val INV_SLOTS = 26
        const val BACKPACK_SLOTS = 14
        const val ITEM_ARRAY_BASE = 0x894
        const val ITEM_ID_BASE = 434
        const val ITEM_RECORD_SIZE = 14
        const val QUIVER_SLOT = 16
        const val NEXT_INDEX_OFFSET = 10
        const val MAX_ARROW_CHAIN = 600
        const val EMPTY = -1
        const val BLOCKED = -2

        fun normalize(name: String): String = name.replace('\\', '/').trimStart('/').uppercase()

        fun table123Class(type: Int): Int = when (type) {
            0 -> 1323
            1 -> 1324
            2 -> 1325
            5 -> 1326
            7 -> 1327
            9 -> 1328
            10 -> 1329
            11 -> 1330
            12 -> 1331
            13 -> 1332
            14 -> 1333
            15 -> 1334
            16 -> 1335
            18 -> 1336
            19 -> 1337
            20 -> 1338
            21 -> 1339
            22 -> 1340
            24 -> 1341
            25 -> 1342
            27 -> 1343
            28 -> 1344
            29 -> 1345
            30 -> 1346
            31 -> 1347
            32 -> 1348
            41 -> 1349
            42 -> 1350
            43 -> 1351
            44 -> 1352
            45 -> 1353
            50 -> 1354
            59 -> 1355
            60 -> 1356
            else -> 0
        }
    }
}
