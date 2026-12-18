package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.io.File
import java.nio.file.Files

class TraceTest {
    private val trace by lazy { loadTrace() }

    @Test fun `the trace covers at least the boot object's 17 calls`() {
        assertTrue(trace.size >= 17, "${trace.size} calls")
    }

    @Test fun `boot first looks for the marker it leaves in the BIOS area`() {
        val first = trace.first()
        assertEquals("peekmem", first.name)
        assertEquals(listOf(BIOS_MARKER), first.args)
    }

    @Test fun `the program builds the title inside its creation and the call returns its index`() {
        val create = trace.single { it.name == "create_program" }
        val inside = trace.dropWhile { it !== create }.drop(1).takeWhile { it.depth > create.depth }
        val owners = inside.filter { it.name in setOf("assign_subwindow", "notify") }.map { it.args.first() }
        assertTrue(owners.isNotEmpty())
        assertEquals(setOf(create.ret), owners.toSet())
    }

    @Test fun `the created program polls for events, entered by a message rather than a native`() {
        val create = trace.single { it.name == "create_program" }
        val last = trace.last()
        assertEquals("dispatch_event", last.name)
        assertEquals(create.depth, last.depth)
        assertNull(last.ret)
        assertFalse(last.unwound)
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val objects = census(res!!)
        assertFalse("dispatch_event" in objects.single { it.name == "start" }.calls)
        assertTrue("dispatch_event" in objects.single { it.codeId.toLong() == create.args[1] }.calls)
    }

    @Test fun `launching the intro tears the boot object down from inside and never returns`() {
        val launch = trace.single { it.name == "launch" }
        assertTrue(launch.unwound)
        assertNull(launch.ret)
        val inside = trace.dropWhile { it !== launch }.drop(1).takeWhile { it.depth > launch.depth }
        assertTrue(inside.map { it.name }.containsAll(listOf("hide_mouse", "shutdown_graphics")), inside.toString())
    }

    @Test fun `loadTrace ignores unknown fields and defaults optional entry fields`() {
        val dir = Files.createTempDirectory("eob3-trace").toFile()
        try {
            val file = File(dir, "trace.json")
            file.writeText(
                """{"source":"reference","extra":1,"stopsAt":{"site":"x","cycle":2},"calls":[""" +
                    """{"call":1,"name":"peekmem","cycle":3,"depth":0,"args":[4],"extra":2}]}""",
            )
            val entries = loadTrace(file)
            assertEquals(1, entries.size)
            assertEquals("peekmem", entries.single().name)
            assertEquals(null, entries.single().ret)
            assertEquals(false, entries.single().unwound)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `no-op dispatch_event calls are filtered out and dispatching calls are kept`() {
        val entries = listOf(
            TraceEntry(call = 1, name = "dispatch_event", cycle = 0, depth = 0, args = emptyList()),
            TraceEntry(call = 2, name = "dispatch_event", cycle = 0, depth = 0, args = emptyList()),
            TraceEntry(call = 3, name = "notify", cycle = 0, depth = 1, args = emptyList()),
            TraceEntry(call = 4, name = "dispatch_event", cycle = 0, depth = 0, args = emptyList()),
            TraceEntry(call = 5, name = "print", cycle = 0, depth = 0, args = emptyList()),
        )
        assertEquals(listOf("dispatch_event", "notify", "print"), entries.filterNoOpDispatches().map { it.name })
    }

    @Test fun `every call is one the scripts import, named as the table numbers it`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val imported = census(res!!).flatMap { it.calls }.toSet()
        val table = nativeTable(res)
        for (e in trace) {
            assertTrue(e.name in imported, e.name)
            assertEquals(table[e.call], e.name)
        }
    }

    @Test fun `every boot call but the final destroy is reached before the title`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val boot = census(res!!).single { it.name == "start" }.calls.toSet()
        assertEquals(boot - "destroy_object", boot.intersect(trace.map { it.name }.toSet()))
    }

    private companion object {
        const val BIOS_MARKER = 0x4F0L
    }
}
