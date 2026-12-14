package dev.pelotasplus.eob3.engine.vm

import kotlin.jvm.JvmInline

/** A slot in the object list: 0 until [NUM_ENTITIES] for objects, the rest for programs. */
@JvmInline
value class ObjectIndex(val value: Int) {
    override fun toString() = "#$value"

    companion object {
        const val NUM_OBJECTS = 2048
        const val NUM_ENTITIES = 2000
        val BOOTSTRAP = ObjectIndex(2000)
    }
}

@JvmInline
value class MessageNumber(val value: Int) {
    override fun toString() = "M:$value"

    companion object {
        val CREATE = MessageNumber(0)
        val DESTROY = MessageNumber(1)
        val RESTORE = MessageNumber(2)
    }
}

@JvmInline
value class ResourceId(val value: Int) {
    override fun toString() = "res $value"
}
