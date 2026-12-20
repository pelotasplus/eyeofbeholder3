package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.gfx.Dac
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import dev.pelotasplus.eob3.engine.res.ResFormatException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit

class CinePlayerTest {
    private val screen = Bitmap8(4, 2)
    private val dac = Dac()
    private val waits = mutableListOf<Duration>()
    private val beat = CinePlayer.DEFAULT_BEAT
    private val music = mutableListOf<ByteArray>()

    /** Music whose frame callbacks fall at [ticks]; 12 ticks are 100 ms. */
    private fun beats(vararg ticks: Int) = Triple(ChunkType.FSEQ, 1, beatSequence(*ticks))

    private fun player(vararg chunks: Triple<ChunkType, Int, ByteArray>, skip: () -> Boolean = { false }) =
        CinePlayer(Gff(gffOf(*chunks)), screen, dac, wait = { waits += it }, music = { music += it }, skip = skip)

    private fun script(vararg ops: IntArray) = Triple(ChunkType.ACF, 1, acf(*ops, op(0x00)))

    private fun pixels() = screen.pixels.map { it.toInt() and 0xFF }

    private fun total() = waits.fold(Duration.ZERO, Duration::plus)

    @Test fun `each next frame shows the animation's next frame, then waits a beat`() = runTest {
        val seen = mutableListOf<List<Int>>()
        CinePlayer(
            Gff(gffOf(script(op(0x05), op(0x05)), Triple(ChunkType.BMA, 1, bitmapResource(4, 2, 7, 9)))),
            screen, dac, wait = { waits += it; seen += pixels() },
        ).play()
        assertEquals(listOf(beat, beat), waits)
        assertEquals(listOf(List(8) { 7 }, List(8) { 9 }), seen)
    }

    @Test fun `colours reach the DAC only when the palette is applied`() = runTest {
        val p = player(script(intArrayOf(6, 0x14, 21, 2, 15, 63), op(0x06, 1), op(0x15)))
        dac.set(2, 0, 0, 0)
        val before = dac.rgb.copyOf()
        val during = mutableListOf<ByteArray>()
        CinePlayer(p.gff, screen, dac, wait = { during += dac.rgb.copyOf() }).play()
        assertContentEquals(before, during.single())
        assertEquals(listOf(21, 63, 15), (6..8).map { dac.rgb[it].toInt() })
    }

    @Test fun `waits count the music's frame callbacks`() = runTest {
        player(script(op(0x64, 1), op(0x06, 2), op(0x08, 175, 1)), beats(12, 36, 48)).play()
        assertEquals(listOf(100.milliseconds, 200.milliseconds, 100.milliseconds), waits)
    }

    @Test fun `callbacks of other values are not beats`() = runTest {
        player(script(op(0x64, 1), op(0x06, 1)), Triple(ChunkType.FSEQ, 1, beatSequence(12, value = 3))).play()
        assertEquals(listOf(beat), waits)
    }

    @Test fun `past the music's last callback beats come at the default rate`() = runTest {
        player(script(op(0x64, 1), op(0x06, 3)), beats(12)).play()
        assertEquals(listOf(100.milliseconds, beat, beat), waits)
    }

    @Test fun `a step that overruns its beats does not push back the beats after it`() = runTest {
        dac.set(0, 10, 0, 0)
        player(script(op(0x64, 1), op(0x3F, 0, 0, 0, 0, 0, 1), op(0x05)), beats(12, 24, 36)).play()
        assertEquals(11, waits.size)
        assertEquals(200.0, total().toDouble(DurationUnit.MILLISECONDS), 0.001)
    }

    @Test fun `a placed picture reaches the screen only when presented`() = runTest {
        val p = player(
            script(op(0x28, 0, 3), op(0x2A, 0, 0, 0), op(0x06, 1), op(0x2B)),
            Triple(ChunkType.BMP, 3, bitmapResource(4, 2, 5)),
        )
        val during = mutableListOf<List<Int>>()
        CinePlayer(p.gff, screen, dac, wait = { during += pixels() }).play()
        assertEquals(listOf(List(8) { 0 }, List(8) { 5 }), during)
    }

    @Test fun `presenting takes time, so pictures presented back to back are each seen`() = runTest {
        player(
            script(op(0x28, 0, 3), op(0x28, 1, 4), op(0x2A, 0, 0, 0), op(0x2B), op(0x2A, 1, 0, 0), op(0x2B)),
            Triple(ChunkType.BMP, 3, bitmapResource(4, 2, 5)),
            Triple(ChunkType.BMP, 4, bitmapResource(4, 2, 6)),
        ).play()
        assertEquals(listOf(CinePlayer.PRESENT_TIME, CinePlayer.PRESENT_TIME), waits)
    }

    @Test fun `a picture placed off the origin is clipped to the screen`() = runTest {
        player(
            script(op(0x28, 0, 3), op(0x2A, 0, 2, 1), op(0x2B)),
            Triple(ChunkType.BMP, 3, bitmapResource(4, 2, 5)),
        ).play()
        assertEquals(listOf(0, 0, 0, 0, 0, 0, 5, 5), pixels())
    }

