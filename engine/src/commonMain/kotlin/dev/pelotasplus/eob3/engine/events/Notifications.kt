package dev.pelotasplus.eob3.engine.events

import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.NativeCall
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.VmFault

class Request(
    val client: ObjectIndex,
    val message: MessageNumber,
    val type: EventType,
    val parameter: Int,
) {
    var status: Int = 0
    var active: Boolean = true
        internal set

    companion object {
        const val NSX_IN_REGION = 0x100
        const val NSX_OUT_REGION = 0x200
    }
}

class Notifications {
    private val byType = Array(EventType.NUM_EVTYPES) { mutableListOf<Request>() }
    private var count = 0

    fun reset() {
        for (bucket in byType) {
            for (req in bucket) req.active = false
            bucket.clear()
        }
        count = 0
    }

    fun add(client: ObjectIndex, message: MessageNumber, type: EventType, parameter: Int) {
        if (type.value !in 1 until EventType.NUM_EVTYPES) {
            throw VmFault("event type ${type.value} out of range")
        }
        if (count >= CAPACITY) throw VmFault("notification list full")
        byType[type.value].add(Request(client, message, type, parameter))
        count++
    }

    fun cancel(client: ObjectIndex, message: MessageNumber?, type: EventType?, parameter: Int) {
        val range = if (type == null) {
            1 until EventType.NUM_EVTYPES
        } else {
            if (type.value !in 1 until EventType.NUM_EVTYPES) return
            type.value..type.value
        }
        for (ev in range) {
            val bucket = byType[ev]
            val it = bucket.iterator()
            while (it.hasNext()) {
                val req = it.next()
                if (req.client != client) continue
                if (message != null && req.message != message) continue
                if (!matchParameter(req.type, req.parameter, parameter)) continue
                req.active = false
                it.remove()
                count--
            }
        }
    }

    fun cancelAll(client: ObjectIndex) {
        for (ev in 1 until EventType.NUM_EVTYPES) {
            val bucket = byType[ev]
            val it = bucket.iterator()
            while (it.hasNext()) {
                val req = it.next()
                if (req.client != client) continue
                req.active = false
                it.remove()
                count--
            }
        }
    }

    fun cancelEntityRequests() {
        for (ev in 1 until EventType.NUM_EVTYPES) {
            val bucket = byType[ev]
            val it = bucket.iterator()
            while (it.hasNext()) {
                val req = it.next()
                if (req.client.value !in 0 until ObjectIndex.NUM_ENTITIES) continue
                req.active = false
                it.remove()
                count--
            }
        }
    }

    fun requests(type: EventType): List<Request> {
        if (type.value !in 0 until EventType.NUM_EVTYPES) return emptyList()
        return byType[type.value].toList()
    }

    companion object {
        const val CAPACITY = 768
    }
}

suspend fun dispatch(
    call: NativeCall,
    queue: EventQueue,
    notifications: Notifications,
    idle: suspend () -> Unit,
) {
    val ev = queue.fetch()
    if (ev == null) {
        idle()
        return
    }
    if (ev.type == EventType.FREE) return
    if (ev.type.value in EventType.FIRST_SYS_EVENT.value..EventType.LAST_SYS_EVENT.value &&
        queue.scanRange(EventType.FIRST_APP_EVENT, EventType.LAST_APP_EVENT) != null
    ) {
        queue.add(ev.type, ev.parameter, ev.owner)
        return
    }
    queue.currentEventType = ev.type
    for (req in notifications.requests(ev.type)) {
        if (!req.active) continue
        if (queue.currentEventType != ev.type) break
        if (matchParameter(ev.type, ev.parameter, req.parameter)) {
            call.send(req.client, req.message, listOf(ev.parameter, ev.owner))
        }
    }
}
