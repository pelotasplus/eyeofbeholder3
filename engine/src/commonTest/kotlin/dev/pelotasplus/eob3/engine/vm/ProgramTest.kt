package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFormatException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProgramTest {
    @Test fun `parses the header fields and treats all-ones as no parent`() {
        val bytes = Le().u16(12).u32(11).u32(12).u32(13).bytes(0xAA).toByteArray()
        val program = Program(ResourceId(10), bytes)
        assertEquals(12, program.staticSize)
        assertEquals(ResourceId(11), program.imports)
        assertEquals(ResourceId(12), program.exports)
        assertEquals(ResourceId(13), program.parent)
        assertNull(Program(ResourceId(10), Le().u16(0).u32(0).u32(0).u32(0xFFFFFFFFL).toByteArray()).parent)
    }

    @Test fun `rejects a truncated header and resource ids past an int`() {
        fun check(bytes: ByteArray, message: String) {
            val err = assertFailsWith<ResFormatException> { Program(ResourceId(10), bytes) }
            assertEquals(message, err.message)
        }
        check(ByteArray(13), "program 10: needs 4 bytes at 10, has 13")
        check(
            Le().u16(0).u32(0x80000000L).u32(0).u32(0xFFFFFFFFL).toByteArray(),
            "program 10: resource id 2147483648 at 2 is out of range",
        )
        check(
            Le().u16(0).u32(0).u32(0x80000000L).u32(0xFFFFFFFFL).toByteArray(),
            "program 10: resource id 2147483648 at 6 is out of range",
        )
        check(
            Le().u16(0).u32(0).u32(0).u32(0x80000000L).toByteArray(),
            "program 10: resource id 2147483648 at 10 is out of range",
        )
    }
}
