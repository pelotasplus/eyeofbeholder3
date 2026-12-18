package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.latin1
import kotlin.jvm.JvmInline

class VmFault(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

@JvmInline
value class RegionId(val value: Int) {
    override fun toString() = "region $value"
}

/**
 * A script's 32-bit pointer: the high half names a region, the low half is the offset in it.
 * Region 0 is low memory, so a number a script writes as an address lands there.
 */
@JvmInline
value class VmPointer(val raw: Int) {
    val region: RegionId get() = RegionId(raw ushr 16)
    val offset: Int get() = raw and 0xFFFF

    /** Stays in the same region: an offset that would leave it is a fault, not the next region. */
    operator fun plus(bytes: Int): VmPointer {
        val moved = offset + bytes
        if (moved !in 0..0xFFFF) throw VmFault("$this + $bytes leaves its region")
        return of(region, moved)
    }

    override fun toString() = "${region.value.toString(16)}:${offset.toString(16)}"

    companion object {
        fun of(region: RegionId, offset: Int) = VmPointer((region.value shl 16) or (offset and 0xFFFF))
    }
}

enum class RegionKind { LOW_MEMORY, STACK, INSTANCE, CODE, BUFFER }

class Memory(lowMemory: ByteArray = ByteArray(REGION_LIMIT)) {
    private class Region(val kind: RegionKind, val bytes: ByteArray)

    private val regions = arrayOfNulls<Region>(LAST_REGION + 1)
    private var lowestFree = FIRST_REGION

    init {
        require(lowMemory.size == REGION_LIMIT) { "low memory is ${lowMemory.size} bytes, not $REGION_LIMIT" }
        regions[0] = Region(RegionKind.LOW_MEMORY, lowMemory)
    }

    fun allocate(kind: RegionKind, size: Int): VmPointer {
        if (size !in 0..REGION_LIMIT) throw VmFault("cannot allocate $size bytes in one region")
        val id = (lowestFree..LAST_REGION).firstOrNull { regions[it] == null }
            ?: (1 until FIRST_REGION).firstOrNull { regions[it] == null }
            ?: throw VmFault("out of regions")
        regions[id] = Region(kind, ByteArray(size))
        lowestFree = if (id >= FIRST_REGION) id + 1 else lowestFree
        return VmPointer.of(RegionId(id), 0)
    }

    fun load(kind: RegionKind, bytes: ByteArray): VmPointer {
        val p = allocate(kind, bytes.size)
        bytes.copyInto(region(p).bytes)
        return p
    }

    fun free(region: RegionId) {
        if (region.value == 0) throw VmFault("low memory cannot be freed")
        if (regions.getOrNull(region.value) == null) throw VmFault("$region is not allocated")
        regions[region.value] = null
        if (region.value >= FIRST_REGION) lowestFree = minOf(lowestFree, region.value)
    }

    fun kindOf(p: VmPointer): RegionKind = region(p).kind

    fun u8(p: VmPointer): Int = at(p, 1)[p.offset].toInt() and 0xFF

    fun u16(p: VmPointer): Int {
        val b = at(p, 2)
        return (b[p.offset].toInt() and 0xFF) or ((b[p.offset + 1].toInt() and 0xFF) shl 8)
    }

    fun u32(p: VmPointer): Int {
        at(p, 4)
        return u16(p) or (u16(p + 2) shl 16)
    }

    /** The bytes from [p] up to a NUL or the region's end, one character each. */
    fun cString(p: VmPointer): String {
        val bytes = at(p, 1)
        val end = (p.offset until bytes.size).firstOrNull { bytes[it].toInt() == 0 } ?: bytes.size
        return latin1(bytes.copyOfRange(p.offset, end))
    }

    fun setU8(p: VmPointer, value: Int) {
        at(p, 1)[p.offset] = value.toByte()
    }

    fun setU16(p: VmPointer, value: Int) {
        val b = at(p, 2)
        b[p.offset] = value.toByte()
        b[p.offset + 1] = (value ushr 8).toByte()
    }

    fun setU32(p: VmPointer, value: Int) {
        at(p, 4)
        setU16(p, value)
        setU16(p + 2, value ushr 16)
    }

    private fun region(p: VmPointer): Region =
        regions.getOrNull(p.region.value) ?: throw VmFault("$p: ${p.region} is not allocated")

    private fun at(p: VmPointer, width: Int): ByteArray {
        val bytes = region(p).bytes
        if (p.offset + width > bytes.size) throw VmFault("$p: $width bytes past the end of a ${bytes.size}-byte region")
        return bytes
    }

    companion object {
        const val REGION_LIMIT = 65536

        /** Starts above 0x1000 so allocated pointers never collide with small integer thresholds. */
        private const val FIRST_REGION = 0x1000

        /** 0xFFFF is left out, so the high half of a pointer is never all ones. */
        private const val LAST_REGION = 0xFFFE
    }
}
