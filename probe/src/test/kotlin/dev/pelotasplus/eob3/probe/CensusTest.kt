package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CensusTest {
    private val res = GameData.res
    private val all by lazy { census(res!!) }

    @Test fun `376 objects, each with code`() {
        assumeTrue(res != null, "game data not staged")
        assertEquals(376, all.size)
        assertTrue(all.all { it.codeId > 0 })
    }

    @Test fun `names without both import and export tables are ignored`() {
        val code = Le().u16(0).u32(2).u32(3).u32(0xFFFFFFFFL).toByteArray()
        val bytes = SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf(
                "door" to "1", "door.IMPT" to "2", "door.EXPT" to "3", "orphan" to "1",
                "half" to "1", "half.IMPT" to "2", "exptonly" to "1", "exptonly.EXPT" to "3",
            )),
            1 to code,
            2 to dictionary(emptyList()),
            3 to dictionary(emptyList()),
        ))
        assertEquals(listOf("door"), census(ResFile(bytes)).map { it.name })
    }

    @Test fun `a built object splits its imports`() {
        val objects = census(ResFile(SyntheticRes.withObject("door", listOf("C:launch", "W:hp", "B:flag"))))
        val door = objects.single()
        assertEquals("door", door.name)
        assertEquals(listOf("launch"), door.calls)
        assertEquals(listOf("W:hp", "B:flag"), door.vars)
        assertEquals(2, door.importId)
        assertEquals(3, door.exportId)
        assertEquals(null, door.parentId)
    }

    @Test fun `an import that is neither a call nor a variable fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("X:bad"))
        val err = assertFailsWith<ResFormatException> { census(ResFile(bytes)) }
        assertEquals("door imports \"X:bad\", which is neither a call nor a variable", err.message)
    }

    @Test fun `an import table id past any resource fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), importId = 0x80000002L)
        assertEquals(
            "code door: resource id 2147483650 at 2 is out of range",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `an import table that is not there fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), importId = 77)
        assertEquals(
            "code door: import table 77 is not in the file",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `a malformed export table fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), exportId = 1)
        val err = assertFailsWith<ResFormatException> { census(ResFile(bytes)) }
        assertEquals("resource 1: has no hash chains", err.message)
    }

    @Test fun `an export table that is not there fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), exportId = 77)
        assertEquals(
            "code door: export table 77 is not in the file",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `a parent that is not there fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), parent = 77)
        assertEquals(
            "code door: parent 77 is not in the file",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `a name that points at no code fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), codeId = 77)
        assertEquals(
            "code door: resource 77 is not in the file",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `a valid parent resource id is recorded`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), parent = 1)
        assertEquals(1, census(ResFile(bytes)).single().parentId)
    }

    @Test fun `a parent id past any resource fails loudly`() {
        val bytes = SyntheticRes.withObject("door", listOf("C:launch"), parent = 0x80000001L)
        assertEquals(
            "code door: resource id 2147483649 at 10 is out of range",
            assertFailsWith<ResFormatException> { census(ResFile(bytes)) }.message,
        )
    }

    @Test fun `the code's own header names the same import and export tables as the names do`() {
        assumeTrue(res != null, "game data not staged")
        val names = res!!.nameToId()
        assertTrue(all.all { it.importId == names["${it.name}.IMPT"] && it.exportId == names["${it.name}.EXPT"] })
    }

    @Test fun `imports split calls from variables`() {
        assumeTrue(res != null, "game data not staged")
        assertTrue(all.flatMap { it.vars }.all { it.startsWith("B:") || it.startsWith("W:") || it.startsWith("L:") })
        assertTrue(all.flatMap { it.calls }.none { it.contains(':') })
        assertTrue(all.any { it.vars.isNotEmpty() }, "some object imports variables")
    }

    @Test fun `callCounts counts a repeated call within one object once`() {
        val obj = ObjectInfo("x", 1, 2, 3, null, listOf("a", "a", "b"), emptyList())
        assertEquals(mapOf("a" to 1, "b" to 1), callCounts(listOf(obj)))
    }

    @Test fun `start imports 17 runtime calls`() {
        assumeTrue(res != null, "game data not staged")
        val start = all.single { it.name == "start" }
        assertEquals(17, start.calls.size)
        assertEquals(0, start.vars.size)
        assertEquals("create_program", start.calls.first())
    }

    @Test fun `call counts cover every imported call`() {
        assumeTrue(res != null, "game data not staged")
        val counts = callCounts(all)
        assertEquals(all.flatMap { it.calls }.toSet(), counts.keys)
        assertEquals(all.count { "create_program" in it.calls }, counts["create_program"])
    }
}
