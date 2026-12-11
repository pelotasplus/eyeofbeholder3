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
import kotlin.test.assertTrue
import kotlin.test.fail

/** The VM makes the reference run's native calls, from the first to the title's wait for input. */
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

    @Test fun `the first run launches with exit 127 and the strings at the recorded offsets of start's code`() = runBlocking {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val trace = loadTrace()
        val replay = ReplayNatives(trace)
        assertFailsWith<StopRun> { boot(res!!, Natives { _, name, _ -> fail(name) }, wrap = replay::around) }

        val code = res!!.bytesOf("start")
        val recorded = trace.single { it.name == "launch" }.args.map { (it and 0xFFFF).toInt() }
        val expected = recorded.map { at -> String(code, at, code.drop(at).indexOf(0), Charsets.ISO_8859_1) }
        val exit = replay.exits.single()
        assertEquals(127, exit.code)
        assertEquals(expected, exit.command)
        assertTrue(exit.command[1].isNotEmpty())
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
