package dev.pelotasplus.eob3.app

class Ticker {
    private var lastNanos: Long? = null
    private var accumulated = 0L

    fun advance(frameTimeNanos: Long): Int {
        val prev = lastNanos
        lastNanos = frameTimeNanos
        if (prev == null) return 0
        val delta = (frameTimeNanos - prev).coerceIn(0L, ONE_SECOND_NANOS)
        accumulated += delta * TICKS_PER_SECOND
        val raw = (accumulated / ONE_SECOND_NANOS).toInt()
        if (raw == 0) return 0
        return if (raw > MAX_TICKS_PER_FRAME) {
            accumulated = 0L
            MAX_TICKS_PER_FRAME
        } else {
            accumulated -= raw * ONE_SECOND_NANOS
            raw
        }
    }

    fun reset() {
        lastNanos = null
        accumulated = 0L
    }

    companion object {
        const val TICKS_PER_SECOND = 60L
        const val ONE_SECOND_NANOS = 1_000_000_000L
        const val MAX_TICKS_PER_FRAME = 4
    }
}
