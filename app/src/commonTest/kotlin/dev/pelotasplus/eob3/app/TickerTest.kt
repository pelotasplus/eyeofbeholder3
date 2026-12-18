package dev.pelotasplus.eob3.app

import kotlin.test.Test
import kotlin.test.assertEquals

class TickerTest {
    @Test fun `ticks follow elapsed time - 120 frames a second give 60 ticks`() {
        val ticker = Ticker()
        var total = 0
        ticker.advance(0L)
        for (i in 1..120) {
            total += ticker.advance(i * 1_000_000_000L / 120L)
        }
        assertEquals(60, total)
    }

    @Test fun `ticker constants match the game clock`() {
        assertEquals(60L, Ticker.TICKS_PER_SECOND)
        assertEquals(1_000_000_000L, Ticker.ONE_SECOND_NANOS)
        assertEquals(4, Ticker.MAX_TICKS_PER_FRAME)
    }

    @Test fun `a repeated timestamp keeps the accumulated remainder`() {
        val ticker = Ticker()
        val ms = 1_000_000L
        assertEquals(0, ticker.advance(0L))
        assertEquals(0, ticker.advance(10 * ms))
        assertEquals(0, ticker.advance(10 * ms))
        assertEquals(1, ticker.advance(20 * ms))
    }

    @Test fun `fractional frame intervals accumulate and reset clears the remainder`() {
        val ticker = Ticker()
        val ms = 1_000_000L
        assertEquals(0, ticker.advance(0L))
        assertEquals(0, ticker.advance(10 * ms))
        assertEquals(1, ticker.advance(20 * ms))
        assertEquals(0, ticker.advance(25 * ms))
        assertEquals(1, ticker.advance(40 * ms))

        ticker.reset()
        assertEquals(0, ticker.advance(100 * ms))
        assertEquals(1, ticker.advance(120 * ms))
        assertEquals(0, ticker.advance(131 * ms))
    }

    @Test fun `exactly four ticks keeps the accumulated remainder`() {
        val ticker = Ticker()
        val ms = 1_000_000L
        assertEquals(0, ticker.advance(0L))
        assertEquals(4, ticker.advance(83 * ms))
        assertEquals(1, ticker.advance(85 * ms))
    }

    @Test fun `a backwards timestamp becomes the new baseline`() {
        val ticker = Ticker()
        val ms = 1_000_000L
        assertEquals(0, ticker.advance(0L))
        assertEquals(3, ticker.advance(50 * ms))
        assertEquals(0, ticker.advance(40 * ms))
        assertEquals(1, ticker.advance(60 * ms))
    }

    @Test fun `more than four ticks clamps to four and clears the remainder`() {
        val ticker = Ticker()
        val ms = 1_000_000L
        assertEquals(0, ticker.advance(0L))
        assertEquals(4, ticker.advance(84 * ms))
        assertEquals(0, ticker.advance(100 * ms))
    }

    @Test fun `a Long MAX gap clamps to four ticks`() {
        val ticker = Ticker()
        assertEquals(0, ticker.advance(0L))
        assertEquals(4, ticker.advance(Long.MAX_VALUE))
        assertEquals(0, ticker.advance(Long.MAX_VALUE))
    }

    @Test fun `large frame gaps clamp to MAX_TICKS_PER_FRAME and backwards timestamps yield zero`() {
        val ticker = Ticker()
        assertEquals(0, ticker.advance(1_000_000_000L))
        assertEquals(0, ticker.advance(1_000_000_000L))
        // 60-second sleep gap clamps to 4 ticks and clears remainder
        assertEquals(Ticker.MAX_TICKS_PER_FRAME, ticker.advance(61_000_000_000L))
        // Backwards clock yields 0
        assertEquals(0, ticker.advance(60_000_000_000L))
        // Reset establishes a new baseline
        ticker.reset()
        assertEquals(0, ticker.advance(100_000_000_000L))
        assertEquals(1, ticker.advance(100_000_000_000L + 17_000_000L))
    }
}
