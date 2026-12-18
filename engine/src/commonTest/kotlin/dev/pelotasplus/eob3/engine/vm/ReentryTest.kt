package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.vm.Opcode.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * `worker` (code 10) in object 1: CREATE adds what each `wait` answers to 40, or 2 when it calls none.
 * `other` (code 11) in object 2: M:5 answers its argument plus one.
 */
class ReentryTest {
    private val outside = "send from outside while a handler is running"
    private val notInnermost = "re-entry from a native call that is not the innermost"

    private fun worker(callsWait: Int) = Asm().run {
        val create = handler(2)
        shtc(40)
        repeat(callsWait) { push().op(RCRS).u16(0).op(CALL).u8(0).op(ADD) }
        if (callsWait == 0) push().shtc(2).op(ADD)
        end()
        ObjectSpec(10, "worker", exports = listOf("M:0" to "$create"), imports = listOf("C:wait" to "0"), body = build())
    }

    private val other = Asm().run {
        val five = handler(2)
        op(LAD).u16(0).push().shtc(1).op(ADD).end()
        ObjectSpec(11, "other", exports = listOf("M:5" to "$five"), body = build())
    }

    private fun vm(callsWait: Int = 1, budget: StepBudget = StepBudget {}, wait: suspend (NativeCall) -> Int = { 2 }): Vm {
        val vm = Vm(syntheticGame(listOf(worker(callsWait), other), listOf("wait")), Natives { call, _, _ -> wait(call) }, budget)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        return vm
    }

    private suspend fun Vm.create() = send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
    private suspend fun Vm.poke(target: Int = 2) = send(ObjectIndex(target), MessageNumber(5), listOf(1))

    @Test fun `a host send while a handler is paused at a step is a fault, and the paused handler still answers right`() = runTest {
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var steps = 0
        val vm = vm(callsWait = 0, budget = StepBudget { if (++steps == 3) { paused.complete(Unit); resume.await() } })
        val result = async { vm.create() }
        paused.await()

        assertEquals(outside, assertFailsWith<VmFault> { vm.poke() }.message)
        assertEquals(outside, assertFailsWith<VmFault> { vm.createObject(ResourceId(11)) }.message)
        assertEquals(outside, assertFailsWith<VmFault> { vm.createProgram(null, ResourceId(11)) }.message)
        assertEquals(outside, assertFailsWith<VmFault> { vm.destroyObject(ObjectIndex(2)) }.message)
        resume.complete(Unit)

        assertEquals(42, result.await())
    }

    @Test fun `a host send while a handler is parked inside a native is a fault`() = runTest {
        val parked = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val vm = vm { parked.complete(Unit); resume.await(); 2 }
        val result = async { vm.create() }
        parked.await()

        assertEquals(1, vm.live)
        assertEquals(outside, assertFailsWith<VmFault> { vm.poke() }.message)
        resume.complete(Unit)

        assertEquals(42, result.await())
    }

    @Test fun `a native may send through its call, and the other handler's result comes back`() = runTest {
        val vm = vm { call -> call.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }
        assertEquals(42, vm.create())
    }

    @Test fun `a native call kept and used after it returned is a fault`() = runTest {
        var kept: NativeCall? = null
        val vm = vm { call -> 2.also { kept = call } }
        assertEquals(42, vm.create())
        assertEquals(notInnermost, assertFailsWith<VmFault> { kept!!.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }.message)
        assertEquals(notInnermost, assertFailsWith<VmFault> { kept!!.createObject(ResourceId(11)) }.message)
    }

    @Test fun `a native call kept and used inside a later native call is a fault`() = runTest {
        var kept: NativeCall? = null
        val vm = vm(callsWait = 2) { call ->
            val stale = kept
            if (stale == null) 2.also { kept = call } else stale.send(ObjectIndex(2), MessageNumber(5), listOf(1))
        }
        assertEquals(notInnermost, assertFailsWith<VmFault> { vm.create() }.message)
    }

    @Test fun `a second send through a call whose first send is paused is a fault`() = runTest {
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var steps = 0
        var overlap: VmFault? = null
        val budget = StepBudget { if (++steps == 6) { paused.complete(Unit); resume.await() } }
        val vm = vm(budget = budget) { call ->
            coroutineScope {
                val first = async { call.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }
                paused.await()
                overlap = assertFailsWith<VmFault> { call.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }
                resume.complete(Unit)
                first.await()
            }
        }
        assertEquals(42, vm.create())
        assertEquals(notInnermost, overlap?.message)
    }

