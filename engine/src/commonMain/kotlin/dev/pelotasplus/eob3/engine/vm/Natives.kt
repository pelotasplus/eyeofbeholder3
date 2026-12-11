package dev.pelotasplus.eob3.engine.vm

/**
 * Everything a script calls by name. [args] are in the order the script wrote them. A native may
 * re-enter the VM only through [call], and only while it is the innermost call; what it runs nests
 * inside the call.
 */
fun interface Natives {
    suspend fun call(call: NativeCall, name: String, args: List<Int>): Int
}

/**
 * One native call in progress: the only way back into the VM from a native. Its sends lay their
 * frames below the calling handler's stack.
 */
class NativeCall internal constructor(val vm: Vm, private val id: Int, private val base: Int) {
    suspend fun send(target: ObjectIndex, message: MessageNumber, args: List<Int>): Int =
        open().send(base, target, message, args)

    suspend fun createProgram(index: ObjectIndex?, code: ResourceId): ObjectIndex? = open().createProgram(base, index, code)

    suspend fun createObject(code: ResourceId): ObjectIndex? = open().createObject(base, code)

    suspend fun destroyObject(index: ObjectIndex): Int = open().destroyObject(base, index)

    private fun open(): Vm {
        if (!vm.isInnermost(id)) throw VmFault("re-entry from a native call that is not the innermost")
        return vm
    }
}

/** Called before every instruction; suspending here is how a running script gives way. */
fun interface StepBudget {
    suspend fun step()
}
