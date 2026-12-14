package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.ResFile
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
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
        assertFailsWith<IllegalArgumentException> { classExports(res, "no_such_class_xyz") }
    }
}
