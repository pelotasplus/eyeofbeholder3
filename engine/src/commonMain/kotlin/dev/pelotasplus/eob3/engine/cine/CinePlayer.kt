package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.decodeFrames
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Plays a cinematic: each `ACF ` script in turn, drawing its `BMA ` animation of the same number and
 * the `BMP ` pictures it loads. Pictures are composed in a back buffer and shown when presented.
 *
 * Time is kept in beats, the frame callbacks of the music ([beatsOf]); without music, or past its
 * last callback, a beat comes every [DEFAULT_BEAT]. Beats are on a fixed schedule from the music's
 * start, so a step that overruns leaves the beats after it where they were.
 */
class CinePlayer(
    val gff: Gff,
    private val screen: Bitmap8,
    private val dac: Dac,
    private val wait: suspend (Duration) -> Unit,
    private val music: (ByteArray) -> Unit = {},
    private val skip: () -> Boolean = { false },
    private val random: Random = Random(0),
) {
    private val back = Bitmap8(screen.width, screen.height)
    private val pending = dac.rgb.copyOf()
    private val slots = mutableMapOf<Int, Frame>()
    private var beats = emptyList<Duration>()
    private var now = Duration.ZERO
    private var seen = 0

    suspend fun play(scripts: List<Int> = gff.ids(ChunkType.ACF).sorted()) {
        try {
            for (id in scripts) if (gff.chunk(ChunkType.ACF, id) != null) run(id)
        } catch (_: Skipped) {
        }
    }

    private suspend fun run(id: Int) {
        val animation = gff.chunk(ChunkType.BMA, id)?.let(::Animation)
        var frame = 0
        for (op in decodeAcf(gff.chunk(ChunkType.ACF, id)!!)) {
            when (op) {
                AcfOp.End -> return
                AcfOp.NextFrame -> {
                    if (animation != null && frame < animation.size) animation.draw(frame++, back)
                    present()
                    waitBeats(1)
                }
                is AcfOp.SetColour -> if (op.index in 0 until Dac.COLOURS) {
                    pending[op.index * 3] = (op.r and 63).toByte()
                    pending[op.index * 3 + 1] = (op.g and 63).toByte()
                    pending[op.index * 3 + 2] = (op.b and 63).toByte()
                }
                AcfOp.ApplyPalette -> for (i in 0 until Dac.COLOURS) {
                    dac.set(i, pending[i * 3].toInt(), pending[i * 3 + 1].toInt(), pending[i * 3 + 2].toInt())
                }
                is AcfOp.PlayMusic -> (gff.chunk(ChunkType.FSEQ, op.sequence) ?: gff.chunk(ChunkType.LSEQ, op.sequence))
                    ?.let(::startMusic)
                is AcfOp.Wait -> waitBeats(op.units)
                is AcfOp.DriverCall -> waitBeats(op.thenWait)
                is AcfOp.LoadPicture -> gff.chunk(ChunkType.BMP, op.picture)?.let {
                    slots[op.slot] = decodeFrames(it).firstOrNull() ?: throw ResFormatException("picture ${op.picture} has no frames")
                }
                is AcfOp.Place -> slots[op.slot]?.let { place(it, op.x, op.y) }
                is AcfOp.Free -> slots.remove(op.slot)
                AcfOp.Present -> {
                    present()
                    checkedWait(PRESENT_TIME)
                }
                is AcfOp.Dissolve -> dissolve(op.units)
                is AcfOp.FadeTo -> fade(op.units) { i, c ->
                    if (i in op.first..op.last) listOf(op.r, op.g, op.b)[c] else dac.rgb[i * 3 + c].toInt()
                }
                is AcfOp.FadeToPalette -> {
                    val target = gff.chunk(ChunkType.PAL, op.palette) ?: continue
                    fade(op.units) { i, c -> target.getOrElse(i * 3 + c) { 0 }.toInt() and 63 }
                }
                is AcfOp.Segment, is AcfOp.Other -> Unit
            }
        }
    }

    private fun place(picture: Frame, x0: Int, y0: Int) {
        for (y in 0 until picture.height) {
            val sy = y0 + y
            if (sy !in 0 until back.height) continue
            for (x in 0 until picture.width) {
                val sx = x0 + x
                val i = y * picture.width + x
                if (sx in 0 until back.width && picture.present[i]) back[sx, sy] = picture.pixels[i].toInt() and 0xFF
            }
        }
    }

    private fun present() {
        for (i in back.pixels.indices) copy(i)
    }

    private fun copy(i: Int) {
        val x = i % back.width
        val y = i / back.width
        if (screen[x, y] != back[x, y]) screen[x, y] = back[x, y]
    }

    private suspend fun dissolve(units: Int) {
        val order = back.pixels.indices.shuffled(random)
        val end = beatAt(seen + units)
        val steps = maxOf(1, ((end - now) / STEP).toInt())
        val perStep = (end - now) / steps
        var done = 0
        for (step in 1..steps) {
            val upTo = order.size * step / steps
            while (done < upTo) copy(order[done++])
            if (perStep.isPositive()) checkedWait(perStep)
        }
        seen += units
    }

    /** Steps the DAC one level per channel a pass toward [target], spreading the passes over [units]. */
    private suspend fun fade(units: Int, target: (colour: Int, channel: Int) -> Int) {
        val end = beatAt(seen + units)
        val perPass = maxOf(STEP, (end - now) / MAX_PASSES)
        while (true) {
            var moved = false
            for (i in 0 until Dac.COLOURS) {
                val now = IntArray(3) { dac.rgb[i * 3 + it].toInt() }
                val next = IntArray(3) { c -> now[c] + (target(i, c) - now[c]).coerceIn(-1, 1) }
                if (!next.contentEquals(now)) {
                    dac.set(i, next[0], next[1], next[2])
                    moved = true
                }
            }
            if (!moved) break
            checkedWait(perPass)
        }
        if (end - now >= STEP) checkedWait(end - now)
        seen += units
        dac.rgb.copyInto(pending)
    }

    private fun startMusic(sequence: ByteArray) {
        music(sequence)
        beats = beatsOf(sequence)
        now = Duration.ZERO
        seen = 0
    }

    /** Waits for [count] new beats; beats already past count as one. */
    private suspend fun waitBeats(count: Int) {
        repeat(count) {
            if (beatsBy(now) <= seen) {
                val next = beatAt(seen + 1)
                if (next > now) checkedWait(next - now)
            }
            seen = beatsBy(now)
        }
    }

    /** When beat [n], counted from 1, comes. */
    private fun beatAt(n: Int): Duration = when {
        n <= 0 -> Duration.ZERO
        n <= beats.size -> beats[n - 1]
        else -> (beats.lastOrNull() ?: Duration.ZERO) + DEFAULT_BEAT * (n - beats.size)
    }

    /** How many beats have come by [time]. */
    private fun beatsBy(time: Duration): Int {
        val inMusic = beats.count { it <= time }
        if (inMusic < beats.size) return inMusic
        val last = beats.lastOrNull() ?: Duration.ZERO
        return beats.size + ((time - last) / DEFAULT_BEAT).toInt().coerceAtLeast(0)
    }

    private suspend fun checkedWait(time: Duration) {
        if (skip()) throw Skipped()
        wait(time)
        now += time
    }

    private class Skipped : Exception()

    companion object {
        /** About the beat of the four cinematics' music. */
        val DEFAULT_BEAT = 150.milliseconds

        /** How long composing and showing a screen takes; scripts flash pictures by presenting back to back. */
        val PRESENT_TIME = 150.milliseconds

        /** How often a fade or a dissolve redraws: a VGA frame. */
        val STEP = (1000.0 / 70).milliseconds
        private const val MAX_PASSES = 63
    }
}
