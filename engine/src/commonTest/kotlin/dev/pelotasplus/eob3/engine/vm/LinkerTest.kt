package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.res.dictionary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkerTest {
    private val root = ObjectSpec(
        code = 10, name = "root", staticSize = 6,
        exports = listOf("M:0" to "14", "M:7" to "20", "W:hp" to "2", "B:flags" to "4,2"),
    )
    private val child = ObjectSpec(
        code = 11, name = "child", parent = 10, staticSize = 3,
        exports = listOf("M:0" to "30", "B:mood" to "1"),
        imports = listOf("C:beep" to "0", "W:hp" to "4,11", "B:mood" to "6,11", "C:rnd" to "8"),
    )

    private fun game() = syntheticGame(listOf(root, child), natives = listOf("rnd", "beep"))

    @Test fun `a child and its parent both keep their handler for the same message, child first`() {
        val cls = link(game(), ResourceId(11))
        val create = cls.handlers.getValue(MessageNumber.CREATE)
        assertEquals(listOf(ResourceId(11) to 30, ResourceId(10) to 14), create.map { it.slot.code to it.offset })
        assertEquals(listOf(ResourceId(10) to 20), cls.handlers.getValue(MessageNumber(7)).map { it.slot.code to it.offset })
    }

    @Test fun `the root class keeps its exported message handler`() {
        val cls = link(game(), ResourceId(10))
        assertEquals(
            listOf(ResourceId(10) to 14),
            cls.handlers.getValue(MessageNumber.CREATE).map { it.slot.code to it.offset },
        )
    }

    @Test fun `non-message exports are not handlers`() {
        val spec = ObjectSpec(code = 12, name = "vars", exports = listOf("B:foo" to "0", "N:OBJECT" to "vars"))
        assertTrue(link(syntheticGame(listOf(spec)), ResourceId(12)).handlers.isEmpty())
    }

    @Test fun `a class with no message exports has no handlers`() {
        val empty = ObjectSpec(code = 12, name = "empty")
        assertTrue(link(syntheticGame(listOf(empty)), ResourceId(12)).handlers.isEmpty())
    }

    @Test fun `the root class is named after its resource entry`() {
        assertEquals("root", link(game(), ResourceId(10)).name)
    }

    @Test fun `a class with no name entry is named by its resource id`() {
        val program = Le().u16(4).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        val res = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(emptyList()),
            NATIVE_NAMES_ID to dictionary(emptyList()),
            10 to program,
            11 to dictionary(emptyList()),
            12 to dictionary(emptyList()),
        )))
        assertEquals("#10", link(res, ResourceId(10)).name)
    }

    @Test fun `a root class has one slot at the header base`() {
        val cls = link(game(), ResourceId(10))
        assertEquals(listOf(ResourceId(10) to 4), cls.slots.map { it.code to it.staticBase })
        assertNull(cls.slots.single().program.parent)
    }

    @Test fun `statics are laid out root first after a 4-byte header`() {
        val cls = link(game(), ResourceId(11))
        assertEquals(listOf(ResourceId(10) to 4, ResourceId(11) to 10), cls.slots.map { it.code to it.staticBase })
        assertEquals(4 + 6 + 3, cls.instanceSize)
        assertEquals("child", cls.name)
    }

    @Test fun `statics of a three-level chain lay out root first`() {
        val grand = ObjectSpec(13, "grand", staticSize = 2)
        val mid = ObjectSpec(12, "mid", parent = 13, staticSize = 3)
        val leaf = ObjectSpec(14, "leaf", parent = 12, staticSize = 4)
        val cls = link(syntheticGame(listOf(grand, mid, leaf)), ResourceId(14))
        assertEquals(
            listOf(ResourceId(13) to 4, ResourceId(12) to 6, ResourceId(14) to 9),
            cls.slots.map { it.code to it.staticBase },
        )
        assertEquals(13, cls.instanceSize)
        assertEquals("leaf", cls.name)
    }

    @Test fun `a C import resolves to its native name at its byte offset`() {
        val cls = link(game(), ResourceId(11))
        assertEquals(mapOf(0 to "beep", 8 to "rnd"), cls.slots.last().nativeFixups)
    }

    @Test fun `a missing parent program fails loudly`() {
        val orphan = ObjectSpec(code = 12, name = "orphan", parent = 99)
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(orphan)), ResourceId(12)) }
        assertEquals("no program res 99", err.message)
    }

    @Test fun `linking a missing program id fails loudly`() {
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root)), ResourceId(99)) }
        assertEquals("no program res 99", err.message)
    }

    @Test fun `a native name without a slot is not linkable`() {
        val program = Le().u16(0).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        val res = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("caller" to "10")),
            NATIVE_NAMES_ID to dictionary(listOf("send_message" to "ROED")),
            10 to program,
            11 to dictionary(listOf("C:send_message" to "0")),
            12 to dictionary(emptyList()),
        )))
        val err = assertFailsWith<LinkException> { link(res, ResourceId(10)) }
        assertEquals("res 10: no native named \"send_message\"", err.message)
    }

    @Test fun `an import naming no native fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("C:no_such_native" to "0"))
        assertEquals(
            "res 12: no native named \"no_such_native\"",
            assertFailsWith<LinkException> {
                link(syntheticGame(listOf(broken), natives = listOf("beep")), ResourceId(12))
            }.message,
        )
    }

    @Test fun `an extern resolves to the exporting class's offset inside the source object`() {
        val cls = link(game(), ResourceId(11))
        // hp is exported by the root at 2: header 4 + 2. mood by the child at 1, after the root's 6
        // statics: 4 + 1 + 6.
        assertEquals(mapOf(4 to 6, 6 to 11), cls.slots.last().externFixups)
    }

    @Test fun `an extern found on a middle class includes the root statics`() {
        val grand = ObjectSpec(13, "grand", staticSize = 2, exports = listOf("W:g" to "0"))
        val mid = ObjectSpec(12, "mid", parent = 13, staticSize = 3, exports = listOf("W:m" to "1"))
        val leaf = ObjectSpec(
            14, "leaf", parent = 12, staticSize = 1,
            imports = listOf("W:m" to "0,12", "W:g" to "2,13"),
        )
        val cls = link(syntheticGame(listOf(grand, mid, leaf)), ResourceId(14))
        assertEquals(mapOf(0 to 7, 2 to 4), cls.slots.last().externFixups)
    }

    @Test fun `an extern exported by both child and parent resolves to the child`() {
        val root = ObjectSpec(code = 10, name = "root", staticSize = 4, exports = listOf("W:val" to "0"))
        val child = ObjectSpec(
            code = 11,
            name = "child",
            parent = 10,
            staticSize = 2,
            exports = listOf("W:val" to "1"),
            imports = listOf("W:val" to "0,11"),
        )
        val cls = link(syntheticGame(listOf(root, child)), ResourceId(11))
        assertEquals(mapOf(0 to 9), cls.slots.last().externFixups)
    }

    @Test fun `an extern with a non-number source program fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0,x"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("res 12: extern W:missing has \"x\", not a number", err.message)
    }

    @Test fun `an extern with a non-number offset fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "x,12"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("res 12: extern W:missing has \"x\", not a number", err.message)
    }

    @Test fun `an extern whose source program is missing fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0,99"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("no program res 99", err.message)
    }

    @Test fun `an extern no class in the source's chain exports fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0,10"))
        assertEquals(
            "no class from res 10 up exports W:missing",
            assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }.message,
        )
    }

    @Test fun `a non-number native fixup fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("C:beep" to "x"))
        val err = assertFailsWith<LinkException> {
            link(syntheticGame(listOf(root, broken), natives = listOf("beep")), ResourceId(12))
        }
        assertEquals("res 12: C:beep has \"x\", not a number", err.message)
    }

    @Test fun `an extern definition without a comma fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("res 12: extern W:missing has \"0\", not offset,source", err.message)
    }

    @Test fun `an extern definition with extra parts fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0,10,20"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("res 12: extern W:missing has \"0,10,20\", not offset,source", err.message)
    }

    @Test fun `a message export with a non-number offset fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", exports = listOf("M:x" to "0"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(broken)), ResourceId(12)) }
        assertEquals("res 12: M:x has \"x\", not a number", err.message)
    }

    @Test fun `a malformed import tag fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("C" to "0"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken), natives = listOf("beep")), ResourceId(12)) }
        assertEquals("res 12: import C is not C:name", err.message)

        val badVar = ObjectSpec(code = 12, name = "broken", imports = listOf("B" to "0,10"))
        val err2 = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, badVar)), ResourceId(12)) }
        assertEquals("res 12: import B is not B:name", err2.message)
    }

    @Test fun `an import tag without a name fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("C:" to "0"))
        val err = assertFailsWith<LinkException> {
            link(syntheticGame(listOf(root, broken), natives = listOf("beep")), ResourceId(12))
        }
        assertEquals("res 12: import C: is not C:name", err.message)
    }

    @Test fun `an unknown import tag type fails loudly`() {
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("X:thing" to "0,10"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(root, broken)), ResourceId(12)) }
        assertEquals("res 12: import X:thing has an unknown type", err.message)
    }

    @Test fun `a sixteen-class chain links`() {
        val chain = (20..35).map { code ->
            ObjectSpec(code = code, name = "c$code", parent = if (code < 35) code + 1 else null)
        }
        val cls = link(syntheticGame(chain), ResourceId(20))
        assertEquals(16, cls.slots.size)
        assertEquals((35 downTo 20).map(::ResourceId), cls.slots.map { it.code })
    }

    @Test fun `a parent chain that loops fails loudly`() {
        val a = ObjectSpec(code = 10, name = "a", parent = 11)
        val b = ObjectSpec(code = 11, name = "b", parent = 10)
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(a, b)), ResourceId(10)) }
        assertEquals("res 10 has more than 16 classes in its chain", err.message)
    }

    @Test fun `an extern search past the class depth limit fails loudly`() {
        val chain = (20..38).map { code ->
            ObjectSpec(code = code, name = "source$code", parent = if (code < 38) code + 1 else null)
        }
        val broken = ObjectSpec(code = 12, name = "broken", imports = listOf("W:missing" to "0,20"))
        val err = assertFailsWith<LinkException> { link(syntheticGame(listOf(broken) + chain), ResourceId(12)) }
        assertEquals("class 20 has more than 16 classes in its chain", err.message)
    }
}
