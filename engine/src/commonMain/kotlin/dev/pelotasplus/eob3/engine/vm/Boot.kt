package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException

/** How the game's own process ended: normally, after handing over to [launched] programs on the way. */
class BootEnd(val launched: List<List<String>>)

/**
 * Runs the game the way its process is started, over and over: `start` is created as the bootstrap
 * and destroyed when its CREATE returns. A `launch` ends a run; [onLaunch] runs the program it named,
 * then the game starts again on a fresh VM that shares [lowMemory], which is how a run tells the
 * next one where it left off.
 *
 * [host] answers the natives the VM does not own. [wrap] sees every call, the VM's own included,
 * before anything answers it.
 */
suspend fun boot(
    res: ResFile,
    host: Natives,
    wrap: (Natives) -> Natives = { it },
    budget: StepBudget = StepBudget {},
    lowMemory: ByteArray = ByteArray(Memory.REGION_LIMIT),
    onDestroyed: (ObjectIndex) -> Unit = {},
    onLaunch: suspend (command: List<String>) -> Unit = {},
): BootEnd {
    try {
        val start = ResourceId(res.nameToId()["start"] ?: throw VmFault("the game has no program named start"))
        val launched = mutableListOf<List<String>>()
        repeat(MAX_RUNS) {
            val vm = Vm(res, wrap(RuntimeNatives(host)), budget, lowMemory, onDestroyed)
            try {
                vm.createProgram(ObjectIndex.BOOTSTRAP, start)
                vm.destroyObject(ObjectIndex.BOOTSTRAP)
                return BootEnd(launched)
            } catch (exit: ProcessExit) {
                launched += exit.command
                onLaunch(exit.command)
            }
        }
        throw VmFault("the game launched another program $MAX_RUNS times without ending")
    } catch (e: ResFormatException) {
        throw VmFault(e.message ?: "the game has malformed resource data", e)
    }
}

private const val MAX_RUNS = 8
