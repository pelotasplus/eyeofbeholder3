package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.ResFile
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
) {
    val memory = Memory(lowMemory)
    val objects = arrayOfNulls<Instance>(ObjectIndex.NUM_OBJECTS)

    internal val stack: RegionId = memory.allocate(RegionKind.STACK, STACK_SIZE).region

    /** Where the next frame starts; the stack grows down from here. */
    internal var stackBase = STACK_SIZE

    private val classes = mutableMapOf<ResourceId, ObjectClass>()
    private val code = mutableMapOf<ResourceId, RegionId>()

    fun classOf(code: ResourceId): ObjectClass = classes.getOrPut(code) { link(res, code) }

    internal fun codeRegion(program: Program): RegionId =
        code.getOrPut(program.code) { memory.load(RegionKind.CODE, program.bytes).region }

    fun createInstance(index: ObjectIndex, code: ResourceId): Instance {
        if (index.value !in objects.indices) throw VmFault("$index is outside the object list")
        if (objects[index.value] != null) throw VmFault("$index is already taken")
        val cls = classOf(code)
        val instance = Instance(index, cls, memory.allocate(RegionKind.INSTANCE, cls.instanceSize))
        objects[index.value] = instance
        return instance
    }

    /** Creates the program at [index], or at the first free program slot when null, and sends it CREATE. */
    suspend fun createProgram(index: ObjectIndex?, code: ResourceId): ObjectIndex? =
        create(index ?: firstFree(ObjectIndex.NUM_ENTITIES until ObjectIndex.NUM_OBJECTS), code)

    suspend fun createObject(code: ResourceId): ObjectIndex? = create(firstFree(0 until ObjectIndex.NUM_ENTITIES), code)

    /** Sends DESTROY, frees the object, and answers what DESTROY answered. */
    suspend fun destroyObject(index: ObjectIndex): Int {
        val result = send(index, MessageNumber.DESTROY, emptyList())
        destroyInstance(index)
        return result
    }

    private suspend fun create(index: ObjectIndex?, code: ResourceId): ObjectIndex? {
        if (index == null) return null
        createInstance(index, code)
        send(index, MessageNumber.CREATE, emptyList())
        return index
    }

    private fun firstFree(range: IntRange): ObjectIndex? = range.firstOrNull { objects[it] == null }?.let(::ObjectIndex)

    fun destroyInstance(index: ObjectIndex) {
        val instance = objects.getOrNull(index.value) ?: throw VmFault("$index is not there to destroy")
        memory.free(instance.memory.region)
        objects[index.value] = null
    }

    /** The handler's result, or -1 when there is no object at [target] or it has no handler. */
    suspend fun send(target: ObjectIndex, message: MessageNumber, args: List<Int>): Int {
        if (target.value and 0xFFFF == 0xFFFF) return -1
        val instance = objects.getOrNull(target.value) ?: return -1
        val handlers = instance.cls.handlers[message] ?: return -1
        return execute(instance, handlers, 0, args)
    }

    internal suspend fun callNative(name: String, args: List<Int>): Int = natives.call(this, name, args)

    private val nativeNames: Map<Int, String> by lazy { nativeTable(res) }
    private val nativeSlots: Map<String, Int> by lazy { nativeNames.entries.associate { it.value to it.key } }

    /** What a script holds for a native between naming it and calling it: its slot in the table. */
    internal fun nativeSlot(name: String): Int = nativeSlots.getValue(name)

    internal fun nativeName(slot: Int): String? = nativeNames[slot]

    /**
     * Runs handler [index] of [handlers] with [args] laid out as a frame expects them: the first at
     * the frame pointer, each next one four bytes above.
     */
    internal suspend fun execute(instance: Instance, handlers: List<Handler>, index: Int, args: List<Int>): Int {
        val base = stackBase
        val fptr = base - 4 * args.size
        args.forEachIndexed { i, value -> memory.setU32(VmPointer.of(stack, fptr + 4 * i), value) }
        return try {
            Execution(this, instance, handlers, index, fptr).run()
        } finally {
            stackBase = base
        }
    }

    companion object {
        const val STACK_SIZE = 16384
    }
}
