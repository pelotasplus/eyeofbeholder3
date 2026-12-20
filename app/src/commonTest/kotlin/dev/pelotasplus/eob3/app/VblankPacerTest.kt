package dev.pelotasplus.eob3.app

import kotlin.test.Test
import kotlin.test.assertEquals

class VblankPacerTest {
    private fun framesToWait(pacer: VblankPacer, vblanks: Int, frameNanos: Long, start: Long): Pair<Int, Long> {
        var t = start
        var frames = 0
        if (pacer.owe(vblanks)) return frames to t
        do {
            t += frameNanos
            frames++
        } while (!pacer.frame(t))
        return frames to t
    }

    @Test fun `seventy vblanks last a second whatever the display rate`() {
        for (hz in listOf(60, 120, 144)) {
            val pacer = VblankPacer()
            pacer.frame(0L)
            val (_, end) = framesToWait(pacer, 70, 1_000_000_000L / hz, 0L)
            assertEquals(1.0, end / 1e9, 1.0 / hz)
        }
    }

    @Test fun `time a short wait overshoots is credited to the next`() {
        val pacer = VblankPacer()
        pacer.frame(0L)
        var t = 0L
        repeat(700) { t = framesToWait(pacer, 1, 1_000_000_000L / 60, t).second }
        assertEquals(10.0, t / 1e9, 0.05)
    }

    @Test fun `a stall counts only up to a limit`() {
        val pacer = VblankPacer()
        pacer.frame(0L)
        pacer.owe(70)
        pacer.frame(5_000_000_000L)
        val (frames, _) = framesToWait(pacer, 0, 1_000_000_000L / 60, 5_000_000_000L)
        assertEquals(true, frames > 1)
    }
}
