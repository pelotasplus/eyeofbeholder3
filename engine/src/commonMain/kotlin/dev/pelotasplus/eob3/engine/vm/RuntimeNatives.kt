package dev.pelotasplus.eob3.engine.vm

/**
 * The game ended its own process: `launch` hands over to another program, here [command] (the
 * directory, the program, and its two arguments), and never returns.
 */
class ProcessExit(val code: Int, val command: List<String>) : Exception("exit $code: $command")

/** The natives that act on the VM itself; every other name goes to [next]. */
class RuntimeNatives(private val next: Natives) : Natives {
    override suspend fun call(call: NativeCall, name: String, args: List<Int>): Int = when (name) {
        "create_program" -> call.createProgram(args[0].takeIf { it != -1 }?.let(::ObjectIndex), ResourceId(args[1]))
            .orNone()
        "create_object" -> call.createObject(ResourceId(args[0])).orNone()
        "destroy_object" -> call.destroyObject(ObjectIndex(args[0]))
        "peekmem" -> call.vm.memory.u32(VmPointer(args[0]))
        "pokemem" -> 0.also { call.vm.memory.setU32(VmPointer(args[0]), args[1]) }
        "launch" -> {
            val command = args.map { if (it == 0) "" else call.vm.memory.cString(VmPointer(it)) }
            call.send(ObjectIndex.BOOTSTRAP, MessageNumber.DESTROY, emptyList())
            throw ProcessExit(LAUNCHED, command)
        }
        else -> next.call(call, name, args)
    }

    private fun ObjectIndex?.orNone() = this?.value ?: -1

    private companion object {
        const val LAUNCHED = 127
    }
}