    @Test fun `a native may send through its call again once a native nested in its first send has returned`() = runTest {
        var depth = 0
        val vm = vm { call ->
            if (depth++ > 0) return@vm 2
            val inner = call.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
            call.send(ObjectIndex(2), MessageNumber(5), listOf(inner))
        }
        assertEquals(40 + (40 + 2) + 1, vm.create())
    }

    @Test fun `a native may send through its call again once a native nested in its first send has faulted`() = runTest {
        var depth = 0
        val vm = vm { call ->
            if (depth++ > 0) throw VmFault("inner")
            val err = assertFailsWith<VmFault> { call.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
            assertEquals("inner", err.message)
            call.send(ObjectIndex(2), MessageNumber(5), listOf(1))
        }
        assertEquals(42, vm.create())
    }

    @Test fun `two nested native calls stay open and a returned inner call is stale while the outer is active`() = runTest {
        var outerCall: NativeCall? = null
        var innerCall: NativeCall? = null
        val vm = vm { call ->
            if (outerCall == null) {
                outerCall = call
                call.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
                val err = assertFailsWith<VmFault> {
                    innerCall!!.send(ObjectIndex(2), MessageNumber(5), listOf(1))
                }
                assertEquals(notInnermost, err.message)
                call.send(ObjectIndex(2), MessageNumber(5), listOf(1))
            } else {
                innerCall = call
                2
            }
        }
        assertEquals(42, vm.create())
        assertEquals(notInnermost, assertFailsWith<VmFault> { outerCall!!.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }.message)
    }

    @Test fun `a host send to an empty slot while a handler runs is a fault, not -1`() = runTest {
        val parked = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val vm = vm { parked.complete(Unit); resume.await(); 2 }
        val result = async { vm.create() }
        parked.await()

        assertEquals(outside, assertFailsWith<VmFault> { vm.poke(target = 9) }.message)
        resume.complete(Unit)
        result.await()
    }

    @Test fun `once the handler returns the host may send again`() = runTest {
        val vm = vm()
        assertEquals(42, vm.create())
        assertEquals(0, vm.live)
        assertEquals(2, vm.poke())
        assertEquals(-1, vm.poke(target = 9))
    }

    @Test fun `a fault or an exit inside a native leaves the VM open to the host`() = runTest {
        var kept: NativeCall? = null
        val faulting = vm { call -> kept = call; throw VmFault("boom") }
        assertEquals("boom", assertFailsWith<VmFault> { faulting.create() }.message)
        assertEquals(0, faulting.live)
        assertEquals(2, faulting.poke())
        assertEquals(notInnermost, assertFailsWith<VmFault> { kept!!.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }.message)

        val exiting = vm { call -> kept = call; throw ProcessExit(127, emptyList()) }
        val exit = assertFailsWith<ProcessExit> { exiting.create() }
        assertEquals(127, exit.code)
        assertEquals(emptyList(), exit.command)
        assertEquals(0, exiting.live)
        assertEquals(2, exiting.poke())
        assertEquals(notInnermost, assertFailsWith<VmFault> { kept!!.send(ObjectIndex(2), MessageNumber(5), listOf(1)) }.message)
    }

    @Test fun `cancelling a coroutine parked in a native unwinds live count and leaves VM open`() = runTest {
        val parked = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val vm = vm { parked.complete(Unit); never.await(); 0 }
        val job = async { vm.create() }
        parked.await()
        job.cancel()
        job.join()

        assertEquals(0, vm.live)
        assertEquals(2, vm.poke())
    }

    @Test fun `cancelling a coroutine paused at a step unwinds live count and leaves VM open`() = runTest {
        val paused = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        var steps = 0
        val vm = vm(callsWait = 0, budget = StepBudget {
            if (++steps == 3) {
                paused.complete(Unit)
                never.await()
            }
        })
        val job = async { vm.create() }
        paused.await()
        assertEquals(1, vm.live)
        job.cancel()
        job.join()

        assertEquals(0, vm.live)
        assertEquals(2, vm.poke())
    }
}
