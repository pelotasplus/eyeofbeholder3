package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.StepBudget
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

/** The rung-1a exit test: the VM makes the reference run's native calls, from the first to the title's wait for input. */
class BootTraceTest {
    @Test fun `the VM boots to the title making the recorded native calls`() = runBlocking {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val trace = loadTrace()
        val replay = ReplayNatives(trace)
        val noHost = Natives { _, name, _ -> fail("$name reached the host; the replay answers every native but the VM's own") }

        val stop = assertFailsWith<StopRun> { boot(res!!, noHost, wrap = replay::around) }

        assertEquals(trace.lastIndex, stop.call)
        assertEquals("dispatch_event", trace[stop.call].name)
        assertEquals(0, trace[stop.call].depth)
        assertEquals(trace.size, replay.position)
    }

    @Test fun `a boot that gives way every few instructions makes the same calls`() = runBlocking {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val trace = loadTrace()
        val replay = ReplayNatives(trace)
        var steps = 0
        val noHost = Natives { _, name, _ -> fail("$name reached the host") }

        assertFailsWith<StopRun> {
            boot(res!!, noHost, wrap = replay::around, budget = StepBudget { if (++steps % 7 == 0) yield() })
        }

        assertEquals(trace.size, replay.position)
    }
}
