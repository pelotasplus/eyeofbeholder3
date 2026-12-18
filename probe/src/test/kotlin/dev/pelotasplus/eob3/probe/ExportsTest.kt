package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.ResFile
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExportsTest {
    @Test fun `classExports reads kernel exports from EYE RES and rejects unknown class`() {
        val eyeRes = File("../EOB3/EYE.RES")
        assumeTrue(eyeRes.isFile, "game data not staged")
        val res = ResFile(eyeRes.readBytes())
        val kernelExports = classExports(res, "kernel").toMap()
        assertTrue("B:party_lvl" in kernelExports)
        assertTrue("B:party_x" in kernelExports)
        assertTrue("B:party_y" in kernelExports)
        assertEquals(
            "no class named \"no_such_class_xyz\"",
            assertFailsWith<IllegalArgumentException> { classExports(res, "no_such_class_xyz") }.message,
        )
    }

    @Test fun `classExports reads exports from a synthetic class`() {
        val bytes = SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("door" to "1")),
            1 to Le().u16(0).u32(2).u32(3).u32(0xFFFFFFFFL).toByteArray(),
            2 to dictionary(emptyList()),
            3 to dictionary(listOf("B:x" to "4")),
        ))
        val res = ResFile(bytes)
        assertEquals(listOf("B:x" to "4"), classExports(res, "door"))
        val err = assertFailsWith<IllegalArgumentException> { classExports(res, "missing") }
        assertEquals("no class named \"missing\"", err.message)
    }
}
