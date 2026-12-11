package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ProcessExit
import kotlin.test.assertEquals
import kotlin.test.fail

/** The recorded run's last call never returned, so a replay can go no further than it. */
class StopRun(val call: Int) : Exception("stopped at call $call")

/**
 * Plays a recorded trace back to the VM. Each call must be the next one recorded, by name, by
 * nesting and by argument; the VM's own natives then run for real and must answer what was
 * recorded, and every other native answers with the recorded result.
 *
 * One replay spans every run of the game, so it wraps each run's natives in turn ([around]).
 */
class ReplayNatives(private val trace: List<TraceEntry>) {
    var position = 0
        private set
    private var depth = 0

    /** Every run that ended by launching another program, in order. */
    val exits = mutableListOf<ProcessExit>()

    fun around(next: Natives) = Natives { call, name, args ->
        val n = position++
        val entry = trace.getOrNull(n) ?: fail("call $n, $name$args, is past the end of the trace")
        assertEquals(entry.name, name, "call $n")
        assertEquals(entry.depth, depth, "call $n, $name, nests at the wrong depth")
        assertEquals(entry.args.map { comparable(name, it.toInt()) }, args.map { comparable(name, it) }, "call $n, $name, arguments")
        if (entry.ret == null && !entry.unwound) throw StopRun(n)
        depth++
        try {
            if (name in VM_OWNED) {
                try {
                    next.call(call, name, args)
                } catch (exit: ProcessExit) {
                    exits += exit
                    throw exit
                }.also { result ->
                    if (name in RETURNS_A_VALUE) assertEquals(entry.ret?.toInt(), result, "call $n, $name, result")
                }
            } else {
                entry.ret?.toInt() ?: 0
            }
        } finally {
            depth--
        }
    }

    /**
     * A string argument is a pointer whose segment is wherever the program happened to be loaded;
     * only the offset into the program says which string it is.
     */
    private fun comparable(name: String, arg: Int) = if (name in TAKES_STRINGS) arg and 0xFFFF else arg

    private companion object {
        val VM_OWNED = setOf("create_program", "create_object", "destroy_object", "peekmem", "pokemem", "launch")
        val RETURNS_A_VALUE = setOf("create_program", "create_object", "destroy_object", "peekmem")
        val TAKES_STRINGS = setOf("launch")
    }
}
