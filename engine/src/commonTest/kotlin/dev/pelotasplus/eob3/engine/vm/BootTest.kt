package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.res.dictionary
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `start` (code 10) reads a marker at 0x4F0: without it, it leaves the marker and launches another
 * program; with it, it clears the marker and creates `menu` (code 11), whose CREATE calls `beep(this)`.
 */
class BootTest {
    private val marker = 0x494E5452

    private val start = Asm().run {
        val second = label()
        val strings = List(4) { label() }
        val create = handler(2)
        op(RCRS).u16(0).push().intc(0x4F0).op(CALL).u8(1)
        op(BRT).target(second)
        op(RCRS).u16(4).push().intc(0x4F0).push().lngc(marker).op(CALL).u8(2)
        op(RCRS).u16(8)
        strings.forEach { push().op(LECA).target(it) }
        op(CALL).u8(4).end()
        mark(second)
        op(RCRS).u16(4).push().intc(0x4F0).push().shtc(0).op(CALL).u8(2)
        op(RCRS).u16(12).push().lngc(-1).push().shtc(11).op(CALL).u8(2).end()
        listOf("", "cine.exe", "", "").zip(strings).forEach { (text, at) -> mark(at); text.forEach { u8(it.code) }; u8(0) }
        ObjectSpec(
            10, "start", exports = listOf("M:0" to "$create"),
            imports = listOf("C:peekmem" to "0", "C:pokemem" to "4", "C:launch" to "8", "C:create_program" to "12"),
            body = build(),
        )
    }

    private val menu = Asm().run {
        val create = handler(2)
        op(RCRS).u16(0).push().op(LAW).u16(2).op(CALL).u8(1).end()
        ObjectSpec(11, "menu", exports = listOf("M:0" to "$create"), imports = listOf("C:beep" to "0"), body = build())
    }

    private val res = syntheticGame(listOf(start, menu), listOf("beep", "peekmem", "pokemem", "launch", "create_program"))

    @Test fun `the first pass launches, the second sees the marker it left and creates the menu`() = runTest {
        val host = RecordingNatives()
        val low = ByteArray(Memory.REGION_LIMIT)
        val end = boot(res, host, lowMemory = low)
        assertEquals(listOf(listOf("", "cine.exe", "", "")), end.launched)
        assertEquals(listOf("beep" to listOf(2001)), host.calls)
        assertEquals(0, low[0x4F0].toInt())
    }

    @Test fun `a launched program runs before the next pass`() = runTest {
        val host = RecordingNatives()
        val order = mutableListOf<String>()
        boot(
            res,
            host,
            wrap = { inner -> Natives { call, name, args -> order += name; inner.call(call, name, args) } },
            onLaunch = { command -> order += "ran ${command[1]}" },
        )
        assertEquals(listOf("peekmem", "pokemem", "launch", "ran cine.exe", "peekmem"), order.take(5))
    }

    @Test fun `each pass runs on a fresh Vm`() = runTest {
        val vms = mutableListOf<Vm>()
        boot(res, RecordingNatives(), wrap = { inner ->
            Natives { call, name, args ->
                if (vms.lastOrNull() !== call.vm) vms += call.vm
                inner.call(call, name, args)
            }
        })
        assertEquals(2, vms.size)
        assertNotSame(vms[0], vms[1])
    }

    @Test fun `the wrapper sees every call the scripts make, the VM's own included`() = runTest {
        val seen = mutableListOf<String>()
        boot(res, RecordingNatives(), wrap = { inner -> Natives { call, name, args -> seen += name; inner.call(call, name, args) } })
        assertEquals(
            listOf("peekmem", "pokemem", "launch", "peekmem", "pokemem", "create_program", "beep"),
            seen,
        )
    }

    @Test fun `a game that launches on every run stops after eight runs`() = runTest {
        val always = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0)
            end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), imports = listOf("C:launch" to "0"), body = build())
        }
        var launches = 0
        val res = syntheticGame(listOf(always), listOf("launch"))
        val err = assertFailsWith<VmFault> {
            boot(res, RecordingNatives(), wrap = { inner ->
                Natives { call, name, args ->
                    if (name == "launch") launches++
                    inner.call(call, name, args)
                }
            })
        }
        assertEquals("the game launched another program 8 times without ending", err.message)
        assertEquals(8, launches)
    }

    @Test fun `a game without a start program fails loudly`() = runTest {
        val noStart = syntheticGame(listOf(menu), listOf("beep"))
        val err = assertFailsWith<VmFault> { boot(noStart, RecordingNatives()) }
        assertEquals("the game has no program named start", err.message)
    }

    @Test fun `boot reports the destroyed bootstrap`() = runTest {
        val destroyed = mutableListOf<ObjectIndex>()
        boot(res, RecordingNatives(), onDestroyed = { destroyed += it })
        assertEquals(listOf(ObjectIndex.BOOTSTRAP), destroyed)
    }

    @Test fun `a game with a missing name table faults as a VmFault`() = runTest {
        val noNames = ResFile(SyntheticRes.build(mapOf(10 to ByteArray(14))))
        val err = assertFailsWith<VmFault> { boot(noNames, RecordingNatives()) }
        assertEquals("EYE.RES: has no name table (resource 0)", err.message)
        assertTrue(err.cause is ResFormatException)
        assertEquals("EYE.RES: has no name table (resource 0)", err.cause?.message)
    }

    @Test fun `a malformed native table faults as a VmFault while booting`() = runTest {
        val spec = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0).end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), imports = listOf("C:beep" to "0"), body = build())
        }
        val program = Le().u16(0).u32(11).u32(12).u32(0xFFFFFFFFL).bytes(spec.body).toByteArray()
        val res = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("start" to "10")),
            NATIVE_NAMES_ID to dictionary(listOf("beep" to "1")),
            10 to program,
            11 to dictionary(listOf("C:beep" to "0")),
            12 to dictionary(listOf("N:OBJECT" to "start", "M:0" to "14")),
        )))
        val err = assertFailsWith<VmFault> { boot(res, RecordingNatives()) }
        assertEquals("native beep at byte 1 is not a slot", err.message)
        assertTrue(err.cause is ResFormatException)
        assertEquals("native beep at byte 1 is not a slot", err.cause?.message)
    }

    @Test fun `the bootstrap is gone when the last pass ends`() = runTest {
        var last: Vm? = null
        boot(res, RecordingNatives(), wrap = { inner -> Natives { call, name, args -> last = call.vm; inner.call(call, name, args) } })
        assertNull(last!!.objects[ObjectIndex.BOOTSTRAP.value])
    }
}
