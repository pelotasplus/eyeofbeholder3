package dev.pelotasplus.eob3.engine.vm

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
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * `prog` (code 10): CREATE calls `beep(this)`, DESTROY returns 55.
 * `boot` (code 11): DESTROY calls `beep(1)`, CREATE calls `launch` with four strings.
 */
class RuntimeNativesTest {
    private val prog = Asm().run {
        val create = handler(2)
        op(RCRS).u16(0).push().op(LAW).u16(2).op(CALL).u8(1).end()
        val destroy = handler(2)
        shtc(55).end()
        ObjectSpec(10, "prog", exports = listOf("M:0" to "$create", "M:1" to "$destroy"), imports = listOf("C:beep" to "0"), body = build())
    }

    private val boot = Asm().run {
        val strings = List(4) { label() }
        val create = handler(2)
        op(RCRS).u16(4)
        strings.forEach { push().op(LECA).target(it) }
        op(CALL).u8(4).end()
        val destroy = handler(2)
        op(RCRS).u16(0).push().shtc(1).op(CALL).u8(1).end()
        listOf("c:\\eob3", "cine.exe", "1", "").zip(strings).forEach { (text, at) ->
            mark(at); text.forEach { u8(it.code) }; u8(0)
        }
        ObjectSpec(
            11, "boot", exports = listOf("M:0" to "$create", "M:1" to "$destroy"),
            imports = listOf("C:beep" to "0", "C:launch" to "4"), body = build(),
        )
    }

    private fun vm(): Pair<Vm, RecordingNatives> {
        val recording = RecordingNatives()
        return Vm(syntheticGame(listOf(prog, boot), listOf("beep", "launch")), RuntimeNatives(recording)) to recording
    }

    private suspend fun Vm.native(name: String, vararg args: Int) = callNative(name, args.toList(), Vm.STACK_SIZE)

    @Test fun `classOf caches the linked class per resource`() = runTest {
        val res = syntheticGame(listOf(prog, boot), listOf("beep", "launch"))
        val vm = Vm(res, RuntimeNatives(RecordingNatives()))
        val first = vm.classOf(ResourceId(10))
        assertSame(first, vm.classOf(ResourceId(10)))
        assertNotSame(first, vm.classOf(ResourceId(11)))
    }

    @Test fun `create_program with -1 takes slot 2001 when 2000 is the bootstrap`() = runTest {
        val (vm, _) = vm()
        vm.createInstance(ObjectIndex.BOOTSTRAP, ResourceId(10))
        assertEquals(2001, vm.native("create_program", -1, 10))
        assertNotNull(vm.objects[2001])
    }

    @Test fun `a malformed program resource faults through the VM as VmFault`() = runTest {
        val res = ResFile(SyntheticRes.build(mapOf(
            NATIVE_NAMES_ID to dictionary(emptyList()),
            10 to ByteArray(13),
        )))
        val vm = Vm(res, RuntimeNatives(RecordingNatives()))
        val err = assertFailsWith<VmFault> { vm.classOf(ResourceId(10)) }
        assertEquals("program 10: needs 4 bytes at 10, has 13", err.message)
        assertTrue(err.cause is ResFormatException)
        assertEquals("program 10: needs 4 bytes at 10, has 13", err.cause?.message)
    }

    @Test fun `create_program with a missing resource faults`() = runTest {
        val (vm, _) = vm()
        val err = assertFailsWith<VmFault> { vm.native("create_program", 2005, 99) }
        assertEquals("no program res 99", err.message)
        assertNull(vm.objects[2005])
    }

    @Test fun `create_program into an occupied slot replaces it`() = runTest {
        val recording = RecordingNatives()
        val destroyed = mutableListOf<ObjectIndex>()
        val vm = Vm(
            syntheticGame(listOf(prog), listOf("beep")),
            RuntimeNatives(recording),
            onDestroyed = { destroyed += it },
        )
        val existing = vm.createInstance(ObjectIndex(2005), ResourceId(10))
        assertEquals(2005, vm.native("create_program", 2005, 10))
        assertNotSame(existing, vm.objects[2005])
        assertEquals(listOf(ObjectIndex(2005)), destroyed)
        assertEquals(listOf("beep" to listOf(2005)), recording.calls)
    }

    @Test fun `its CREATE handler runs inside the call and its natives nest`() = runTest {
        val (vm, recording) = vm()
        assertEquals(2005, vm.native("create_program", 2005, 10))
        assertEquals(listOf("beep" to listOf(2005)), recording.calls)
    }

    @Test fun `create_object sends CREATE and takes the first free slot below 2000`() = runTest {
        val (vm, recording) = vm()
        vm.createInstance(ObjectIndex(0), ResourceId(10))
        assertEquals(1, vm.native("create_object", 10))
        assertEquals(listOf("beep" to listOf(1)), recording.calls)
    }

    @Test fun `create_program minus one returns minus one when program slots are full`() = runTest {
        val (vm, _) = vm()
        for (i in ObjectIndex.NUM_ENTITIES until ObjectIndex.NUM_OBJECTS) {
            vm.createInstance(ObjectIndex(i), ResourceId(10))
        }
        val before = vm.objects.toList()
        assertEquals(-1, vm.native("create_program", -1, 10))
        assertEquals(before, vm.objects.toList())
    }

