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
}
