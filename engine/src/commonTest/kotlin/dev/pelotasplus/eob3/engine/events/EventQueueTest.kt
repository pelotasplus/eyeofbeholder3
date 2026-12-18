package dev.pelotasplus.eob3.engine.events

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventQueueTest {
    @Test fun `fetch is first in first out`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 0x1E61, -1)
        queue.add(EventType.CLICK, 0, 7)

        val first = queue.fetch()
        assertNotNull(first)
        assertEquals(EventType.KEYDOWN, first.type)
        assertEquals(0x1E61, first.parameter)
        assertEquals(-1, first.owner)

        val second = queue.fetch()
        assertNotNull(second)
        assertEquals(EventType.CLICK, second.type)
        assertEquals(0, second.parameter)
        assertEquals(7, second.owner)

        assertNull(queue.fetch())
    }

    @Test fun `the 128th event overwrites the oldest`() {
        val queue = EventQueue()
        for (i in 1..128) {
            queue.add(EventType.FIRST_APP_EVENT, i, -1)
        }
        val first = queue.fetch()
        assertNotNull(first)
        assertEquals(2, first.parameter)

        var count = 1
        var last = first.parameter
        while (true) {
            val ev = queue.fetch() ?: break
            count++
            last = ev.parameter
        }
        assertEquals(127, count)
        assertEquals(128, last)
    }

    @Test fun `a queue that wraps keeps FIFO order across fetches and adds`() {
        val queue = EventQueue()
        repeat(100) { queue.add(EventType.FIRST_APP_EVENT, it, -1) }
        for (i in 0 until 50) assertEquals(i, queue.fetch()?.parameter)
        for (i in 0 until 60) queue.add(EventType.FIRST_APP_EVENT, 100 + i, -1)
        for (i in 50 until 100) assertEquals(i, queue.fetch()?.parameter)
        for (i in 100 until 160) assertEquals(i, queue.fetch()?.parameter)
        assertNull(queue.fetch())
    }

    @Test fun `a full ring buffer overwrites the oldest event after wrapping`() {
        val queue = EventQueue()
        for (i in 0 until 100) queue.add(EventType.FIRST_APP_EVENT, i, -1)
        repeat(100) { queue.fetch() }
        for (i in 0 until 128) queue.add(EventType.FIRST_APP_EVENT, 1000 + i, -1)
        val drained = mutableListOf<Int>()
        while (true) {
            val ev = queue.fetch() ?: break
            drained += ev.parameter
        }
        assertEquals((1001..1127).toList(), drained)
    }

    @Test fun `scanRange with a reversed range returns null`() {
        val queue = EventQueue()
        queue.add(EventType.FIRST_APP_EVENT, 1, -1)
        assertNull(queue.scanRange(EventType.LAST_APP_EVENT, EventType.FIRST_APP_EVENT))
    }

    @Test fun `scanRange returns the first matching event in queue order`() {
        val queue = EventQueue()
        queue.add(EventType(EventType.FIRST_APP_EVENT.value + 1), 6, -1)
        queue.add(EventType.FIRST_APP_EVENT, 5, -1)
        assertEquals(6, queue.scanRange(EventType.FIRST_APP_EVENT, EventType.LAST_APP_EVENT)?.parameter)
    }

    @Test fun `scanRange includes its endpoints and excludes neighbours`() {
        val queue = EventQueue()
        queue.add(EventType(31), 4, -1)
        queue.add(EventType.FIRST_APP_EVENT, 5, -1)
        queue.add(EventType(256), 6, -1)
        assertEquals(5, queue.scanRange(EventType.FIRST_APP_EVENT, EventType.FIRST_APP_EVENT)?.parameter)
    }

    @Test fun `find matches a timer with wildcard parameter`() {
        val queue = EventQueue()
        queue.add(EventType.TIMER, 7, -1)
        assertEquals(7, queue.find(EventType.TIMER, -1)?.parameter)
    }

    @Test fun `scanRange skips removed entries and returns a later match`() {
        val queue = EventQueue()
        queue.add(EventType.FIRST_APP_EVENT, 1, -1)
        queue.add(EventType(EventType.FIRST_APP_EVENT.value + 1), 2, -1)
        queue.remove(EventType.FIRST_APP_EVENT, 1, -1)
        assertEquals(2, queue.scanRange(EventType.FIRST_APP_EVENT, EventType.LAST_APP_EVENT)?.parameter)
    }

    @Test fun `find ignores removed events`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.remove(EventType.KEYDOWN, 65, -1)
        assertNull(queue.find(EventType.KEYDOWN, -1))
    }

    @Test fun `find returns the first matching event in queue order`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.add(EventType.KEYDOWN, 66, -1)
        assertEquals(65, queue.find(EventType.KEYDOWN, -1)?.parameter)
    }

    @Test fun `find with a wildcard parameter skips removed events of the same type`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.KEYDOWN, 66, 2)
        queue.remove(EventType.KEYDOWN, 65, 1)
        val found = queue.find(EventType.KEYDOWN, -1)
        assertNotNull(found)
        assertEquals(66, found.parameter)
        assertEquals(2, found.owner)
    }

    @Test fun `find never matches the FREE event type`() {
        val queue = EventQueue()
        queue.add(EventType.FREE, 5, -1)
        queue.add(EventType.KEYDOWN, 65, -1)
        assertNull(queue.find(EventType.FREE, -1))
        assertNull(queue.find(EventType.FREE, 5))
        assertNotNull(queue.find(EventType.KEYDOWN, 65))
    }

    @Test fun `find returns null for a missing type or parameter`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        assertNotNull(queue.find(EventType.KEYDOWN, -1))
        assertNotNull(queue.find(EventType.KEYDOWN, 65))
        assertNull(queue.find(EventType.KEYDOWN, 66))
        assertNull(queue.find(EventType.CLICK, -1))
    }

    @Test fun `find uses timer thresholds and scanRange finds only events inside the range`() {
        val queue = EventQueue()
        queue.add(EventType.TIMER, 7, -1)
        assertNotNull(queue.find(EventType.TIMER, 5))
        assertNull(queue.find(EventType.TIMER, 8))
        queue.add(EventType.FIRST_APP_EVENT, 1, -1)
        queue.add(EventType.LAST_APP_EVENT, 2, -1)
        assertEquals(1, queue.scanRange(EventType.FIRST_APP_EVENT, EventType.LAST_APP_EVENT)?.parameter)
        assertEquals(
            2,
            queue.scanRange(EventType(EventType.FIRST_APP_EVENT.value + 1), EventType.LAST_APP_EVENT)?.parameter,
        )
        assertEquals(7, queue.scanRange(EventType.TIMER, EventType.TIMER)?.parameter)
        assertNull(queue.scanRange(EventType.KEYDOWN, EventType.KEYDOWN))
    }

    @Test fun `a timer request for 5 matches heartbeat 7`() {
        assertTrue(matchParameter(EventType.TIMER, 7, 5))
        assertTrue(matchParameter(EventType.TIMER, 5, 5))
        assertFalse(matchParameter(EventType.TIMER, 4, 5))
        assertTrue(matchParameter(EventType.TIMER, 1, -1))
        assertTrue(matchParameter(EventType.TIMER, 0, 0))
        assertTrue(matchParameter(EventType.TIMER, 3, 0))
        assertFalse(matchParameter(EventType.FREE, 5, -1))
    }

    @Test fun `a new queue has no current event type`() {
        assertEquals(EventType.FREE, EventQueue().currentEventType)
    }

    @Test fun `remove with wildcard parameter matches every parameter of that type`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.KEYDOWN, 66, 1)
        queue.remove(EventType.KEYDOWN, -1, 1)
        assertFalse(queue.hasPending())
    }

    @Test fun `remove with null type matches every type of that owner`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.CLICK, 0, 1)
        queue.add(EventType.CLICK, 1, 2)
        queue.remove(null, -1, 1)
        assertEquals(EventType.FREE, queue.fetch()?.type)
        assertEquals(EventType.FREE, queue.fetch()?.type)
        val kept = queue.fetch()
        assertEquals(EventType.CLICK, kept?.type)
        assertEquals(2, kept?.owner)
    }

    @Test fun `remove with null type and wildcards clears every event`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.CLICK, 0, 2)
        queue.remove(null, -1, -1)
        assertFalse(queue.hasPending())
    }

    @Test fun `remove with null type and a specific parameter removes only matches`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.CLICK, 65, 2)
        queue.remove(null, 65, 1)
        assertNull(queue.find(EventType.KEYDOWN, 65))
        val kept = queue.find(EventType.CLICK, 65)
        assertNotNull(kept)
        assertEquals(2, kept.owner)
    }

    @Test fun `remove with another type leaves events`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.remove(EventType.CLICK, 65, 1)
        val kept = queue.fetch()
        assertEquals(EventType.KEYDOWN, kept?.type)
        assertEquals(65, kept?.parameter)
        assertEquals(1, kept?.owner)
        assertNull(queue.fetch())
    }

    @Test fun `remove with another parameter leaves events`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.remove(EventType.KEYDOWN, 66, 1)
        val kept = queue.fetch()
        assertEquals(EventType.KEYDOWN, kept?.type)
        assertEquals(65, kept?.parameter)
        assertEquals(1, kept?.owner)
        assertNull(queue.fetch())
    }

    @Test fun `remove with another owner leaves events`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.remove(EventType.KEYDOWN, 65, 2)
        val kept = queue.fetch()
        assertEquals(EventType.KEYDOWN, kept?.type)
        assertEquals(65, kept?.parameter)
        assertEquals(1, kept?.owner)
        assertNull(queue.fetch())
    }

    @Test fun `remove with null type wildcard owner and parameter removes all matches`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.CLICK, 65, 2)
        queue.add(EventType.KEYDOWN, 66, 1)
        queue.remove(null, 65, -1)
        assertNull(queue.find(EventType.KEYDOWN, 65))
        assertNull(queue.find(EventType.CLICK, 65))
        assertNotNull(queue.find(EventType.KEYDOWN, 66))
    }

    @Test fun `remove with wildcard owner clears every owner's match`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.KEYDOWN, 65, 2)
        queue.add(EventType.KEYDOWN, 66, 1)
        queue.add(EventType.CLICK, 65, 1)
        queue.remove(EventType.KEYDOWN, 65, -1)
        assertNull(queue.find(EventType.KEYDOWN, 65))
        assertNotNull(queue.find(EventType.KEYDOWN, 66))
        assertNotNull(queue.find(EventType.CLICK, 65))
    }

    @Test fun `remove of a timer with a threshold keeps earlier heartbeats`() {
        val queue = EventQueue()
        queue.add(EventType.TIMER, 3, -1)
        queue.add(EventType.TIMER, 7, -1)
        queue.remove(EventType.TIMER, 5, -1)
        assertEquals(3, queue.fetch()?.parameter)
        assertEquals(EventType.FREE, queue.fetch()?.type)
    }

    @Test fun `remove on an empty queue is a no-op`() {
        val queue = EventQueue()
        queue.remove(EventType.KEYDOWN, -1, -1)
        assertFalse(queue.hasPending())
        assertNull(queue.fetch())
    }

    @Test fun `peek returns the first event without consuming it`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        assertEquals(65, queue.peek()?.parameter)
        assertEquals(65, queue.peek()?.parameter)
        assertEquals(65, queue.fetch()?.parameter)
        assertNull(queue.peek())
    }

    @Test fun `fetch and peek on an empty queue return null`() {
        assertNull(EventQueue().fetch())
        assertNull(EventQueue().peek())
    }

    @Test fun `add defaults the owner to -1`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65)
        assertEquals(-1, queue.peek()!!.owner)
    }

    @Test fun `scanRange on an empty queue returns null`() {
        assertNull(EventQueue().scanRange(EventType.FIRST_APP_EVENT, EventType.LAST_APP_EVENT))
    }

    @Test fun `keydown parameters match exactly or by wildcard`() {
        assertTrue(matchParameter(EventType.KEYDOWN, 65, -1))
        assertTrue(matchParameter(EventType.KEYDOWN, 65, 65))
        assertFalse(matchParameter(EventType.KEYDOWN, 65, 66))
        assertFalse(matchParameter(EventType.KEYDOWN, 66, 65))
    }

    @Test fun `a mouse move replaces the queued one's parameter`() {
        val queue = EventQueue()
        queue.add(EventType.MOUSEMOVE, (10 shl 16) or 20, -1)
        val existing = queue.find(EventType.MOUSEMOVE, -1)
        assertNotNull(existing)
        existing.parameter = (30 shl 16) or 40

        val fetched = queue.fetch()
        assertNotNull(fetched)
        assertEquals((30 shl 16) or 40, fetched.parameter)
        assertNull(queue.fetch())
    }

    @Test fun `flushInput clears input currentEventType but keeps an app one`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.add(EventType.FIRST_APP_EVENT, 1, -1)
        queue.currentEventType = EventType.KEYDOWN
        queue.flushInput()
        assertEquals(EventType.FREE, queue.currentEventType)
        assertNull(queue.find(EventType.KEYDOWN, -1))
        assertTrue(queue.hasPending())
        queue.currentEventType = EventType.FIRST_APP_EVENT
        queue.flushInput()
        assertEquals(EventType.FIRST_APP_EVENT, queue.currentEventType)
        assertTrue(queue.hasPending())
        assertEquals(EventType.FREE, queue.fetch()?.type)
        val app = queue.fetch()
        assertEquals(EventType.FIRST_APP_EVENT, app?.type)
        assertEquals(1, app?.parameter)
    }

    @Test fun `flushInput removes input events but keeps timers and their current type`() {
        val queue = EventQueue()
        queue.add(EventType.TIMER, 1, -1)
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.currentEventType = EventType.TIMER
        queue.flushInput()
        assertNull(queue.find(EventType.KEYDOWN, -1))
        assertEquals(EventType.TIMER, queue.currentEventType)
        val first = queue.fetch()
        assertEquals(EventType.TIMER, first?.type)
        assertFalse(queue.hasPending())
    }

    @Test fun `flushInput removes every input event type and keeps app events`() {
        val queue = EventQueue()
        for (value in EventType.FIRST_INPUT_EVENT.value..EventType.LAST_INPUT_EVENT.value) {
            queue.add(EventType(value), value, -1)
        }
        queue.add(EventType.TIMER, 1, -1)
        queue.add(EventType.FIRST_APP_EVENT, 2, -1)
        queue.flushInput()
        val remaining = mutableListOf<EventType>()
        while (true) {
            val ev = queue.fetch() ?: break
            if (ev.type != EventType.FREE) remaining += ev.type
        }
        assertEquals(listOf(EventType.TIMER, EventType.FIRST_APP_EVENT), remaining)
    }

    @Test fun `hasPending becomes false after the last event is fetched`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        assertTrue(queue.hasPending())
        queue.fetch()
        assertFalse(queue.hasPending())
        assertNull(queue.peek())
    }

    @Test fun `add after reset queues a fresh event`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.reset()
        queue.add(EventType.CLICK, 0, 2)
        val ev = queue.fetch()
        assertEquals(EventType.CLICK, ev?.type)
        assertEquals(0, ev?.parameter)
        assertEquals(2, ev?.owner)
        assertNull(queue.fetch())
    }

    @Test fun `reset clears queued events and the current event type`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, -1)
        queue.currentEventType = EventType.KEYDOWN
        queue.reset()
        assertFalse(queue.hasPending())
        assertEquals(EventType.FREE, queue.currentEventType)
        assertNull(queue.fetch())
    }

    @Test fun `hasPending ignores free slots left by remove`() {
        val queue = EventQueue()
        assertFalse(queue.hasPending())
        queue.add(EventType.KEYDOWN, 65, -1)
        assertTrue(queue.hasPending())
        queue.remove(EventType.KEYDOWN, 65, -1)
        assertFalse(queue.hasPending())
        assertEquals(EventType.FREE, queue.fetch()?.type)
        assertNull(queue.peek())
        queue.add(EventType.KEYDOWN, 66, -1)
        assertTrue(queue.hasPending())
        val kept = queue.fetch()
        assertEquals(EventType.KEYDOWN, kept?.type)
        assertEquals(66, kept?.parameter)
        assertNull(queue.fetch())
    }

    @Test fun `remove can match by owner and with type or parameter wildcards`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.KEYDOWN, 65, 2)
        queue.remove(EventType.KEYDOWN, 65, 1)
        val first = queue.fetch()!!
        assertEquals(EventType.FREE, first.type)
        assertEquals(2, queue.fetch()!!.owner)

        queue.add(EventType.KEYDOWN, 65, 3)
        queue.add(EventType.CLICK, 0, 4)
        queue.remove(null, -1, -1)
        assertEquals(EventType.FREE, queue.fetch()!!.type)
        assertEquals(EventType.FREE, queue.fetch()!!.type)
        assertNull(queue.fetch())
    }

    @Test fun `find scanRange and remove work across the ring buffer wrap`() {
        val queue = EventQueue()
        for (i in 0 until 100) queue.add(EventType.KEYDOWN, i, -1)
        repeat(90) { queue.fetch() }
        for (i in 0 until 100) queue.add(EventType.TIMER, i, -1)
        queue.add(EventType.KEYDOWN, 200, -1)
        assertEquals(99, queue.find(EventType.TIMER, 99)?.parameter)
        assertEquals(200, queue.find(EventType.KEYDOWN, 200)?.parameter)
        assertEquals(90, queue.scanRange(EventType.KEYDOWN, EventType.KEYDOWN)?.parameter)
        for (i in 90..99) queue.remove(EventType.KEYDOWN, i, -1)
        assertEquals(200, queue.scanRange(EventType.KEYDOWN, EventType.KEYDOWN)?.parameter)
        queue.remove(EventType.TIMER, -1, -1)
        val remaining = mutableListOf<Event>()
        while (true) {
            val ev = queue.fetch() ?: break
            if (ev.type != EventType.FREE) remaining += ev
        }
        assertEquals(1, remaining.size)
        assertEquals(EventType.KEYDOWN, remaining.single().type)
        assertEquals(200, remaining.single().parameter)
    }

    @Test fun `remove marks matching slots free in place`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 65, 1)
        queue.add(EventType.KEYDOWN, 66, 2)
        queue.remove(EventType.KEYDOWN, 65, -1)

        val first = queue.fetch()
        assertNotNull(first)
        assertEquals(EventType.FREE, first.type)

        val second = queue.fetch()
        assertNotNull(second)
        assertEquals(EventType.KEYDOWN, second.type)
        assertEquals(66, second.parameter)
    }

    @Test fun `a FREE event is pending only as a fetchable slot`() {
        val queue = EventQueue()
        queue.add(EventType.FREE, 1, 2)
        assertFalse(queue.hasPending())
        val ev = queue.fetch()
        assertNotNull(ev)
        assertEquals(EventType.FREE, ev.type)
        assertEquals(2, ev.owner)
    }

    @Test fun `a new queue starts with the FREE current event type`() {
        assertEquals(EventType.FREE, EventQueue().currentEventType)
    }

    @Test fun `event type table has 256 entries`() {
        assertEquals(256, EventType.NUM_EVTYPES)
    }

    @Test fun `removing the same event twice leaves an unrelated event`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 1, -1)
        queue.add(EventType.CLICK, 2, -1)
        queue.remove(EventType.KEYDOWN, 1, -1)
        queue.remove(EventType.KEYDOWN, 1, -1)
        assertTrue(queue.hasPending())
        assertEquals(EventType.FREE, queue.fetch()?.type)
        assertEquals(EventType.CLICK, queue.fetch()?.type)
    }

    @Test fun `fetch returns a copy of the stored event`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 7, 2)
        val stored = queue.peek()!!
        val ev = queue.fetch()!!
        assertNotSame(stored, ev)
        ev.parameter = 9
        assertEquals(7, stored.parameter)
        assertNull(queue.peek())
    }

    @Test fun `event queue capacity is 128`() {
        assertEquals(128, EventQueue.CAPACITY)
    }

    @Test fun `remove with an out-of-range type leaves events`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 1, -1)
        queue.remove(EventType(999), -1, -1)
        assertTrue(queue.hasPending())
        assertEquals(1, queue.fetch()?.parameter)
    }

    @Test fun `remove with wildcard parameter only frees the matching owner`() {
        val queue = EventQueue()
        queue.add(EventType.KEYDOWN, 1, 7)
        queue.add(EventType.KEYDOWN, 1, 8)
        queue.remove(EventType.KEYDOWN, -1, 7)
        val first = queue.fetch()!!
        assertEquals(EventType.FREE, first.type)
        assertEquals(7, first.owner)
        val second = queue.fetch()!!
        assertEquals(EventType.KEYDOWN, second.type)
        assertEquals(8, second.owner)
    }
}
