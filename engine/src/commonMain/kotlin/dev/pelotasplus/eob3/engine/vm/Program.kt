package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.Bytes

/**
 * One code resource.
 *
 * ```
 *  0  u16  size of this class's statics
 *  2  u32  resource id of the import dictionary
 *  6  u32  resource id of the export dictionary
 * 10  u32  resource id of the parent class, 0xFFFFFFFF for none
 * 14       message handlers, each a u16 auto-variable size followed by its code
 * ```
 */
class Program(val code: ResourceId, val bytes: ByteArray) {
    private val header = Bytes(bytes, "program ${code.value}")

    val staticSize: Int = header.u16(0)
    val imports: ResourceId = ResourceId(header.id(2))
    val exports: ResourceId = ResourceId(header.id(6))
    val parent: ResourceId? = header.u32(10).let { if (it == NO_PARENT) null else ResourceId(header.id(10)) }

    companion object {
        const val HEADER_SIZE = 14
        private const val NO_PARENT = 0xFFFFFFFFL
    }
}