    @Test fun `create_object with a missing resource faults`() = runTest {
        val (vm, _) = vm()
        val before = vm.objects.toList()
        val err = assertFailsWith<VmFault> { vm.native("create_object", 99) }
        assertEquals("no program res 99", err.message)
        assertEquals(before, vm.objects.toList())
    }

    @Test fun `create_object returns minus one when every entity slot is taken`() = runTest {
        val (vm, _) = vm()
        for (i in 0 until ObjectIndex.NUM_ENTITIES) vm.createInstance(ObjectIndex(i), ResourceId(10))
        assertEquals(-1, vm.native("create_object", 10))
        for (i in ObjectIndex.NUM_ENTITIES until ObjectIndex.NUM_OBJECTS) {
            assertNull(vm.objects[i], "#$i")
        }
    }

    @Test fun `create_object reuses the slot freed by destroy_object`() = runTest {
        val (vm, _) = vm()
        assertEquals(0, vm.native("create_object", 10))
        vm.native("destroy_object", 0)
        assertEquals(0, vm.native("create_object", 10))
    }

    @Test fun `destroy_object on an empty slot does not report it destroyed`() = runTest {
        val destroyed = mutableListOf<ObjectIndex>()
        val res = syntheticGame(listOf(prog), listOf("beep", "launch"))
        val vm = Vm(res, RuntimeNatives(RecordingNatives()), onDestroyed = { destroyed += it })
        assertEquals(
            "#7 is not there to destroy",
            assertFailsWith<VmFault> { vm.native("destroy_object", 7) }.message,
        )
        assertEquals(emptyList(), destroyed)
    }

    @Test fun `destroyObject keeps the object and skips the callback when DESTROY faults`() = runTest {
        val spec = Asm().run {
            val destroy = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0).end()
            ObjectSpec(
                10,
                "faulty",
                exports = listOf("M:1" to "$destroy"),
                imports = listOf("C:fail" to "0"),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(spec), listOf("fail"))
        val destroyed = mutableListOf<ObjectIndex>()
        val vm = Vm(res, Natives { _, _, _ -> throw VmFault("boom") }, onDestroyed = { destroyed += it })
        vm.createInstance(ObjectIndex(3), ResourceId(10))
        val err = assertFailsWith<VmFault> { vm.destroyObject(ObjectIndex(3)) }
        assertEquals("boom", err.message)
        assertNotNull(vm.objects[3])
        assertEquals(emptyList(), destroyed)
    }

    @Test fun `destroy_object reports the destroyed index to the host`() = runTest {
        val destroyed = mutableListOf<ObjectIndex>()
        val res = syntheticGame(listOf(prog), listOf("beep", "launch"))
        val vm = Vm(res, RuntimeNatives(RecordingNatives()), onDestroyed = { destroyed += it })
        vm.createInstance(ObjectIndex(5), ResourceId(10))
        assertEquals(55, vm.native("destroy_object", 5))
        assertEquals(listOf(ObjectIndex(5)), destroyed)
        assertNull(vm.objects[5])
    }

    @Test fun `destroy_object returns DESTROY's result and frees the slot`() = runTest {
        val (vm, _) = vm()
        vm.native("create_object", 10)
        assertEquals(55, vm.native("destroy_object", 0))
        assertNull(vm.objects[0])
    }

    @Test fun `destroy_object on an empty slot faults and keeps other objects`() = runTest {
        val (vm, _) = vm()
        val index = vm.native("create_object", 10)
        val err = assertFailsWith<VmFault> { vm.native("destroy_object", 7) }
        assertEquals("#7 is not there to destroy", err.message)
        assertNotNull(vm.objects[index])
    }

    @Test fun `pokemem then peekmem at 0x4F0 round-trips through low memory`() = runTest {
        val low = ByteArray(Memory.REGION_LIMIT)
        val vm = Vm(syntheticGame(listOf(prog)), RuntimeNatives(RecordingNatives()), lowMemory = low)
        vm.native("pokemem", 0x4F0, 0x12345678)
        assertEquals(0x12345678, vm.native("peekmem", 0x4F0))
        assertEquals(0x78, low[0x4F0].toInt())
    }

    @Test fun `missing runtime native arguments are wrapped in VmFault`() = runTest {
        val (vm, _) = vm()
        for (name in listOf("create_program", "create_object", "destroy_object", "peekmem", "pokemem")) {
            val err = assertFailsWith<VmFault> { vm.native(name) }
            assertEquals("$name: missing argument 0", err.message, name)
            assertTrue(err.cause is IndexOutOfBoundsException, name)
        }
        val partial = assertFailsWith<VmFault> { vm.native("pokemem", 0) }
        assertEquals("pokemem: missing argument 1", partial.message)
        assertTrue(partial.cause is IndexOutOfBoundsException)
    }

