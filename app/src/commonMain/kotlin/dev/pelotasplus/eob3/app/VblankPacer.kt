package dev.pelotasplus.eob3.app

/**
 * Turns the game's vblank waits into wall time at the VGA's 70 Hz, so a 60, 120 or 144 Hz display
 * runs the game at the same speed. A wait that overshoots credits the next one.
 */
class VblankPacer {
    private var lastNanos: Long? = null
    private var owedNanos = 0L

    /** Adds [vblanks] to the time owed; true when earlier overshoot already covers it. */
    fun owe(vblanks: Int): Boolean {
        owedNanos += vblanks * ONE_SECOND_NANOS / VBLANKS_PER_SECOND
        return owedNanos <= 0
    }

    /** Counts a display frame drawn at [frameNanos]; true once the waits owed have passed. */
    fun frame(frameNanos: Long): Boolean {
        val prev = lastNanos
        lastNanos = frameNanos
        if (prev != null) owedNanos -= (frameNanos - prev).coerceIn(0L, MAX_GAP_NANOS)
        return owedNanos <= 0
    }

    companion object {
        const val VBLANKS_PER_SECOND = 70L
        private const val ONE_SECOND_NANOS = 1_000_000_000L
        private const val MAX_GAP_NANOS = 100_000_000L
    }
}
