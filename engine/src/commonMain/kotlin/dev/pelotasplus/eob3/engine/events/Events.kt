package dev.pelotasplus.eob3.engine.events

import kotlin.jvm.JvmInline

@JvmInline
value class EventType(val value: Int) {
    companion object {
        val FREE = EventType(0)
        val TIMER = EventType(1)
        val MOUSEMOVE = EventType(2)
        val ENTER_REGION = EventType(3)
        val LEAVE_REGION = EventType(4)
        val LEFT_CLICK = EventType(5)
        val LEFT_RELEASE = EventType(6)
        val RIGHT_CLICK = EventType(7)
        val RIGHT_RELEASE = EventType(8)
        val CLICK = EventType(9)
        val RELEASE = EventType(10)
        val LEFT_CLICK_REGION = EventType(11)
        val LEFT_RELEASE_REGION = EventType(12)
        val RIGHT_CLICK_REGION = EventType(13)
        val RIGHT_RELEASE_REGION = EventType(14)
        val CLICK_REGION = EventType(15)
        val RELEASE_REGION = EventType(16)
        val KEYDOWN = EventType(17)

        val FIRST_SYS_EVENT = EventType(0)
        val LAST_SYS_EVENT = EventType(31)
        val FIRST_INPUT_EVENT = EventType(2)
        val LAST_INPUT_EVENT = EventType(17)
        val FIRST_APP_EVENT = EventType(32)
        val LAST_APP_EVENT = EventType(255)

        const val NUM_EVTYPES = 256
    }
}

class Event(var type: EventType, var parameter: Int, var owner: Int)

fun matchParameter(type: EventType, eventParameter: Int, testParameter: Int): Boolean {
    if (type == EventType.FREE) return false
    if (testParameter == -1) return true
    return when (type) {
        EventType.TIMER -> eventParameter >= testParameter
        else -> eventParameter == testParameter
    }
}

class EventQueue {
    private val slots = Array(CAPACITY) { Event(EventType.FREE, 0, 0) }
    private var head = 0
    private var tail = 0

    var currentEventType: EventType = EventType.FREE

    fun reset() {
        head = 0
        tail = 0
        currentEventType = EventType.FREE
    }

    fun add(type: EventType, parameter: Int, owner: Int = -1) {
        val slot = slots[head]
        slot.type = type
        slot.parameter = parameter
        slot.owner = owner
        head = (head + 1) % CAPACITY
        if (head == tail) tail = (tail + 1) % CAPACITY
    }

    fun find(type: EventType, parameter: Int): Event? {
        var t = tail
        while (t != head) {
            val ev = slots[t]
            t = (t + 1) % CAPACITY
            if (ev.type == type && matchParameter(ev.type, ev.parameter, parameter)) return ev
        }
        return null
    }

    fun remove(type: EventType?, parameter: Int, owner: Int) {
        var t = tail
        while (t != head) {
            val ev = slots[t]
            t = (t + 1) % CAPACITY
            if (owner != -1 && ev.owner != owner) continue
            if (type != null && ev.type != type) continue
            if (!matchParameter(ev.type, ev.parameter, parameter)) continue
            ev.type = EventType.FREE
        }
    }

    fun fetch(): Event? {
        if (tail == head) return null
        val slot = slots[tail]
        tail = (tail + 1) % CAPACITY
        return Event(slot.type, slot.parameter, slot.owner)
    }

    fun peek(): Event? = if (tail == head) null else slots[tail]

    fun hasPending(): Boolean {
        var t = tail
        while (t != head) {
            val ev = slots[t]
            t = (t + 1) % CAPACITY
            if (ev.type != EventType.FREE) return true
        }
        return false
    }

    fun scanRange(first: EventType, last: EventType): Event? {
        var t = tail
        while (t != head) {
            val ev = slots[t]
            t = (t + 1) % CAPACITY
            if (ev.type.value in first.value..last.value) return ev
        }
        return null
    }

    fun flushInput() {
        for (i in EventType.FIRST_INPUT_EVENT.value..EventType.LAST_INPUT_EVENT.value) {
            remove(EventType(i), -1, -1)
        }
        if (currentEventType.value in EventType.FIRST_INPUT_EVENT.value..EventType.LAST_INPUT_EVENT.value) {
            currentEventType = EventType.FREE
        }
    }

    companion object {
        const val CAPACITY = 128
    }
}
