package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.nativeTable

/**
 * The object list, memory and stack that every handler runs against. [lowMemory] is passed in so
 * that what one run leaves there can be seen by the next.
 */
class Vm(
    val res: ResFile,
    private val natives: Natives,
    internal val budget: StepBudget = StepBudget {},
    lowMemory: ByteArray = ByteArray(Memory.REGION_LIMIT),
    private val onDestroyed: (ObjectIndex) -> Unit = {},
) {
    val memory = Memory(lowMemory)
    val objects = arrayOfNulls<Instance>(ObjectIndex.NUM_OBJECTS)

    internal val stack: RegionId = memory.allocate(RegionKind.STACK, STACK_SIZE).region

    /** Handlers running, parked ones included. */
    var live = 0
        private set

    private val openCalls = mutableListOf<OpenCall>()
    private var lastCallId = 0

    private val classes = mutableMapOf<ResourceId, ObjectClass>()
    private val code = mutableMapOf<ResourceId, RegionId>()

    fun classOf(code: ResourceId): ObjectClass = classes.getOrPut(code) {
        try {
            link(res, code)
        } catch (e: LinkException) {
            throw VmFault(e.message ?: "cannot link $code", e)
        } catch (e: ResFormatException) {
            throw VmFault(e.message ?: "program $code is malformed", e)
        } catch (e: IllegalArgumentException) {
            throw VmFault(e.message ?: "program $code is malformed", e)
        }
    }

    internal fun codeRegion(program: Program): RegionId =
        code.getOrPut(program.code) { memory.load(RegionKind.CODE, program.bytes).region }

    internal fun createInstance(index: ObjectIndex, code: ResourceId): Instance {
        if (index.value !in objects.indices) throw VmFault("$index is outside the object list")
        if (objects[index.value] != null) throw VmFault("$index is already taken")
        val cls = classOf(code)
        val instance = Instance(index, cls, memory.allocate(RegionKind.INSTANCE, cls.instanceSize))
        objects[index.value] = instance
        return instance
    }

    /**
     * Creates the program at [index], or at the first free program slot when null, and sends it CREATE.
     * Like every host entry point, a fault while a handler runs: natives go through [NativeCall].
     */
    suspend fun createProgram(index: ObjectIndex?, code: ResourceId): ObjectIndex? =
        fromHost().createProgram(STACK_SIZE, index, code)

    suspend fun createObject(code: ResourceId): ObjectIndex? = fromHost().createObject(STACK_SIZE, code)

    /** Sends DESTROY, frees the object, and answers what DESTROY answered. A DESTROY fault leaves the object live. */
    suspend fun destroyObject(index: ObjectIndex): Int = fromHost().destroyObject(STACK_SIZE, index)

    /** The handler's result, or -1 when there is no object at [target] or it has no handler. */
    suspend fun send(target: ObjectIndex, message: MessageNumber, args: List<Int>): Int =
        fromHost().send(STACK_SIZE, target, message, args)

    private fun fromHost(): Vm {
        if (live > 0) throw VmFault("send from outside while a handler is running")
        return this
    }

    internal suspend fun createProgram(base: Int, index: ObjectIndex?, code: ResourceId): ObjectIndex? =
        create(base, index ?: firstFree(ObjectIndex.NUM_ENTITIES until ObjectIndex.NUM_OBJECTS), code)

    internal suspend fun createObject(base: Int, code: ResourceId): ObjectIndex? =
        create(base, firstFree(0 until ObjectIndex.NUM_ENTITIES), code)

    internal suspend fun destroyObject(base: Int, index: ObjectIndex): Int {
        // A DESTROY fault propagates before the slot is freed or the host callback runs.
        val result = send(base, index, MessageNumber.DESTROY, emptyList())
        destroyInstance(index)
        onDestroyed(index)
        return result
    }

    private suspend fun create(base: Int, index: ObjectIndex?, code: ResourceId): ObjectIndex? {
        if (index == null) return null
        if (index.value in objects.indices && objects[index.value] != null) {
            destroyInstance(index)
            onDestroyed(index)
        }
        createInstance(index, code)
        send(base, index, MessageNumber.CREATE, emptyList())
        return index
    }

    /** A send whose frame starts at [base]. */
    internal suspend fun send(base: Int, target: ObjectIndex, message: MessageNumber, args: List<Int>): Int {
        if (target.value and 0xFFFF == 0xFFFF) return -1
        val instance = objects.getOrNull(target.value) ?: return -1
        val handlers = instance.cls.handlers[message] ?: return -1
        return execute(base, instance, handlers, 0, args)
    }

    private fun firstFree(range: IntRange): ObjectIndex? = range.firstOrNull { objects[it] == null }?.let(::ObjectIndex)

    internal fun destroyInstance(index: ObjectIndex) {
        val instance = objects.getOrNull(index.value) ?: throw VmFault("$index is not there to destroy")
        memory.free(instance.memory.region)
        objects[index.value] = null
    }

    /** Calls native [name]; what it sends back lays frames from [base] down. */
    internal suspend fun callNative(name: String, args: List<Int>, base: Int): Int {
        val id = ++lastCallId
        openCalls += OpenCall(id, live)
        try {
            return natives.call(NativeCall(this, id, base), name, SafeArgs(name, args))
        } finally {
            openCalls.removeAt(openCalls.lastIndex)
        }
    }

    /** Call [id] is the innermost open one and nothing it sent is still running. */
    internal fun isInnermost(id: Int): Boolean = openCalls.lastOrNull() == OpenCall(id, live)

    private data class OpenCall(val id: Int, val live: Int)

    private class SafeArgs(private val name: String, private val values: List<Int>) : AbstractList<Int>() {
        override val size: Int get() = values.size

        override fun get(index: Int): Int {
            if (index < 0 || index >= values.size) {
                val cause = IndexOutOfBoundsException("index $index, size ${values.size}")
                throw VmFault("$name: missing argument $index", cause)
            }
            return values[index]
        }
    }

    private val nativeNames: Map<Int, String> by lazy { nativeTable(res) }
    private val nativeSlots: Map<String, Int> by lazy { nativeNames.entries.associate { it.value to it.key } }

    /** What a script holds for a native between naming it and calling it: its slot in the table. */
    internal fun nativeSlot(name: String): Int = nativeSlots.getValue(name)

    internal fun nativeName(slot: Int): String? = nativeNames[slot]

    /**
     * Runs handler [index] of [handlers] with [args] laid out as a frame expects them: the first at
     * the frame pointer, each next one four bytes above, the last just below [base].
     */
    internal suspend fun execute(base: Int, instance: Instance, handlers: List<Handler>, index: Int, args: List<Int>): Int {
        if (base !in 0..STACK_SIZE || args.size.toLong() * 4 > base) {
            throw VmFault("frame of ${args.size} arguments does not fit in $base stack bytes")
        }
        val fptr = base - 4 * args.size
        args.forEachIndexed { i, value -> memory.setU32(VmPointer.of(stack, fptr + 4 * i), value) }
        live++
        try {
            return Execution(this, instance, handlers, index, fptr).run()
        } finally {
            live--
        }
    }

    companion object {
        const val STACK_SIZE = 16384
    }
}
