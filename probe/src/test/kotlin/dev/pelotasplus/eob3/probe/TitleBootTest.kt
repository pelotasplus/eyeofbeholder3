package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Host
import dev.pelotasplus.eob3.engine.host.HostNatives
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class TitleBootTest {
    private fun bootToTitle(): Pair<Host, RecordingNatives> {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val recorder = RecordingNatives()
        var flushed = false
        val host = Host(
            res = res!!,
            clock = Clock {},
            idle = {
                if (flushed) throw StopRun(recorder.calls.lastIndex)
            },
        )
        val stopOnFlush = Natives { call, name, args ->
            if (name == "flush_input_events") flushed = true
            HostNatives(host).call(call, name, args)
        }
        runBlocking {
            assertFailsWith<StopRun> {
                boot(res, stopOnFlush, wrap = recorder::around, onDestroyed = host::objectDestroyed)
            }
        }
        return host to recorder
    }

    private fun comparable(name: String, arg: Long): Int =
        if (name in TAKES_STRINGS) (arg and 0xFFFF).toInt() else arg.toInt()

    @Test fun `on real natives the boot makes the recorded calls`() {
        val (_, recorder) = bootToTitle()
        val last = recorder.calls.last()
        assertEquals("dispatch_event", last.name)
        assertEquals(0, last.depth)

        val expected = loadTrace().filterNoOpDispatches()
        val actual = recorder.calls.filterNoOpDispatches()
        assertEquals(expected.size, actual.size, "filtered call count")

        for (i in expected.indices) {
            val e = expected[i]
            val a = actual[i]
            assertEquals(e.name, a.name, "call $i name")
            assertEquals(e.depth, a.depth, "call $i (${e.name}) depth")
            assertEquals(
                e.args.map { comparable(e.name, it) },
                a.args.map { comparable(a.name, it) },
                "call $i (${e.name}) args",
            )
            if (e.name in RETURNS_A_VALUE) {
                assertEquals(e.ret?.toInt(), a.ret?.toInt(), "call $i (${e.name}) result")
            }
        }
    }

    @Test fun `the title on page 1 with the pointer is the title fixture`() {
        val (host, _) = bootToTitle()
        val manifest = readManifest()
        val title = manifest.fixtures.find { it.name == "title" }
        assertNotNull(title, "title fixture missing from manifest")

        val frame = host.pointer.composite(host.screen.page1, 160, 99)
        assertEquals(title.frame.sha256, sha256(frame.pixels), "title frame sha256")
        assertEquals(title.palette.sha256, sha256(host.dac.rgb), "title palette sha256")
    }
}