    @Test fun `a fade steps each channel one level a pass until it reaches the colour`() = runTest {
        dac.set(0, 3, 0, 1)
        val seen = mutableListOf<List<Int>>()
        CinePlayer(
            Gff(gffOf(script(op(0x3F, 0, 0, 0, 0, 0, 0)))), screen, dac,
            wait = { waits += it; seen += (0..2).map { i -> dac.rgb[i].toInt() } },
        ).play()
        assertEquals(listOf(listOf(2, 0, 0), listOf(1, 0, 0), listOf(0, 0, 0)), seen)
    }

    @Test fun `a fade spreads its passes over the time it is given`() = runTest {
        dac.set(0, 63, 0, 0)
        player(script(op(0x64, 1), op(0x3F, 0, 0, 0, 0, 0, 9)), beats(*IntArray(9) { 12 * (it + 1) })).play()
        assertEquals(63, waits.size)
        assertEquals(900.0, total().toDouble(DurationUnit.MILLISECONDS), 0.001)
    }

    @Test fun `a fade to a palette reaches the palette chunk`() = runTest {
        val pal = ByteArray(768).also { it[3] = 2; it[4] = 1 }
        player(script(op(0x40, 1, 0)), Triple(ChunkType.PAL, 1, pal)).play()
        assertContentEquals(pal, dac.rgb)
    }

    @Test fun `a dissolve ends with the back buffer on screen, over the time it is given`() = runTest {
        val seen = mutableListOf<Int>()
        CinePlayer(
            Gff(gffOf(script(op(0x28, 0, 3), op(0x2A, 0, 0, 0), op(0x3C, 2)), Triple(ChunkType.BMP, 3, bitmapResource(4, 2, 5)))),
            screen, dac, wait = { waits += it; seen += pixels().count { p -> p == 5 } },
        ).play()
        assertEquals(List(8) { 5 }, pixels())
        assertEquals((beat * 2).toDouble(DurationUnit.MILLISECONDS), total().toDouble(DurationUnit.MILLISECONDS), 0.001)
        assertTrue(seen.zipWithNext().all { (a, b) -> a <= b } && seen.first() < 8)
    }

    @Test fun `music plays the FM sequence of the number given`() = runTest {
        val fm = byteArrayOf(1, 2, 3)
        player(script(op(0x64, 1)), Triple(ChunkType.FSEQ, 1, fm)).play()
        assertContentEquals(fm, music.single())
    }

    @Test fun `scripts run in the order given`() = runTest {
        CinePlayer(
            Gff(
                gffOf(
                    Triple(ChunkType.ACF, 1, acf(op(0x05), op(0x00))),
                    Triple(ChunkType.ACF, 2, acf(op(0x05), op(0x00))),
                    Triple(ChunkType.BMA, 1, bitmapResource(4, 2, 7)),
                    Triple(ChunkType.BMA, 2, bitmapResource(4, 2, 9)),
                ),
            ),
            screen, dac, wait = { music += pixels().map(Int::toByte).toByteArray() },
        ).play(scripts = listOf(2, 1))
        assertEquals(listOf(9, 7), music.map { it[0].toInt() })
    }

    @Test fun `scripts run in the order of their numbers, each with its own animation`() = runTest {
        CinePlayer(
            Gff(
                gffOf(
                    Triple(ChunkType.ACF, 2, acf(op(0x05), op(0x00))),
                    Triple(ChunkType.ACF, 1, acf(op(0x05), op(0x06, 1), op(0x00))),
                    Triple(ChunkType.BMA, 1, bitmapResource(4, 2, 7)),
                    Triple(ChunkType.BMA, 2, bitmapResource(4, 2, 9)),
                ),
            ),
            screen, dac, wait = { waits += it; music += pixels().map(Int::toByte).toByteArray() },
        ).play()
        assertEquals(listOf(7, 7, 9), music.map { it[0].toInt() })
    }

    @Test fun `the music keeps time across scripts`() = runTest {
        player(
            Triple(ChunkType.ACF, 1, acf(op(0x64, 1), op(0x06, 1), op(0x00))),
            Triple(ChunkType.ACF, 2, acf(op(0x06, 1), op(0x00))),
            beats(12, 36),
        ).play()
        assertEquals(listOf(100.milliseconds, 200.milliseconds), waits)
    }

    @Test fun `a picture without frames is malformed data`() = runTest {
        assertFailsWith<ResFormatException> {
            player(script(op(0x28, 0, 3)), Triple(ChunkType.BMP, 3, bitmapResource(4, 2))).play()
        }
    }

    @Test fun `a skip ends the cinematic at the next wait`() = runTest {
        var asked = 0
        player(script(op(0x06, 1), op(0x06, 1), op(0x06, 1)), skip = { ++asked >= 2 }).play()
        assertEquals(1, waits.size)
    }
}