    @Test fun `a native may still send after a missing argument fault`() = runTest {
        val target = Asm().run {
            val five = handler(2)
            shtc(42).end()
            ObjectSpec(11, "other", exports = listOf("M:5" to "$five"), body = build())
        }
        val res = syntheticGame(listOf(prog, target), listOf("beep", "launch", "send"))
        val vm = Vm(
            res,
            RuntimeNatives(
                Natives { call, name, _ ->
                    when (name) {
                        "send" -> call.send(ObjectIndex(2), MessageNumber(5), emptyList())
                        else -> error(name)
                    }
                },
            ),
        )
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        assertEquals(
            "peekmem: missing argument 0",
            assertFailsWith<VmFault> { vm.native("peekmem") }.message,
        )
        assertEquals(42, vm.native("send", 0))
    }

    @Test fun `peekmem and pokemem use the last u32 and fault past the end of low memory`() = runTest {
        val (vm, _) = vm()
        assertEquals(0, vm.native("pokemem", 0xFFFC, 0x11223344))
        assertEquals(0x11223344, vm.native("peekmem", 0xFFFC))
        assertEquals(
            "0:fffd: 4 bytes past the end of a 65536-byte region",
            assertFailsWith<VmFault> { vm.native("peekmem", 0xFFFD) }.message,
        )
        assertEquals(
            "0:fffd: 4 bytes past the end of a 65536-byte region",
            assertFailsWith<VmFault> { vm.native("pokemem", 0xFFFD, 0x01020304) }.message,
        )
        assertEquals(0x11223344, vm.native("peekmem", 0xFFFC))
        assertEquals(0x11, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `launch reads a NULL argument as an empty string`() = runTest {
        val low = ByteArray(Memory.REGION_LIMIT).also { for (i in 0 until 8) it[i] = 'X'.code.toByte() }
        val vm = Vm(syntheticGame(listOf(prog)), RuntimeNatives(RecordingNatives()), lowMemory = low)
        val exit = assertFailsWith<ProcessExit> { vm.native("launch", 0) }
        assertEquals(listOf(""), exit.command)
    }

    @Test fun `launch runs the bootstrap's DESTROY, then exits with 127 out of every nesting level`() = runTest {
        val (vm, recording) = vm()
        val exit = assertFailsWith<ProcessExit> { vm.createProgram(ObjectIndex.BOOTSTRAP, ResourceId(11)) }
        assertEquals(127, exit.code)
        assertEquals(listOf("c:\\eob3", "cine.exe", "1", ""), exit.command)
        assertEquals(listOf("beep" to listOf(1)), recording.calls)
    }

    @Test fun `a send with more arguments than the stack holds faults before writing`() = runTest {
        val (vm, recording) = vm()
        val instance = vm.createInstance(ObjectIndex(1), ResourceId(10))
        val create = instance.cls.handlers.getValue(MessageNumber.CREATE)
        val top = VmPointer.of(vm.stack, Vm.STACK_SIZE - 4)
        assertEquals(0, vm.memory.u32(top))
        val tooMany = List(Vm.STACK_SIZE / 4 + 1) { 0x11223344 }
        val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, tooMany) }
        assertEquals("frame of ${tooMany.size} arguments does not fit in ${Vm.STACK_SIZE} stack bytes", err.message)
        assertEquals(0, vm.memory.u32(top))
        assertEquals(emptyList(), recording.calls)

        val full = List(Vm.STACK_SIZE / 4) { 0 }
        val frameErr = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, full) }
        assertEquals("stack offset -2 is outside the stack in prog", frameErr.message)
        for (base in listOf(-4, Vm.STACK_SIZE + 4)) {
            val badBase = assertFailsWith<VmFault> { vm.execute(base, instance, create, 0, emptyList()) }
            assertEquals("frame of 0 arguments does not fit in $base stack bytes", badBase.message)
        }
    }

    @Test fun `a slot outside the object list is a fault`() = runTest {
        val (vm, _) = vm()
        assertEquals(
            "#2048 is outside the object list",
            assertFailsWith<VmFault> { vm.native("create_program", 2048, 10) }.message,
        )
        assertEquals(
            "#-2 is outside the object list",
            assertFailsWith<VmFault> { vm.native("create_program", -2, 10) }.message,
        )
        assertEquals(
            "#-1 is not there to destroy",
            assertFailsWith<VmFault> { vm.native("destroy_object", -1) }.message,
        )
    }

    @Test fun `a string read past its region's end is a fault`() = runTest {
        val memory = Memory()
        val p = memory.allocate(RegionKind.BUFFER, 4)
        assertEquals(
            "${p + 4}: 1 bytes past the end of a 4-byte region",
            assertFailsWith<VmFault> { memory.cString(p + 4) }.message,
        )
        assertEquals(
            "${p + 9}: 1 bytes past the end of a 4-byte region",
            assertFailsWith<VmFault> { memory.cString(p + 9) }.message,
        )
    }

    @Test fun `every other native goes to the next host`() = runTest {
        val (vm, recording) = vm()
        vm.native("beep", 3)
        assertEquals(listOf("beep" to listOf(3)), recording.calls)
    }
}
