package dev.pelotasplus.eob3.engine.vm

/**
 * Everything a script calls by name. [args] are in the order the script wrote them. A native may
 * send messages back into [vm]; those run nested inside the call.
 */
fun interface Natives {
    suspend fun call(vm: Vm, name: String, args: List<Int>): Int
}

/** Called before every instruction; suspending here is how a running script gives way. */
fun interface StepBudget {
    suspend fun step()
}
