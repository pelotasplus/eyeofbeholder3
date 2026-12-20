package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.cine.ChunkType
import dev.pelotasplus.eob3.engine.cine.acf
import dev.pelotasplus.eob3.engine.cine.bitmapResource
import dev.pelotasplus.eob3.engine.cine.gffOf
import dev.pelotasplus.eob3.engine.cine.op
import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.res.dictionary
import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SessionTest {
    private suspend fun Job.stop() {
        cancel()
        withTimeout(5_000) { join() }
    }

    private fun pointerShape(): ByteArray {
        val frame = Le()
            .u16(1).u16(1)
            .u8(0).u16(0 or 0x8000).u8(1).u8(2).u8(0).u8(7)
            .u8(0xFF)
            .toByteArray()
        val total = 10 + frame.size
        return Le().u32(total.toLong()).u16(1).u32(10L).bytes(frame).toByteArray()
    }

    private fun palette256(): ByteArray {
        val header = 26
        val le = Le().u16(256).u16(header)
        repeat(11) { f -> le.u16(header + 256 * 3 + f * 256) }
        repeat(256) { i -> le.u8(i and 63).u8(i and 63).u8(i and 63) }
        repeat(11) { repeat(256) { i -> le.u8(i) } }
        return le.toByteArray()
    }

    private fun simpleQuitGame(): ResFile {
        val start = Asm().run {
            val create = handler(2)
            shtc(0)
            end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), body = build())
        }
        return syntheticGame(listOf(start))
    }

    private fun waitAndCallUnknownGame(eventType: Int = 17): ResFile {
        // start registers KEYDOWN/CLICK -> M:5, then loops dispatch_event() until M:5 calls load_level()
        val start = Asm().run {
            val create = handler(2)
            // init_interface()
            op(RCRS).u16(0).op(CALL).u8(0)
            // notify(2000, 5, eventType, -1)
            op(RCRS).u16(1).push().intc(2000).push().shtc(5).push().shtc(eventType).push().op(LNGC).u32(-1).op(CALL).u8(4)
            // loop: dispatch_event(); jmp loop
            val loop = here
            op(RCRS).u16(2).op(CALL).u8(0)
            op(BRA).u16(loop)
            end()
            val onKey = handler(2)
            op(RCRS).u16(3).op(CALL).u8(0)
            end()
            ObjectSpec(
                10,
                "start",
                exports = listOf("M:0" to "$create", "M:5" to "$onKey"),
                imports = listOf(
                    "C:init_interface" to "0",
                    "C:notify" to "1",
                    "C:dispatch_event" to "2",
                    "C:load_level" to "3",
                ),
                body = build(),
            )
        }
        return syntheticGame(listOf(start), listOf("init_interface", "notify", "dispatch_event", "load_level"))
    }

    /** `start` launches `cine.exe 4 1` on its first run and ends on its second. */
    private fun launchesFinale(): ResFile {
        val start = Asm().run {
            val second = label()
            val strings = List(4) { label() }
            val create = handler(2)
            op(RCRS).u16(0).push().intc(0x4F0).op(CALL).u8(1)
            op(BRT).target(second)
            op(RCRS).u16(4).push().intc(0x4F0).push().lngc(1).op(CALL).u8(2)
            op(RCRS).u16(8)
            strings.forEach { push().op(LECA).target(it) }
            op(CALL).u8(4).end()
            mark(second)
            end()
            listOf("cine.exe", "cine.exe", "4", "1").zip(strings).forEach { (text, at) -> mark(at); text.forEach { u8(it.code) }; u8(0) }
            ObjectSpec(
                10, "start", exports = listOf("M:0" to "$create"),
                imports = listOf("C:peekmem" to "0", "C:pokemem" to "4", "C:launch" to "8"),
                body = build(),
            )
        }
        return syntheticGame(listOf(start), listOf("peekmem", "pokemem", "launch"))
    }

    private fun picture(colour: Int) = gffOf(
        Triple(ChunkType.ACF, 1, acf(op(0x28, 0, 1), op(0x2A, 0, 0, 0), op(0x2B), op(0x06, 1), op(0x06, 1000), op(0x00))),
        Triple(ChunkType.BMP, 1, bitmapResource(320, 1, colour)),
    )

    @Test fun `a launched cinematic plays before the game starts again`() = runTest {
        val asked = mutableListOf<String>()
        val session = Session(launchesFinale(), Clock {}, pause = { yield() }, cinematics = { asked += it; picture(9) })
        assertEquals(SessionEnd.Quit, session.run())
        assertEquals(listOf("FINALE.GFF"), asked)
        assertEquals(9, session.frame()[0, 0])
    }

    @Test fun `a key skips the cinematic`() = runTest {
        val waited = mutableListOf<Int>()
        lateinit var session: Session
        session = Session(
            launchesFinale(),
            Clock { n -> waited += n; if (waited.size == 20) session.key(0x011B) },
            pause = { yield() },
            cinematics = { picture(9) },
        )
        session.run()
        assertEquals(20, waited.sum())
    }

    @Test fun `a click skips the cinematic`() = runTest {
        var waited = 0
        lateinit var session: Session
        session = Session(
            launchesFinale(),
            Clock { waited += it; session.button(left = true, right = false) },
            pause = { yield() },
            cinematics = { picture(9) },
        )
        session.run()
        assertEquals(1, waited)
    }

    @Test fun `a launch whose cinematic is missing starts the game again`() = runTest {
        assertEquals(SessionEnd.Quit, Session(launchesFinale(), Clock {}, pause = { yield() }, cinematics = { null }).run())
    }

    @Test fun `a game that ends normally is Quit`() = runTest {
        val session = Session(simpleQuitGame(), Clock {}, pause = { yield() })
        assertEquals(SessionEnd.Quit, session.run())
    }

    @Test fun `a VM fault in a script ends the session as Faulted`() = runTest {
        val broken = Asm().run {
            val create = handler(2)
            // set_palette(0, 99) with a missing resource
            op(RCRS).u16(0).push().shtc(0).push().shtc(99).op(CALL).u8(2)
            end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), imports = listOf("C:set_palette" to "0"), body = build())
        }
        val session = Session(syntheticGame(listOf(broken), listOf("set_palette")), Clock {}, pause = { yield() })
        val ended = assertIs<SessionEnd.Faulted>(session.run())
        assertEquals("res 99 does not exist", ended.fault.message)
    }

    @Test fun `a malformed name table ends the session as Faulted and stops audio`() = runTest {
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stops++ }
        }
        val noNames = ResFile(SyntheticRes.build(mapOf(10 to ByteArray(14))))
        val ended = assertIs<SessionEnd.Faulted>(
            Session(noNames, Clock {}, pause = { yield() }, soundSink = sink).run(),
        )
        assertEquals("EYE.RES: has no name table (resource 0)", ended.fault.message)
        val cause = assertIs<ResFormatException>(ended.fault.cause)
        assertEquals("EYE.RES: has no name table (resource 0)", cause.message)
        assertEquals(1, stops)
    }

    @Test fun `a malformed program resource ends the session as Faulted`() = runTest {
        val bad = ResFile(SyntheticRes.build(mapOf(
            ResFile.ROED to dictionary(listOf("start" to "10")),
            10 to ByteArray(13),
        )))
        val ended = assertIs<SessionEnd.Faulted>(Session(bad, Clock {}, pause = { yield() }).run())
        assertEquals("program 10: needs 4 bytes at 10, has 13", ended.fault.message)
        val cause = assertIs<ResFormatException>(ended.fault.cause)
        assertEquals("program 10: needs 4 bytes at 10, has 13", cause.message)
    }

    @Test fun `input wakes the parked session and a menu handler reaching an unknown native ends Stopped with its name`() = runTest {
        val session = Session(waitAndCallUnknownGame(), Clock {}, pause = { yield() })
        val result = async { session.run() }
        repeat(5) { yield() }

        session.key(0x1E61)
        val end = withTimeout(5_000) { result.await() }
        val stopped = assertIs<SessionEnd.Stopped>(end)
        assertEquals("load_level", stopped.reason.name)
    }

    @Test fun `button input wakes the parked session and runs its click handler`() = runTest {
        val session = Session(waitAndCallUnknownGame(eventType = 9), Clock {}, pause = { yield() })
        val result = async { session.run() }
        repeat(5) { yield() }

        session.button(left = true, right = false)
        val stopped = withTimeout(5_000) { assertIs<SessionEnd.Stopped>(result.await()) }
        assertEquals("load_level", stopped.reason.name)
    }

    @Test fun `move input wakes the parked session and runs its move handler`() = runTest {
        val session = Session(waitAndCallUnknownGame(eventType = EventType.MOUSEMOVE.value), Clock {}, pause = { yield() })
        val result = async { session.run() }
        repeat(5) { yield() }

        session.move(10, 20)
        val stopped = withTimeout(5_000) { assertIs<SessionEnd.Stopped>(result.await()) }
        assertEquals("load_level", stopped.reason.name)
    }

    @Test fun `timer ticks wake the parked session and run a timer handler`() = runTest {
        val start = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // init_interface()
            // notify(2000, 5, TIMER=1, -1)
            op(RCRS).u16(1).push().intc(2000).push().shtc(5).push().shtc(1).push().op(LNGC).u32(-1).op(CALL).u8(4)
            val loop = here
            op(RCRS).u16(2).op(CALL).u8(0) // dispatch_event()
            op(BRA).u16(loop)
            end()
            val onTimer = handler(2)
            op(RCRS).u16(3).push().shtc(0).push().shtc(7).op(CALL).u8(2) // wipe_window(0, 7)
            end()
            ObjectSpec(
                10,
                "start",
                exports = listOf("M:0" to "$create", "M:5" to "$onTimer"),
                imports = listOf(
                    "C:init_interface" to "0",
                    "C:notify" to "1",
                    "C:dispatch_event" to "2",
                    "C:wipe_window" to "3",
                ),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(start), listOf("init_interface", "notify", "dispatch_event", "wipe_window"))
        val session = Session(res, Clock {}, pause = { yield() })
        val job = async { session.run() }
        repeat(10) { yield() }
        assertEquals(0, session.frame()[0, 0])

        session.tick()
        session.tick()
        repeat(20) { yield() }
        assertEquals(7, session.frame()[0, 0])

        job.stop()
    }

    @Test fun `cancelling the job while parked or mid-script ends without a fault`() = runTest {
        val session = Session(waitAndCallUnknownGame(), Clock {}, pause = { yield() })
        val job = async { session.run() }
        repeat(5) { yield() }
        job.stop()
        assertTrue(job.isCancelled)
    }

    @Test fun `cancelling a running session stops its sound`() = runTest {
        val spin = Asm().run {
            val create = handler(2)
            val loop = here
            op(BRA).u16(loop)
            end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), body = build())
        }
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stops++ }
        }
        var paused = false
        val session = Session(
            syntheticGame(listOf(spin)),
            Clock {},
            pause = { paused = true; yield() },
            soundSink = sink,
        )
        val job = async { session.run() }
        while (!paused) yield()
        job.stop()
        assertEquals(1, stops)
    }

    @Test fun `cancelling the job while a script spins ends without a fault`() = runTest {
        val spin = Asm().run {
            val create = handler(2)
            val loop = here
            op(BRA).u16(loop)
            end()
            ObjectSpec(10, "start", exports = listOf("M:0" to "$create"), body = build())
        }
        var pauses = 0
        val session = Session(syntheticGame(listOf(spin)), Clock {}, pause = { pauses++; yield() })
        val job = async { session.run() }
        repeat(5) { yield() }
        assertTrue(pauses > 0)
        val first = pauses
        repeat(5) { yield() }
        assertTrue(pauses > first)
        job.stop()
        assertTrue(job.isCancelled)
    }

    @Test fun `frameVersion moves when page 1 is refreshed, the DAC changes, or the visible pointer moves`() = runTest {
        val start = Asm().run {
            val create = handler(2)
            // init_graphics()
            op(RCRS).u16(0).op(CALL).u8(0)
            // init_interface()
            op(RCRS).u16(1).op(CALL).u8(0)
            // set_palette(0, 52)
            op(RCRS).u16(2).push().shtc(0).push().shtc(52).op(CALL).u8(2)
            // wipe_window(1, 3)
            op(RCRS).u16(3).push().shtc(1).push().shtc(3).op(CALL).u8(2)
            // refresh_window(1, 0)
            op(RCRS).u16(4).push().shtc(1).push().shtc(0).op(CALL).u8(2)
            // set_mouse_pointer(54, 0, 0, 0, 0, 0, 0)
            op(RCRS).u16(5).push().shtc(54).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(7)
            // show_mouse()
            op(RCRS).u16(6).op(CALL).u8(0)
            // park
            val loop = here
            op(RCRS).u16(7).op(CALL).u8(0)
            op(BRA).u16(loop)
            end()
            ObjectSpec(
                10,
                "start",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:init_graphics" to "0",
                    "C:init_interface" to "1",
                    "C:set_palette" to "2",
                    "C:wipe_window" to "3",
                    "C:refresh_window" to "4",
                    "C:set_mouse_pointer" to "5",
                    "C:show_mouse" to "6",
                    "C:dispatch_event" to "7",
                ),
                body = build(),
            )
        }
        val res = syntheticGame(
            listOf(start),
            listOf("init_graphics", "init_interface", "set_palette", "wipe_window", "refresh_window", "set_mouse_pointer", "show_mouse", "dispatch_event"),
            extra = mapOf(52 to palette256(), 54 to pointerShape()),
        )
        val session = Session(res, Clock {}, pause = { yield() })
        val v0 = session.frameVersion.value
        val job = async { session.run() }
        repeat(5) { yield() }

        val v1 = session.frameVersion.value
        assertTrue(v1 > v0, "expected frameVersion to advance after refresh/DAC/pointer")
        assertEquals(3, session.frame()[0, 0])
        val palette = session.palette()
        assertEquals(256, palette.size)
        assertEquals(0xFF000000.toInt(), palette[0])
        assertEquals(0xFF1C1C1C.toInt(), palette[7])
        assertEquals(0xFF555555.toInt(), palette[21])
        assertEquals(0xFF000000.toInt(), palette[64])
        assertEquals(0xFFFFFFFF.toInt(), palette[255])

        session.move(10, 10)
        val v2 = session.frameVersion.value
        assertTrue(v2 > v1, "expected frameVersion to advance when visible pointer moves")
        assertEquals(7, session.frame()[10, 10])

        session.move(10, 10)
        repeat(5) { yield() }
        assertEquals(v2, session.frameVersion.value)

        job.stop()
    }

    @Test fun `moving a locked pointer renders and bumps frameVersion on unlock`() = runTest {
        val start = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // init_interface
            op(RCRS).u16(1).push().shtc(54).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(7)
            op(RCRS).u16(2).op(CALL).u8(0) // show_mouse
            op(RCRS).u16(3).op(CALL).u8(0) // lock_mouse
            op(RCRS).u16(4).push().intc(2000).push().shtc(5).push().shtc(17).push().op(LNGC).u32(-1).op(CALL).u8(4) // notify KEYDOWN
            val loop = here
            op(RCRS).u16(5).op(CALL).u8(0) // dispatch_event
            op(BRA).u16(loop)
            end()
            val unlock = handler(2)
            op(RCRS).u16(6).op(CALL).u8(0) // unlock_mouse
            end()
            ObjectSpec(
                10,
                "start",
                exports = listOf("M:0" to "$create", "M:5" to "$unlock"),
                imports = listOf(
                    "C:init_interface" to "0",
                    "C:set_mouse_pointer" to "1",
                    "C:show_mouse" to "2",
                    "C:lock_mouse" to "3",
                    "C:notify" to "4",
                    "C:dispatch_event" to "5",
                    "C:unlock_mouse" to "6",
                ),
                body = build(),
            )
        }
        val res = syntheticGame(
            listOf(start),
            listOf("init_interface", "set_mouse_pointer", "show_mouse", "lock_mouse", "notify", "dispatch_event", "unlock_mouse"),
            extra = mapOf(54 to pointerShape()),
        )
        val session = Session(res, Clock {}, pause = { yield() })
        val job = async { session.run() }
        repeat(5) { yield() }
        val lockedVersion = session.frameVersion.value
        session.move(10, 10)
        repeat(5) { yield() }
        assertEquals(lockedVersion, session.frameVersion.value)
        assertEquals(0, session.frame()[10, 10])

        session.key(0x1C0D)
        repeat(5) { yield() }
        assertTrue(session.frameVersion.value > lockedVersion)
        assertEquals(7, session.frame()[10, 10])
        job.stop()
    }

    @Test fun `frame returns an independent copy`() = runTest {
        val session = Session(simpleQuitGame(), Clock {}, pause = { yield() })
        val frame = session.frame()
        val before = frame[0, 0]
        frame[0, 0] = before + 1
        assertEquals(before, session.frame()[0, 0])
    }

    @Test fun `stopAudio asks the sound sink to stop every time`() {
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stops++ }
        }
        val session = Session(simpleQuitGame(), Clock {}, pause = { yield() }, soundSink = sink)
        session.stopAudio()
        assertEquals(1, stops)
        session.stopAudio()
        assertEquals(2, stops)
    }

    @Test fun `moving a hidden pointer does not bump frameVersion`() = runTest {
        val start = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // init_interface
            op(RCRS).u16(1).push().shtc(54).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(7)
            val loop = here
            op(RCRS).u16(2).op(CALL).u8(0)
            op(BRA).u16(loop)
            end()
            ObjectSpec(
                10,
                "start",
                exports = listOf("M:0" to "$create"),
                imports = listOf("C:init_interface" to "0", "C:set_mouse_pointer" to "1", "C:dispatch_event" to "2"),
                body = build(),
            )
        }
        val res = syntheticGame(
            listOf(start),
            listOf("init_interface", "set_mouse_pointer", "dispatch_event"),
            extra = mapOf(54 to pointerShape()),
        )
        val session = Session(res, Clock {}, pause = { yield() })
        val v0 = session.frameVersion.value
        val job = async { session.run() }
        repeat(5) { yield() }
        val v1 = session.frameVersion.value
        assertTrue(v1 > v0)
        session.move(10, 10)
        repeat(5) { yield() }
        assertEquals(v1, session.frameVersion.value)
        assertEquals(0, session.frame()[10, 10])
        job.stop()
    }

    @Test fun `session stops audio on exit, cancellation, and mute`() = runTest {
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stops++ }
        }
        val session = Session(simpleQuitGame(), Clock {}, pause = { yield() }, soundSink = sink)
        session.setMuted(true)
        assertTrue(session.muted)
        assertEquals(1, stops)

        session.setMuted(false)
        assertEquals(false, session.muted)
        assertEquals(1, stops)

        assertEquals(SessionEnd.Quit, session.run())
        assertEquals(2, stops)
    }
}
