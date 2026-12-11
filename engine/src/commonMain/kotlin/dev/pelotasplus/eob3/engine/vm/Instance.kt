package dev.pelotasplus.eob3.engine.vm

/** A live object. [memory] is its own region: a 4-byte header, then every class's statics. */
class Instance(val index: ObjectIndex, val cls: ObjectClass, val memory: VmPointer)
