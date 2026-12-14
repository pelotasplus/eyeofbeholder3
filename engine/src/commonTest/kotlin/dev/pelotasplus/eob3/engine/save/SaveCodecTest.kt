package dev.pelotasplus.eob3.engine.save

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.events.Notifications
import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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
}
