package dev.pelotasplus.eob3.engine.save

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.events.Notifications
import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SaveCodecTest {
    private val itemSpec = Asm().run {
        val restore = handler(2)
        // Call restored(self_static_0)
        op(RCRS).u16(0).push()
        op(LSW).u16(0).op(CALL).u8(1)
        end()
        ObjectSpec(
            10,
            "item",
            staticSize = 4,
            exports = listOf("M:2" to "$restore"),
            imports = listOf("C:restored" to "0"),
            body = build(),
        )
    }

    private val driverSpec = Asm().run {
        val create = handler(2)
        op(RCRS).u16(0).op(CALL).u8(0)
        end()
        ObjectSpec(11, "driver", exports = listOf("M:0" to "$create"), imports = listOf("C:go" to "0"), body = build())
    }

    @Test fun `saveRange writes the magic and empty slot descriptors`() = runTest {
        val vm = Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 })
        val store = SaveStore()
        saveRange(vm, store, "EMPTY.BIN", 0, 1)
        assertContentEquals(
            byteArrayOf(
                26,
                0, 0, -1, -1, -1, -1, 0, 0,
                1, 0, -1, -1, -1, -1, 0, 0,
            ),
            store.read("EMPTY.BIN"),
        )
    }

    @Test fun `saveRange rejects a range outside the object list`() {
        val vm = Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 })
        val store = SaveStore()
        val low = assertFailsWith<VmFault> { saveRange(vm, store, "OUT.BIN", -1, 0) }
        assertEquals("object range -1..0 is outside the object list", low.message)
        val high = assertFailsWith<VmFault> { saveRange(vm, store, "OUT.BIN", 0, ObjectIndex.NUM_OBJECTS) }
        assertEquals("object range 0..${ObjectIndex.NUM_OBJECTS} is outside the object list", high.message)
        assertNull(store.read("OUT.BIN"))
    }

    @Test fun `saveRange accepts the last object index`() {
        val vm = Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 })
        val store = SaveStore()
        val last = ObjectIndex.NUM_OBJECTS - 1
        saveRange(vm, store, "ONE.BIN", last, last)
        assertContentEquals(
            byteArrayOf(26, 0xFF.toByte(), 0x07, -1, -1, -1, -1, 0, 0),
            store.read("ONE.BIN"),
        )
    }

    @Test fun `restoreRange accepts the last object index`() = runTest {
        val store = SaveStore()
        val last = ObjectIndex.NUM_OBJECTS - 1
        saveRange(Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 }), store, "ONE.BIN", last, last)
        val res = syntheticGame(listOf(driverSpec), listOf("go"))
        var releases = 0
        val vm = Vm(
            res,
            Natives { call, name, _ ->
                when (name) {
                    "go" -> {
                        restoreRange(call, store, "ONE.BIN", last, last, restoring = true) { releases++ }
                        1
                    }
                    else -> error(name)
                }
            },
        )
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        assertEquals(1, vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()))
        assertNull(vm.objects[last])
        assertEquals(0, releases)
    }

    @Test fun `saveRange of an empty range writes only the magic`() {
        val vm = Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 })
        val store = SaveStore()
        saveRange(vm, store, "EMPTY.BIN", 1, 0)
        assertContentEquals(byteArrayOf(26), store.read("EMPTY.BIN"))
    }

    @Test fun `save file names zero-pad level and slot`() {
        assertEquals("ITEMS_00.BIN", itemsBinName(0))
        assertEquals("ITEMS_05.BIN", itemsBinName(5))
        assertEquals("LVL00_00.BIN", lvlBinName(0, 0))
        assertEquals("LVL03_07.BIN", lvlBinName(3, 7))
        assertEquals("LVL00.TMP", lvlTmpName(0))
        assertEquals("LVL12.TMP", lvlTmpName(12))
        assertEquals("ITEMS.TMP", ITM_TMP_NAME)
    }

    @Test fun `saveRange and restoreRange round-trip instance statics and send RESTORE`() = runTest {
        val restoredValues = mutableListOf<Int>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restoredValues += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "ITEMS_00.BIN", 0, 3, restoring = true) {}
                        0
                    }
                    else -> error(name)
                }
            },
        )

        // Create item at slot 1 with static word 0x1234, save range 0..3
        val inst = vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.memory.setU16(inst.memory + 4, 0x1234)
        saveRange(vm, store, "ITEMS_00.BIN", 0, 3)

        // Destroy slot 1 and create a bogus item at slot 2
        vm.destroyInstance(ObjectIndex(1))
        vm.createInstance(ObjectIndex(2), ResourceId(10))
        assertNull(vm.objects[1])
        assertNotNull(vm.objects[2])

        // Restore range 0..3 inside a native call
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        val restored = vm.objects[1]
        assertNotNull(restored)
        assertEquals(0x1234, vm.memory.u16(restored.memory + 4))
        assertNull(vm.objects[2])
        assertEquals(listOf(0x1234), restoredValues)
    }

    @Test fun `restoreRange round-trips a class with no statics and sends RESTORE`() = runTest {
        val restored = mutableListOf<Int>()
        val emptySpec = Asm().run {
            val restore = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0)
            end()
            ObjectSpec(
                12,
                "empty",
                staticSize = 0,
                exports = listOf("M:2" to "$restore"),
                imports = listOf("C:restored" to "0"),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(emptySpec, driverSpec), listOf("restored", "go"))
        val store = SaveStore()
        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restored += args.size
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "EMPTY.BIN", 0, 0, restoring = true) { error("unexpected release") }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        vm.createInstance(ObjectIndex(0), ResourceId(12))
        saveRange(vm, store, "EMPTY.BIN", 0, 0)
        assertContentEquals(
            byteArrayOf(26, 0, 0, 12, 0, 0, 0, 0, 0),
            store.read("EMPTY.BIN"),
        )
        vm.destroyInstance(ObjectIndex(0))
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        assertEquals(0, vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()))
        val inst = vm.objects[0]
        assertNotNull(inst)
        assertEquals("empty", inst.cls.name)
        assertEquals(4, inst.cls.instanceSize)
        assertEquals(0, inst.cls.slots.single().program.staticSize)
        assertEquals(listOf(0), restored)
    }

    @Test fun `restoreRange faults when an empty slot payload is truncated`() = runTest {
        val store = SaveStore()
        store.write(
            "BAD.BIN",
            Le().u8(26).u16(0).u32(0xFFFFFFFFL).u16(2).u8(0xAA).toByteArray(),
        )
        val res = syntheticGame(listOf(driverSpec), listOf("go"))
        val vm = Vm(
            res,
            Natives { call, name, _ ->
                when (name) {
                    "go" -> {
                        restoreRange(call, store, "BAD.BIN", 0, 0, restoring = true) { error("unexpected release") }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()) }
        assertEquals("context file BAD.BIN truncated payload at entry 0", err.message)
    }

    @Test fun `restoreRange skips payload after an empty slot descriptor`() = runTest {
        val restored = mutableListOf<Int>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))
        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restored += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "ITEMS_00.BIN", 0, 1, restoring = true) { error("unexpected release") }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        store.write(
            "ITEMS_00.BIN",
            Le().u8(26)
                .u16(0).u32(0xFFFFFFFFL).u16(2).u8(0xAA).u8(0xBB)
                .u16(1).u32(10).u16(4).u8(0x34).u8(0x12).u8(0).u8(0)
                .toByteArray(),
        )
        vm.createInstance(ObjectIndex(0), ResourceId(10))
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        assertEquals(0, vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()))
        assertNull(vm.objects[0])
        val inst = vm.objects[1]
        assertNotNull(inst)
        assertEquals(listOf(0x34, 0x12, 0, 0), (0 until 4).map { vm.memory.u8(inst.memory + 4 + it) })
        assertEquals(listOf(0x1234), restored)
    }

    @Test fun `restoreRange sends RESTORE for each restored object in range order`() = runTest {
        val restoredValues = mutableListOf<Int>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restoredValues += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 0, 1, restoring = true) {}
                        0
                    }
                    else -> error(name)
                }
            },
        )
        val later = vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.memory.setU16(later.memory + 4, 0x2222)
        val earlier = vm.createInstance(ObjectIndex(0), ResourceId(10))
        vm.memory.setU16(earlier.memory + 4, 0x1111)
        saveRange(vm, store, "SNAP.BIN", 0, 1)
        vm.destroyInstance(ObjectIndex(0))
        vm.destroyInstance(ObjectIndex(1))

        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(0x1111, 0x2222), restoredValues)
        assertEquals(0x1111, vm.memory.u16(vm.objects[0]!!.memory + 4))
        assertEquals(0x2222, vm.memory.u16(vm.objects[1]!!.memory + 4))
    }

    @Test fun `restoreRange ignores bytes after the saved range`() = runTest {
        val restored = mutableListOf<Int>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))
        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restored += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 0, 0, restoring = true) {}
                        0
                    }
                    else -> error(name)
                }
            },
        )
        val saved = vm.createInstance(ObjectIndex(0), ResourceId(10))
        vm.memory.setU16(saved.memory + 4, 0x1234)
        saveRange(vm, store, "SNAP.BIN", 0, 0)
        store.write("SNAP.BIN", store.read("SNAP.BIN")!! + byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
        vm.destroyInstance(ObjectIndex(0))

        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())
        assertEquals(listOf(0x1234), restored)
        assertEquals(0x1234, vm.memory.u16(vm.objects[0]!!.memory + 4))
    }

    @Test fun `restoreRange replaces an object of another class and restores the saved class`() = runTest {
        val otherSpec = ObjectSpec(
            13, "other", staticSize = 4,
            exports = itemSpec.exports, imports = itemSpec.imports, body = itemSpec.body,
        )
        val restoredValues = mutableListOf<Int>()
        val destroyed = mutableListOf<ObjectIndex>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, otherSpec, driverSpec), listOf("restored", "go"))

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restoredValues += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 0, 1, restoring = true) {}
                        0
                    }
                    else -> error(name)
                }
            },
            onDestroyed = { destroyed += it },
        )

        val saved = vm.createInstance(ObjectIndex(1), ResourceId(13))
        vm.memory.setU16(saved.memory + 4, 0x5678)
        saveRange(vm, store, "SNAP.BIN", 0, 1)

        vm.destroyInstance(ObjectIndex(1))
        val old = vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.memory.setU16(old.memory + 4, 0x1111)

        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        val restored = vm.objects[1]
        assertNotNull(restored)
        assertEquals(ResourceId(13), restored.cls.slots.last().code)
        assertEquals(0x5678, vm.memory.u16(restored.memory + 4))
        assertEquals(listOf(ObjectIndex(1)), destroyed)
        assertEquals(listOf(0x5678), restoredValues)
    }

    @Test fun `restoreRange faults on missing, non-binary, corrupt, truncated and wrong-size files`() = runTest {
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))
        var fault: VmFault? = null

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, _ ->
                when (name) {
                    "go" -> {
                        fault = assertFailsWith<VmFault> {
                            restoreRange(call, store, "SNAP.BIN", 0, 3, restoring = true) {}
                        }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        suspend fun expect(message: String, payload: ByteArray?) {
            if (payload != null) store.write("SNAP.BIN", payload)
            vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())
            assertEquals(message, fault?.message)
        }
        fun entry(slot: Int, codeId: Int, size: Int, payload: ByteArray = ByteArray(0)) =
            Le().u16(slot).u32(codeId.toLong() and 0xFFFFFFFFL).u16(size).bytes(payload).toByteArray()
        fun magicAt(payload: ByteArray = ByteArray(0)) = byteArrayOf(26) + payload

        expect("context file SNAP.BIN is missing", null)
        expect("context file SNAP.BIN is not binary (magic 0)", byteArrayOf(0))
        expect("context file SNAP.BIN is not binary (magic null)", byteArrayOf())
        expect("context file SNAP.BIN truncated at entry 0", magicAt())
        expect("context file SNAP.BIN corrupt at entry 0 (got slot 5)", magicAt(entry(5, -1, 0)))
        expect("context file SNAP.BIN truncated payload at entry 0", magicAt(entry(0, 10, 4, byteArrayOf(1, 2))))
        expect("context file SNAP.BIN entry 0 (item): file size 0 != expected 4", magicAt(entry(0, 10, 0)))
    }

    @Test fun `restoreRange rejects range before checking the file`() = runTest {
        val res = syntheticGame(listOf(driverSpec), listOf("go"))
        for ((first, last) in listOf(-1 to 0, 0 to ObjectIndex.NUM_OBJECTS)) {
            lateinit var vm: Vm
            vm = Vm(
                res,
                Natives { call, name, _ ->
                    when (name) {
                        "go" -> {
                            restoreRange(call, SaveStore(), "MISSING.BIN", first, last, true) { error("release") }
                            0
                        }
                        else -> error(name)
                    }
                },
            )
            vm.createInstance(ObjectIndex(2000), ResourceId(11))
            val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()) }
            assertEquals("object range $first..$last is outside the object list", err.message)
        }
    }

    @Test fun `restoreRange of an empty range accepts magic only`() = runTest {
        val store = SaveStore()
        store.write("SNAP.BIN", byteArrayOf(26))
        val res = syntheticGame(listOf(driverSpec), listOf("go"))
        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, _ ->
                when (name) {
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 1, 0, restoring = true) { error("unexpected release") }
                        3
                    }
                    else -> error(name)
                }
            },
        )
        val driver = vm.createInstance(ObjectIndex(2000), ResourceId(11))
        assertEquals(3, vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList()))
        assertEquals(driver, vm.objects[2000])
        assertEquals(1, vm.objects.count { it != null })
    }

    @Test fun `restoreRange unknown code id faults without touching an existing object`() = runTest {
        val released = mutableListOf<ObjectIndex>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))
        var fault: VmFault? = null
        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, _ ->
                when (name) {
                    "go" -> {
                        fault = assertFailsWith<VmFault> {
                            restoreRange(call, store, "SNAP.BIN", 0, 0, restoring = true) { released += it }
                        }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        val existing = vm.createInstance(ObjectIndex(0), ResourceId(10))
        vm.memory.setU16(existing.memory + 4, 0xBEEF)
        store.write("SNAP.BIN", byteArrayOf(26) + Le().u16(0).u32(99).u16(0).toByteArray())
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        assertEquals("no program res 99", fault?.message)
        assertTrue(released.isEmpty())
        assertEquals(existing, vm.objects[0])
        assertEquals(0xBEEF, vm.memory.u16(vm.objects[0]!!.memory + 4))
    }

    @Test fun `restoreRange wrong size faults without touching an existing object`() = runTest {
        val otherSpec = ObjectSpec(13, "other", staticSize = 4)
        val res = syntheticGame(listOf(itemSpec, driverSpec, otherSpec), listOf("restored", "go"))
        for (existingCode in listOf(10, 13)) {
            val released = mutableListOf<ObjectIndex>()
            val store = SaveStore()
            var fault: VmFault? = null
            lateinit var vm: Vm
            vm = Vm(
                res,
                Natives { call, name, _ ->
                    when (name) {
                        "go" -> {
                            fault = assertFailsWith<VmFault> {
                                restoreRange(call, store, "SNAP.BIN", 0, 0, restoring = true) { released += it }
                            }
                            0
                        }
                        else -> error(name)
                    }
                },
            )
            val existing = vm.createInstance(ObjectIndex(0), ResourceId(existingCode))
            vm.memory.setU16(existing.memory + 4, 0xBEEF)
            store.write("SNAP.BIN", byteArrayOf(26) + Le().u16(0).u32(10).u16(0).toByteArray())
            vm.createInstance(ObjectIndex(2000), ResourceId(11))
            vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

            assertEquals(
                "context file SNAP.BIN entry 0 (item): file size 0 != expected 4",
                fault?.message,
                "existing class $existingCode",
            )
            assertTrue(released.isEmpty(), "existing class $existingCode")
            assertEquals(existing, vm.objects[0], "existing class $existingCode")
            assertEquals(0xBEEF, vm.memory.u16(vm.objects[0]!!.memory + 4))
        }
    }

    @Test fun `releaseEntityWindows and cancelEntityRequests spare programs at 2000+`() {
        val screen = Screen()
        val notes = Notifications()
        val entityWnd = screen.assignSubwindow(ObjectIndex(5), WindowId.PAGE1, 0, 0, 10, 10)
        val progWnd = screen.assignSubwindow(ObjectIndex(2001), WindowId.PAGE1, 0, 0, 10, 10)
        notes.add(ObjectIndex(5), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(2001), MessageNumber(5), EventType.KEYDOWN, -1)

        screen.releaseEntityWindows()
        notes.cancelEntityRequests()

        assertNull(screen.paneOrNull(entityWnd))
        assertNotNull(screen.paneOrNull(progWnd))
        assertEquals(listOf(ObjectIndex(2001)), notes.requests(EventType.KEYDOWN).map { it.client })
    }

    @Test fun `restoreRange releasing an object in place still sends RESTORE`() = runTest {
        val restoredValues = mutableListOf<Int>()
        val released = mutableListOf<ObjectIndex>()
        val events = mutableListOf<String>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restoredValues += args[0]
                        events += "restore"
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 0, 1, restoring = true) {
                            released += it
                            events += "release"
                        }
                        0
                    }
                    else -> error(name)
                }
            },
        )
        val saved = vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.memory.setU16(saved.memory + 4, 0x1234)
        saveRange(vm, store, "SNAP.BIN", 0, 1)
        vm.memory.setU16(saved.memory + 4, 0x9999)

        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(0x1234), restoredValues)
        assertEquals(listOf(ObjectIndex(1)), released)
        assertEquals(listOf("release", "restore"), events)
        assertEquals(0x1234, vm.memory.u16(vm.objects[1]!!.memory + 4))
    }

    @Test fun `restoreRange destroys cleared slots, releases in-place resources, and skips RESTORE when restoring is false`() = runTest {
        val restoredValues = mutableListOf<Int>()
        val destroyed = mutableListOf<ObjectIndex>()
        val released = mutableListOf<ObjectIndex>()
        val store = SaveStore()
        val res = syntheticGame(listOf(itemSpec, driverSpec), listOf("restored", "go"))

        lateinit var vm: Vm
        vm = Vm(
            res,
            Natives { call, name, args ->
                when (name) {
                    "restored" -> {
                        restoredValues += args[0]
                        0
                    }
                    "go" -> {
                        restoreRange(call, store, "SNAP.BIN", 0, 3, restoring = false) { released += it }
                        0
                    }
                    else -> error(name)
                }
            },
            onDestroyed = { destroyed += it },
        )

        // Save slot 1 only (slots 0, 2, 3 empty)
        val saved = vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.memory.setU16(saved.memory + 4, 0xBEEF)
        saveRange(vm, store, "SNAP.BIN", 0, 3)

        // Mutate slot 1 in place and add slot 2, then restore with restoring=false
        vm.memory.setU16(saved.memory + 4, 0x0001)
        vm.createInstance(ObjectIndex(2), ResourceId(10))
        vm.createInstance(ObjectIndex(2000), ResourceId(11))
        vm.send(ObjectIndex(2000), MessageNumber.CREATE, emptyList())

        assertEquals(0xBEEF, vm.memory.u16(vm.objects[1]!!.memory + 4))
        assertNull(vm.objects[2])
        assertEquals(listOf(ObjectIndex(1)), released)
        assertEquals(listOf(ObjectIndex(2)), destroyed)
        assertEquals(emptyList(), restoredValues)
    }

    @Test fun `saveRange empty range writes magic byte 26`() {
        val store = SaveStore()
        saveRange(Vm(syntheticGame(emptyList()), Natives { _, _, _ -> 0 }), store, "E.BIN", 2, 1)
        assertContentEquals(byteArrayOf(26), store.read("E.BIN"))
    }
}
