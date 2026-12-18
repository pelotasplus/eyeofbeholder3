package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Palette
import dev.pelotasplus.eob3.engine.vm.VmFault

/**
 * Per palette region, up to 16 tables that map each of the region's colours (relative to
 * [FIRST_COLOUR]) to the absolute colour it becomes. Levels 0–10 are fades loaded by [setPalette];
 * the tint tables above them are not built.
 */
class FadeTables {
    private val tables = Array(REGIONS) { arrayOfNulls<ByteArray>(LEVELS) }
    private val lookasides = Array(REGIONS) { arrayOfNulls<ByteArray>(LEVELS) }

    operator fun get(region: Int): List<ByteArray?> = tables[checkRegion(region)].asList()

    /** A 256-entry table by absolute colour, or null when that table is not loaded. */
    fun lookaside(region: Int, level: Int): ByteArray? {
        checkRegion(region)
        if (level !in 0 until LEVELS) throw VmFault("fade level $level is outside 0..${LEVELS - 1}")
        lookasides[region][level]?.let { return it }
        val table = tables[region][level] ?: return null
        val first = FIRST_COLOUR[region]
        return ByteArray(Dac.COLOURS) { c -> if (c - first in table.indices) table[c - first] else c.toByte() }
            .also { lookasides[region][level] = it }
    }

    internal fun load(region: Int, level: Int, table: ByteArray) {
        tables[region][level] = table
        lookasides[region][level] = null
    }

    companion object {
        const val REGIONS = 5
        const val LEVELS = 16
        const val FADES = 11
        val FIRST_COLOUR = listOf(0x00, 0xB0, 0xC0, 0xE0, 0xB0)
        val NUM_COLOURS = listOf(256, 16, 32, 32, 80)
        private const val LAST_FADED_REGION = 3

        internal fun checkRegion(region: Int): Int {
            if (region !in 0 until REGIONS) throw VmFault("palette region $region is outside 0..${REGIONS - 1}")
            return region
        }

        internal fun hasFades(region: Int) = region <= LAST_FADED_REGION
    }
}

/** Writes [palette] into the DAC from [region]'s first colour; regions 0–3 also load its fades. */
fun Dac.setPalette(region: Int, palette: Palette, fades: FadeTables) {
    FadeTables.checkRegion(region)
    val first = FadeTables.FIRST_COLOUR[region]
    val count = palette.colours.size
    if (count == 0) throw VmFault("a palette has 0 colours")
    if (count > FadeTables.NUM_COLOURS[region]) {
        throw VmFault("a palette of $count colours does not fit region $region")
    }
    // decodePalette already checks channels; repeat here because Palette is public API.
    for ((i, rgb) in palette.colours.withIndex()) {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        if (r !in 0..63 || g !in 0..63 || b !in 0..63) {
            throw VmFault("colour ${first + i} channels ($r,$g,$b) are not in 0..63")
        }
    }
    if (FadeTables.hasFades(region)) {
        if (palette.fades.size < FadeTables.FADES) throw VmFault("a palette has ${palette.fades.size} fades")
        for (level in 0 until FadeTables.FADES) {
            val fade = palette.fades[level]
            if (fade.size != count) throw VmFault("fade $level has length ${fade.size}, expected $count")
        }
        for (level in 0 until FadeTables.FADES) {
            val fade = palette.fades[level]
            fades.load(region, level, ByteArray(count) { j -> (first + (fade[j].toInt() and 0xFF)).toByte() })
        }
    }
    palette.colours.forEachIndexed { i, rgb -> set(first + i, rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF) }
}

/** Every DAC entry takes colour [colour]'s value, at once. */
fun Dac.lightFade(colour: Int) {
    if (colour !in 0 until Dac.COLOURS) throw VmFault("colour $colour is not in 0..255")
    val at = colour * 3
    val r = rgb[at].toInt()
    val g = rgb[at + 1].toInt()
    val b = rgb[at + 2].toInt()
    for (i in 0 until Dac.COLOURS) set(i, r, g, b)
}
