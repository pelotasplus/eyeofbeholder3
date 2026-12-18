package dev.pelotasplus.eob3.engine.events

import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.NativeCall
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class NotificationsTest {
    private val driver = Asm().run {
        val create = handler(2)
        op(RCRS).u16(0).op(CALL).u8(0)
        end()
        ObjectSpec(10, "driver", exports = listOf("M:0" to "$create"), imports = listOf("C:tick" to "0"), body = build())
    }

    private fun listener(id: Int, msg: Int, actionNative: Int): ObjectSpec = Asm().run {
        val h = handler(2)
        op(RCRS).u16(0).push()
        op(LAD).u16(0).push()
        op(LAD).u16(0xFFFC).op(CALL).u8(2)
        end()
        ObjectSpec(
            id,
            "listener$id",
            exports = listOf("M:$msg" to "$h"),
            imports = listOf("C:act$actionNative" to "0"),
            body = build(),
        )
    }

    private fun setup(
        onAct: (Int, Int, Int) -> Unit,
        onTick: suspend (NativeCall) -> Unit,
    ): Vm {
        val specs = listOf(
            driver,
            listener(11, 5, 1),
            listener(12, 6, 2),
        )
        val vm = Vm(
            syntheticGame(specs, listOf("tick", "act1", "act2")),
            Natives { call, name, args ->
                when (name) {
                    "tick" -> {
                        onTick(call)
                        0
                    }
                    "act1" -> {
                        onAct(1, args[0], args[1])
                        0
                    }
                    "act2" -> {
                        onAct(2, args[0], args[1])
                        0
                    }
                    else -> error("unexpected $name")
                }
            },
        )
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.createInstance(ObjectIndex(3), ResourceId(12))
        return vm
    }

    @Test fun `requests run in registration order with parameter and owner as arguments`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Triple<Int, Int, Int>>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 0x1E61)
        notes.add(ObjectIndex(3), MessageNumber(6), EventType.KEYDOWN, -1)
        queue.add(EventType.KEYDOWN, 0x1E61, 42)

        val vm = setup({ who, p, o -> log.add(Triple(who, p, o)) }) { call ->
            dispatch(call, queue, notes) { error("should not idle") }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(Triple(1, 0x1E61, 42), Triple(2, 0x1E61, 42)), log)
    }

    @Test fun `dispatch skips requests whose parameter does not match`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 66)
        queue.add(EventType.KEYDOWN, 65, -1)

        val vm = setup({ who, _, _ -> log.add(who) }) { call ->
            dispatch(call, queue, notes) { error("should not idle") }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(emptyList(), log)
        assertFalse(queue.hasPending())
    }

    @Test fun `dispatch matches a timer request by threshold`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.TIMER, 5)
        queue.add(EventType.TIMER, 4, -1)
        queue.add(EventType.TIMER, 5, -1)
        queue.add(EventType.TIMER, 7, -1)

        val vm = setup({ who, p, _ -> if (who == 1) log.add(p) }) { call ->
            repeat(3) { dispatch(call, queue, notes) {} }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(5, 7), log)
    }

    @Test fun `a removed event is skipped by dispatch`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.remove(EventType.KEYDOWN, 65, -1)

        var idled = 0
        val vm = setup({ who, _, _ -> log.add(who) }) { call ->
            dispatch(call, queue, notes) { idled++ }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(emptyList(), log)
        assertEquals(0, idled)
    }

    @Test fun `a handler that cancels the next request stops it running`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.CLICK, -1)
        notes.add(ObjectIndex(3), MessageNumber(6), EventType.CLICK, -1)
        queue.add(EventType.CLICK, 0, -1)

        val vm = setup({ who, _, _ ->
            log.add(who)
            if (who == 1) notes.cancel(ObjectIndex(3), MessageNumber(6), EventType.CLICK, -1)
        }) { call ->
            dispatch(call, queue, notes) {}
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(1), log)
    }

    @Test fun `flush_input_events inside a handler stops the rest of the chain`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(3), MessageNumber(6), EventType.KEYDOWN, -1)
        queue.add(EventType.KEYDOWN, 65, -1)

        val vm = setup({ who, _, _ ->
            log.add(who)
            if (who == 1) queue.flushInput()
        }) { call ->
            dispatch(call, queue, notes) {}
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(1), log)
    }

    @Test fun `a nested dispatch inside a handler stops the rest of the chain`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(3), MessageNumber(6), EventType.KEYDOWN, -1)
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.add(EventType.CLICK, 0, -1)

        val specs = listOf(driver, listener(11, 5, 1), listener(12, 6, 2))
        val vm = Vm(
            syntheticGame(specs, listOf("tick", "act1", "act2")),
            Natives { call, name, _ ->
                when (name) {
                    "tick" -> {
                        dispatch(call, queue, notes) { error("should not idle") }
                        0
                    }
                    "act1" -> {
                        log.add(1)
                        dispatch(call, queue, notes) { error("should not idle") }
                        0
                    }
                    "act2" -> {
                        log.add(2)
                        0
                    }
                    else -> error("unexpected $name")
                }
            },
        )
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.createInstance(ObjectIndex(3), ResourceId(12))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(1), log)
        assertFalse(queue.hasPending())
    }

    @Test fun `a system event waits behind a queued app event`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        val log = mutableListOf<Int>()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(3), MessageNumber(6), EventType.FIRST_APP_EVENT, -1)
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.add(EventType.FIRST_APP_EVENT, 99, -1)

        val vm = setup({ who, _, _ -> log.add(who) }) { call ->
            repeat(3) { dispatch(call, queue, notes) {} }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(2, 1), log)
    }

    @Test fun `an empty queue calls idle and returns`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        var idled = 0

        val vm = setup({ _, _, _ -> }) { call ->
            dispatch(call, queue, notes) { idled++ }
        }
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(1, idled)
    }

    @Test fun `a FREE event is dropped without calling idle`() = runTest {
        val queue = EventQueue()
        val notes = Notifications()
        var idled = 0
        val vm = setup({ _, _, _ -> }) { call ->
            dispatch(call, queue, notes) { idled++ }
        }
        queue.add(EventType.FREE, 1, -1)
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
        assertEquals(0, idled)
        assertNull(queue.peek())
    }

    @Test fun `notification capacity is 768 and cancelling frees a slot`() {
        val notes = Notifications()
        repeat(768) { notes.add(ObjectIndex(1), MessageNumber(5), EventType.KEYDOWN, it) }
        val err = assertFailsWith<VmFault> { notes.add(ObjectIndex(1), MessageNumber(5), EventType.KEYDOWN, 999) }
        assertEquals("notification list full", err.message)
        notes.cancel(ObjectIndex(1), null, null, 0)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.KEYDOWN, 999)
        assertEquals(768, notes.requests(EventType.KEYDOWN).size)
    }

    @Test fun `reset deactivates requests, frees capacity, and bad event types fault`() {
        val notes = Notifications()
        val req = notes.requests(EventType.KEYDOWN).firstOrNull()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        val added = notes.requests(EventType.KEYDOWN).single()
        assertFalse(added === req)
        notes.reset()
        assertFalse(added.active)
        assertEquals(0, notes.requests(EventType.KEYDOWN).size)
        assertEquals(emptyList(), notes.requests(EventType(256)))
        assertEquals(
            "event type 0 out of range",
            assertFailsWith<VmFault> { notes.add(ObjectIndex(1), MessageNumber(5), EventType.FREE, -1) }.message,
        )
        assertEquals(
            "event type 256 out of range",
            assertFailsWith<VmFault> { notes.add(ObjectIndex(1), MessageNumber(5), EventType(256), -1) }.message,
        )
    }

    @Test fun `cancel with null type matches the message across types`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 65)
        notes.add(ObjectIndex(2), MessageNumber(6), EventType.CLICK, 65)
        notes.cancel(ObjectIndex(2), MessageNumber(5), null, 65)
        assertEquals(0, notes.requests(EventType.KEYDOWN).size)
        assertEquals(1, notes.requests(EventType.CLICK).size)
    }

    @Test fun `cancel with a type and wildcard message and parameter removes only that type`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 65)
        notes.add(ObjectIndex(2), MessageNumber(6), EventType.KEYDOWN, 66)
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.CLICK, 65)
        notes.cancel(ObjectIndex(2), null, EventType.KEYDOWN, -1)
        assertEquals(0, notes.requests(EventType.KEYDOWN).size)
        assertEquals(1, notes.requests(EventType.CLICK).size)
    }

    @Test fun `cancel of a timer request matches by threshold`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.TIMER, 7)
        notes.cancel(ObjectIndex(2), null, EventType.TIMER, 8)
        assertEquals(1, notes.requests(EventType.TIMER).size)
        notes.cancel(ObjectIndex(2), null, EventType.TIMER, 7)
        assertEquals(0, notes.requests(EventType.TIMER).size)
    }

    @Test fun `cancel with an out-of-range event type is a no-op`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.cancel(ObjectIndex(2), MessageNumber(5), EventType(256), -1)
        assertEquals(1, notes.requests(EventType.KEYDOWN).size)
    }

    @Test fun `cancel with another client leaves the request`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 65)
        notes.cancel(ObjectIndex(3), MessageNumber(5), EventType.KEYDOWN, 65)
        assertEquals(1, notes.requests(EventType.KEYDOWN).size)
    }

    @Test fun `cancel with another message leaves the request`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, 65)
        notes.cancel(ObjectIndex(2), MessageNumber(6), EventType.KEYDOWN, 65)
        assertEquals(1, notes.requests(EventType.KEYDOWN).size)
    }

    @Test fun `cancelEntityRequests frees clients below two thousand only`() {
        val notes = Notifications()
        notes.add(ObjectIndex(1999), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(2000), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.cancelEntityRequests()
        assertEquals(listOf(ObjectIndex(2000)), notes.requests(EventType.KEYDOWN).map { it.client })
    }

    @Test fun `cancelAll removes every request of that client and no other`() {
        val notes = Notifications()
        notes.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        notes.add(ObjectIndex(2), MessageNumber(6), EventType.CLICK, -1)
        notes.add(ObjectIndex(3), MessageNumber(5), EventType.KEYDOWN, -1)

        notes.cancelAll(ObjectIndex(2))

        assertEquals(1, notes.requests(EventType.KEYDOWN).size)
        assertEquals(ObjectIndex(3), notes.requests(EventType.KEYDOWN)[0].client)
        assertEquals(0, notes.requests(EventType.CLICK).size)
    }
}
