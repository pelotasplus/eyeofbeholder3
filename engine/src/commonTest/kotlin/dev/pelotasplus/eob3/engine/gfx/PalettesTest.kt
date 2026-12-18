package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Palette
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PalettesTest {
    private val dac = Dac()
    private val fades = FadeTables()

    private fun palette(count: Int, colour: (Int) -> Int = { 0 }, fade: (Int, Int) -> Int = { _, j -> j }) =
        Palette(List(count, colour), List(11) { level -> ByteArray(count) { j -> fade(level, j).toByte() } })

    private fun rgb(index: Int) = dac.rgb.slice(index * 3..index * 3 + 2).map { it.toInt() }

    @Test fun `set_palette region 0 writes 256 DAC entries and 11 fade tables`() {
        dac.setPalette(0, palette(256, { i -> ((i % 64) shl 16) or (((i / 4) % 64) shl 8) or (63 - i % 64) }, { l, j -> (j + l) and 0xFF }), fades)
        for (i in 0 until 256) assertEquals(listOf(i % 64, (i / 4) % 64, 63 - i % 64), rgb(i), "colour $i")
        for (l in 0..10) assertContentEquals(ByteArray(256) { j -> (j + l).toByte() }, fades[0][l], "level $l")
        assertNull(fades[0][11])
    }

    @Test fun `set_palette region 1 writes from 0xB0`() {
        dac.set(0xAF, 1, 1, 1)
        dac.set(0xC0, 2, 2, 2)
        dac.setPalette(1, palette(16, { 0x3F0000 or it }, { l, j -> (j + l) % 16 }), fades)
        for (j in 0 until 16) assertEquals(listOf(63, 0, j), rgb(0xB0 + j))
        assertEquals(listOf(1, 1, 1), rgb(0xAF))
        assertEquals(listOf(2, 2, 2), rgb(0xC0))
        assertContentEquals(ByteArray(16) { j -> (0xB0 + (j + 4) % 16).toByte() }, fades[1][4])
    }

    @Test fun `the lookaside maps the region's colours through the table and passes the rest unchanged`() {
        dac.setPalette(2, palette(32, fade = { l, j -> (j + l) % 32 }), fades)
        val lookaside = fades.lookaside(2, 1)!!
        assertEquals(0xC1, lookaside[0xC0].toInt() and 0xFF)
        assertEquals(0xC0, lookaside[0xDF].toInt() and 0xFF)
        assertEquals(0xBF, lookaside[0xBF].toInt() and 0xFF)
        assertEquals(0xE0, lookaside[0xE0].toInt() and 0xFF)
        assertNull(fades.lookaside(3, 1))
    }

    @Test fun `a lookaside table is cached until its fade is reloaded`() {
        dac.setPalette(2, palette(32, fade = { l, j -> (j + l) % 32 }), fades)
        val first = fades.lookaside(2, 1)!!
        assertSame(first, fades.lookaside(2, 1))
        dac.setPalette(2, palette(32, fade = { l, j -> (j + l + 1) % 32 }), fades)
        val reloaded = fades.lookaside(2, 1)!!
        assertEquals(0xC2, reloaded[0xC0].toInt() and 0xFF)
    }

    @Test fun `reloading a fade table invalidates its cached lookaside`() {
        fades.load(0, 0, ByteArray(256) { 0 })
        val first = fades.lookaside(0, 0)!!
        assertSame(first, fades.lookaside(0, 0))
        fades.load(0, 0, ByteArray(256) { 1 })
        val second = fades.lookaside(0, 0)!!
        assertEquals(1, second[0].toInt())
        assertEquals(0, first[0].toInt())
    }

    @Test fun `set_palette region 3 writes 32 colours from 0xE0 and loads fades`() {
        dac.set(0xDF, 9, 9, 9)
        dac.setPalette(3, palette(32, { 0x3F0000 or it }, { l, j -> (j + l) % 32 }), fades)
        assertEquals(listOf(9, 9, 9), rgb(0xDF))
        assertEquals(listOf(63, 0, 7), rgb(0xE7))
        assertContentEquals(ByteArray(32) { j -> (0xE0 + (j + 2) % 32).toByte() }, fades[3][2])
    }

    @Test fun `fades getter exposes sixteen levels and loaded tables`() {
        assertEquals(16, fades[2].size)
        assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, fades[2])
        fades.load(2, 7, byteArrayOf(5))
        assertContentEquals(byteArrayOf(5), fades[2][7])
        assertNull(fades[2][6])
    }

    @Test fun `lookaside rejects regions past four and levels outside 0 to 15`() {
        val high = assertFailsWith<VmFault> { fades[5] }
        assertEquals("palette region 5 is outside 0..4", high.message)
        val negative = assertFailsWith<VmFault> { fades.lookaside(-1, 0) }
        assertEquals("palette region -1 is outside 0..4", negative.message)
        val highLookaside = assertFailsWith<VmFault> { fades.lookaside(5, 0) }
        assertEquals("palette region 5 is outside 0..4", highLookaside.message)
        val levelNegative = assertFailsWith<VmFault> { fades.lookaside(0, -1) }
        assertEquals("fade level -1 is outside 0..15", levelNegative.message)
        val err = assertFailsWith<VmFault> { fades.lookaside(0, 16) }
        assertEquals("fade level 16 is outside 0..15", err.message)
    }

    @Test fun `fades getter rejects a negative region`() {
        val err = assertFailsWith<VmFault> { fades[-1] }
        assertEquals("palette region -1 is outside 0..4", err.message)
    }

    @Test fun `lookaside accepts level 15 and maps it once loaded`() {
        assertNull(fades.lookaside(0, 15))
        fades.load(0, 15, ByteArray(256) { (it xor 0xFF).toByte() })
        val lookaside = fades.lookaside(0, 15)!!
        assertEquals(0x54, lookaside[0xAB].toInt() and 0xFF)
        assertNull(fades.lookaside(0, 14))
    }

    @Test fun `region 0 lookaside maps all 256 colours through its fade`() {
        dac.setPalette(0, palette(256, fade = { l, j -> (j + l) and 0xFF }), fades)
        val lookaside = fades.lookaside(0, 1)!!
        assertEquals(1, lookaside[0].toInt() and 0xFF)
        assertEquals(2, lookaside[1].toInt() and 0xFF)
        assertEquals(0, lookaside[255].toInt() and 0xFF)
    }

    @Test fun `a palette with fewer than eleven fades is a fault and leaves the DAC untouched`() {
        val err = assertFailsWith<VmFault> {
            dac.setPalette(0, Palette(listOf(0x010203), List(10) { ByteArray(1) }), fades)
        }
        assertEquals("a palette has 10 fades", err.message)
        assertEquals(listOf(0, 0, 0), rgb(0))
        assertNull(fades[0][0])
    }

    @Test fun `a fade table with the wrong length is a fault and leaves state untouched`() {
        val shortFade = Palette(
            listOf(0x010203, 0x040506),
            List(11) { level -> if (level == 5) ByteArray(1) else ByteArray(2) },
        )
        val shortErr = assertFailsWith<VmFault> { dac.setPalette(0, shortFade, fades) }
        assertEquals("fade 5 has length 1, expected 2", shortErr.message)
        val longFade = Palette(
            listOf(0x010203, 0x040506),
            List(11) { level -> if (level == 3) ByteArray(3) else ByteArray(2) },
        )
        val longErr = assertFailsWith<VmFault> { dac.setPalette(0, longFade, fades) }
        assertEquals("fade 3 has length 3, expected 2", longErr.message)
        assertEquals(listOf(0, 0, 0), rgb(0))
        assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, fades[0])
    }

    @Test fun `an empty palette is a fault and leaves state untouched`() {
        val err = assertFailsWith<VmFault> {
            dac.setPalette(0, Palette(emptyList(), List(11) { ByteArray(0) }), fades)
        }
        assertEquals("a palette has 0 colours", err.message)
        assertEquals(listOf(0, 0, 0), rgb(0))
        assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, fades[0])
    }

    @Test fun `a palette colour past six bits is a fault and leaves state untouched`() {
        val bad = Palette(listOf(0x010203, 0x400000), List(11) { ByteArray(2) })
        val err = assertFailsWith<VmFault> { dac.setPalette(0, bad, fades) }
        assertEquals("colour 1 channels (64,0,0) are not in 0..63", err.message)
        assertEquals(listOf(0, 0, 0), rgb(0))
        assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, fades[0])
    }

    @Test fun `lookaside maps region 1 and 3 from their first colours`() {
        dac.setPalette(1, palette(16, fade = { l, j -> (j + l) % 16 }), fades)
        dac.setPalette(3, palette(32, fade = { l, j -> (j + l) % 32 }), fades)
        assertEquals(0xB1, fades.lookaside(1, 1)!![0xB0].toInt() and 0xFF)
        assertEquals(0xB0, fades.lookaside(1, 1)!![0xBF].toInt() and 0xFF)
        assertEquals(0xC0, fades.lookaside(1, 1)!![0xC0].toInt() and 0xFF)
        assertEquals(0xE1, fades.lookaside(3, 1)!![0xE0].toInt() and 0xFF)
        assertEquals(0xE0, fades.lookaside(3, 1)!![0xFF].toInt() and 0xFF)
        assertEquals(0xDF, fades.lookaside(3, 1)!![0xDF].toInt() and 0xFF)
    }

    @Test fun `region 0 one-colour palette writes only colour 0 and its fade`() {
        dac.set(1, 1, 2, 3)
        dac.setPalette(0, palette(1, { 0x3F0000 }, { _, _ -> 5 }), fades)
        assertEquals(listOf(63, 0, 0), rgb(0))
        assertEquals(listOf(1, 2, 3), rgb(1))
        assertContentEquals(byteArrayOf(5), fades[0][0])
        assertContentEquals(byteArrayOf(5), fades[0][1])
        assertNull(fades[0][11])
        assertEquals(5, fades.lookaside(0, 0)!![0].toInt() and 0xFF)
        assertEquals(5, fades.lookaside(0, 1)!![0].toInt() and 0xFF)
    }

    @Test fun `region 4 writes 80 colours from 0xB0 and keeps no fade tables`() {
        dac.setPalette(4, palette(80, { 0x010203 }), fades)
        assertEquals(listOf(1, 2, 3), rgb(0xB0))
        assertEquals(listOf(1, 2, 3), rgb(0xFF))
        assertEquals(listOf(0, 0, 0), rgb(0xAF))
        assertNull(fades[4][0])
        assertNull(fades.lookaside(4, 0))
    }

    @Test fun `region 4 accepts a palette without fade tables`() {
        dac.setPalette(4, Palette(listOf(0x010203), emptyList()), fades)
        assertEquals(listOf(1, 2, 3), rgb(0xB0))
        assertEquals(listOf(0, 0, 0), rgb(0xAF))
    }

    @Test fun `region 4 ignores malformed fade tables`() {
        dac.setPalette(4, Palette(listOf(0x010203), listOf(ByteArray(1))), fades)
        assertEquals(listOf(1, 2, 3), rgb(0xB0))
        assertNull(fades[4][0])
        assertNull(fades.lookaside(4, 0))
    }

    @Test fun `each region accepts its colour limit and refuses one more`() {
        val limits = mapOf(0 to 256, 1 to 16, 2 to 32, 3 to 32, 4 to 80)
        for ((region, limit) in limits) {
            dac.setPalette(region, Palette(List(limit) { 0 }, List(11) { ByteArray(limit) }), fades)
            assertEquals(
                "a palette of ${limit + 1} colours does not fit region $region",
                assertFailsWith<VmFault> {
                    dac.setPalette(
                        region,
                        Palette(List(limit + 1) { 0 }, List(11) { ByteArray(limit + 1) }),
                        fades,
                    )
                }.message,
            )
        }
    }

    @Test fun `region 4 refuses a palette of 81 colours`() {
        val err = assertFailsWith<VmFault> { dac.setPalette(4, palette(81), fades) }
        assertEquals("a palette of 81 colours does not fit region 4", err.message)
    }

    @Test fun `a palette bigger than its region or a region past 4 is a fault`() {
        val wide = assertFailsWith<VmFault> { dac.setPalette(1, palette(17), fades) }
        assertEquals("a palette of 17 colours does not fit region 1", wide.message)
        assertEquals(
            "palette region 5 is outside 0..4",
            assertFailsWith<VmFault> { dac.setPalette(5, palette(1), fades) }.message,
        )
        val err = assertFailsWith<VmFault> { dac.setPalette(-1, palette(1), fades) }
        assertEquals("palette region -1 is outside 0..4", err.message)
        assertNull(fades[0][0])
    }

    @Test fun `light_fade to black on an empty DAC leaves the version unchanged`() {
        val dac = Dac()
        dac.lightFade(0)
        assertEquals(0L, dac.version)
        assertContentEquals(ByteArray(Dac.COLOURS * 3), dac.rgb)
    }

    @Test fun `light_fade sets all 256 colours to one colour`() {
        dac.set(7, 10, 20, 30)
        dac.set(200, 1, 2, 3)
        dac.lightFade(7)
        for (i in 0 until 256) assertEquals(listOf(10, 20, 30), rgb(i), "colour $i")
        assertEquals(
            "colour -1 is not in 0..255",
            assertFailsWith<VmFault> { dac.lightFade(-1) }.message,
        )
        assertEquals(
            "colour 256 is not in 0..255",
            assertFailsWith<VmFault> { dac.lightFade(256) }.message,
        )
    }

    @Test fun `region 4 getter has sixteen null levels by default`() {
        assertEquals(16, fades[4].size)
        assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, fades[4])
    }

    @Test fun `fade table constants match the resource format`() {
        assertEquals(5, FadeTables.REGIONS)
        assertEquals(16, FadeTables.LEVELS)
        assertEquals(11, FadeTables.FADES)
    }

    @Test fun `lookaside level zero is null before loading`() {
        assertNull(FadeTables().lookaside(0, 0))
    }

    @Test fun `region first colours and sizes fit the DAC`() {
        assertEquals(listOf(0x00, 0xB0, 0xC0, 0xE0, 0xB0), FadeTables.FIRST_COLOUR)
        assertEquals(listOf(256, 16, 32, 32, 80), FadeTables.NUM_COLOURS)
        for (region in 0 until FadeTables.REGIONS) {
            assertTrue(FadeTables.FIRST_COLOUR[region] + FadeTables.NUM_COLOURS[region] <= 256, "region $region")
        }
    }

    @Test fun `light_fade bumps version for each changed DAC entry`() {
        val dac = Dac()
        dac.set(7, 1, 2, 3)
        val before = dac.version
        dac.lightFade(7)
        assertEquals(before + 255, dac.version)
    }

    @Test fun `set_palette region 2 writes from 0xC0`() {
        dac.setPalette(2, palette(32, { it }, { l, j -> (j + l) % 32 }), fades)
        for (j in 0 until 32) assertEquals(listOf(0, 0, j), rgb(0xC0 + j), "colour ${0xC0 + j}")
        assertEquals(listOf(0, 0, 0), rgb(0xBF))
        assertEquals(listOf(0, 0, 0), rgb(0xE0))
    }
}
