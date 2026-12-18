package dev.pelotasplus.eob3.engine.res

/**
 * An AESOP resource file (`EYE.RES`), read whole from memory.
 *
 * File header, 36 bytes:
 * ```
 *  0  char[16]  signature, NUL-terminated ("AESOP/16 V1.00")
 * 16  u32       file size
 * 20  u32       lost space (bytes no longer referenced)
 * 24  u32       offset of the first directory block
 * 28  u32       creation time, DOS packed
 * 32  u32       modification time, DOS packed
 * ```
 *
 * Directory block, 644 bytes, chained:
 * ```
 *   0  u32        offset of the next block, 0 for the last
 *   4  u8[128]    storage flags per slot (1 = unused, 2 = deleted)
 * 132  u32[128]   offset of each slot's entry
 * ```
 * Slot `n` of block `b` is resource id `b * 128 + n`.
 *
 * Entry: `u32 timestamp, u32 attributes, u32 size`, then `size` bytes of payload.
 *
 * Resources 0–3 are dictionaries (see [table]); resource 0 maps every resource name to its id.
 */
class ResFile(bytes: ByteArray) {
    private val b = Bytes(bytes, "EYE.RES")

    val signature: String
    val fileSize: Int
    val directoryBlockCount: Int
    private val entries: List<ResEntry>
    private val byId: Map<Int, ResEntry>
    private val names: Map<String, Int> by lazy { buildNames() }

    init {
        b.need(0, HEADER_SIZE)
        signature = b.cString(0, 16)
        if (!signature.startsWith("AESOP/")) b.fail("signature is \"$signature\", not AESOP")
        val declared = b.u32(16)
        if (declared != bytes.size.toLong()) b.fail("header says $declared bytes, have ${bytes.size}")
        fileSize = declared.toInt()

        val found = mutableListOf<ResEntry>()
        val seenBlocks = mutableSetOf<Int>()
        var block = b.offset(24)
        var blockIndex = 0
        while (block != 0) {
            if (block < HEADER_SIZE) b.fail("directory block at $block is inside the header")
            if (!seenBlocks.add(block)) b.fail("directory chain loops at $block")
            b.need(block, BLOCK_SIZE)
            for (slot in 0 until SLOTS_PER_BLOCK) {
                val flags = b.u8(block + 4 + slot)
                if (flags and (SA_UNUSED or SA_DELETED) != 0) continue
                val at = b.offset(block + 4 + SLOTS_PER_BLOCK + slot * 4)
                if (at < HEADER_SIZE) b.fail("resource ${blockIndex * SLOTS_PER_BLOCK + slot} is inside the header")
                val size = b.u32(at + 8)
                if (at + ENTRY_HEADER_SIZE + size > bytes.size) {
                    b.fail("resource ${blockIndex * SLOTS_PER_BLOCK + slot} runs past the end")
                }
                found += ResEntry(
                    id = blockIndex * SLOTS_PER_BLOCK + slot,
                    offset = at,
                    timestamp = b.u32(at),
                    attributes = b.u32(at + 4),
                    size = size.toInt(),
                )
            }
            blockIndex++
            block = b.offset(block)
        }
        directoryBlockCount = blockIndex
        entries = found
        byId = found.associateBy { it.id }
    }

    fun entries(): List<ResEntry> = entries.toList()

    fun nameToId(): Map<String, Int> = names.toMap()

    operator fun contains(id: Int): Boolean = id in byId

    fun bytesOf(id: Int): ByteArray {
        val e = byId[id] ?: throw IllegalArgumentException("no resource $id")
        return b.slice(e.offset + ENTRY_HEADER_SIZE, e.size)
    }

    fun bytesOf(name: String): ByteArray =
        bytesOf(names[name] ?: throw IllegalArgumentException("no resource named \"$name\""))

    /**
     * A dictionary resource as (key, value) pairs, chain by chain, each chain front to back.
     *
     * ```
     * u16          hash modulus n
     * u32[n]       offset of each hash chain from the start, 0 if empty
     * chains       one after another: (u16 len, key incl. NUL, u16 len, value incl. NUL)*,
     *              each chain ended by a u16 0; the first 0 where a chain would start ends it all
     * ```
     */
    fun table(resourceId: Int): List<Pair<String, String>> = parseDictionary(bytesOf(resourceId), "resource $resourceId")

    private fun buildNames(): Map<String, Int> {
        if (ROED !in byId) b.fail("has no name table (resource $ROED)")
        val out = LinkedHashMap<String, Int>()
        for ((key, value) in table(ROED)) {
            val id = value.toIntOrNull() ?: b.fail("name \"$key\" maps to \"$value\", not a number")
            out[key] = id
        }
        return out
    }

    companion object {
        const val HEADER_SIZE = 36
        const val ENTRY_HEADER_SIZE = 12
        const val SLOTS_PER_BLOCK = 128
        const val BLOCK_SIZE = 4 + SLOTS_PER_BLOCK + SLOTS_PER_BLOCK * 4
        private const val SA_UNUSED = 1
        private const val SA_DELETED = 2

        /** The resource that names every other resource. */
        const val ROED = 0

        internal fun parseDictionary(data: ByteArray, what: String): List<Pair<String, String>> {
            val d = Bytes(data, what)
            val modulus = d.u16(0)
            if (modulus == 0) d.fail("has no hash chains")
            var at = 2 + modulus * 4
            val out = mutableListOf<Pair<String, String>>()
            if (d.u16(at) == 0) return out
            while (true) {
                val keyLen = d.u16(at)
                at += 2
                if (keyLen == 0) {
                    val next = d.u16(at)
                    if (next == 0) return out
                    continue
                }
                val key = d.cString(at, keyLen)
                at += keyLen
                val valueLen = d.u16(at)
                at += 2
                val value = d.cString(at, valueLen)
                at += valueLen
                out += key to value
            }
        }
    }
}

data class ResEntry(val id: Int, val offset: Int, val timestamp: Long, val attributes: Long, val size: Int)
