package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Frame
import kotlin.math.abs

const val NO_MIRROR = 0
const val X_MIRROR = 1
const val Y_MIRROR = 2
const val XY_MIRROR = 3

private const val UNIT = 0x10000
private const val FULL_SCALE = 256
private const val LAST_FADE = 10

/**
 * Draws [frame] into window [id] with its top-left at screen point ([x], [y]). [scale] is in 256ths
 * (0 = as is) and the result is centred on the full-size box; [flip] mirrors. [lookaside] maps each
 * colour, and applies only when [scale] is not 0. Only the frame's covered pixels are written,
 * clipped to the pane.
 */
fun Screen.drawBitmap(id: WindowId, frame: Frame, x: Int, y: Int, scale: Int, flip: Int, lookaside: ByteArray?) {
    if (lookaside != null) require(lookaside.size == Dac.COLOURS) { "lookaside is ${lookaside.size} bytes, not ${Dac.COLOURS}" }
    val pane = pane(id)
    var xp = x - pane.x0
    var yp = y - pane.y0
    if (scale == 0 && flip == NO_MIRROR) {
        for (sy in 0 until frame.height) {
            for (sx in 0 until frame.width) {
                val i = sy * frame.width + sx
                if (frame.present[i]) pane.put(xp + sx, yp + sy, frame.pixels[i].toInt() and 0xFF)
            }
        }
        return
    }
    var xScale: Long = if (scale != 0) scale.toLong() shl 8 else UNIT.toLong()
    var yScale: Long = xScale
    if (xScale != UNIT.toLong()) {
        var xs = frame.width * (UNIT.toLong() - xScale)
        var ys = frame.height * (UNIT.toLong() - yScale)
        if (flip and X_MIRROR != 0) xs = -xs
        if (flip and Y_MIRROR != 0) ys = -ys
        xp += (xs shr 17).toInt()
        yp += (ys shr 17).toInt()
    }
    when (flip) {
        X_MIRROR -> {
            xScale = -xScale
            xp += frame.width
        }
        Y_MIRROR -> {
            yScale = -yScale
            yp += frame.height
        }
        XY_MIRROR -> {
            xScale = -xScale
            yScale = -yScale
            xp += frame.width - 1
            yp += frame.height - 1
        }
    }
    transform(pane, frame, xp, yp, xScale, yScale, if (scale != 0) lookaside else null)
}

/** As [drawBitmap], with the lookaside of [fades] region [fadeTable] at [fadeLevel]; a tint level draws at full scale. */
fun Screen.drawBitmap(
    id: WindowId,
    frame: Frame,
    x: Int,
    y: Int,
    scale: Int,
    flip: Int,
    fades: FadeTables,
    fadeTable: Int,
    fadeLevel: Int,
) {
    val lookaside = fades.lookaside(fadeTable, fadeLevel)
    drawBitmap(id, frame, x, y, if (fadeLevel > LAST_FADE && scale == 0) FULL_SCALE else scale, flip, lookaside)
}

/** Visible screen bounding box [x0, y0, x1, y1] of [frame] drawn at ([x], [y]) with [flip], clipped to page 1. */
fun Screen.visibleBitmapRect(x: Int, y: Int, flip: Int, frame: Frame): IntArray? {
    var minX = Long.MAX_VALUE
    var minY = Long.MAX_VALUE
    var maxX = Long.MIN_VALUE
    var maxY = Long.MIN_VALUE
    val flipX = (flip and X_MIRROR) != 0
    val flipY = (flip and Y_MIRROR) != 0
    for (sy in 0 until frame.height) {
        val row = sy * frame.width
        val dy = y.toLong() + if (flipY) frame.height - 1 - sy else sy
        for (sx in 0 until frame.width) {
            if (!frame.present[row + sx]) continue
            val dx = x.toLong() + if (flipX) frame.width - 1 - sx else sx
            if (dx < minX) minX = dx
            if (dx > maxX) maxX = dx
            if (dy < minY) minY = dy
            if (dy > maxY) maxY = dy
        }
    }
    if (minX > maxX || minY > maxY) return null
    val page = pane(WindowId.PAGE1)
    val x0 = maxOf(minX, page.x0.toLong())
    val y0 = maxOf(minY, page.y0.toLong())
    val x1 = minOf(maxX, page.x1.toLong())
    val y1 = minOf(maxY, page.y1.toLong())
    if (x0 > x1 || y0 > y1) return null
    return intArrayOf(x0.toInt(), y0.toInt(), x1.toInt(), y1.toInt())
}

/**
 * Nearest-neighbour: destination step d samples source (d · 1.0 / |scale|). A negative scale runs
 * leftwards (upwards) from the pixel before [xp] ([yp]).
 */
private fun transform(pane: Pane, frame: Frame, xp: Int, yp: Int, xScale: Long, yScale: Long, lookaside: ByteArray?) {
    val ax = abs(xScale)
    val ay = abs(yScale)
    if (ax == 0L || ay == 0L) return
    val xs = steps(xp, frame.width, ax, xScale < 0, pane.width)
    val ys = steps(yp, frame.height, ay, yScale < 0, pane.height)
    for (dy in ys) {
        val sy = (dy * UNIT.toLong() / ay).toInt()
        val py = if (yScale < 0) yp - 1 - dy else yp + dy
        for (dx in xs) {
            val sx = (dx * UNIT.toLong() / ax).toInt()
            val i = sy * frame.width + sx
            if (!frame.present[i]) continue
            val c = frame.pixels[i].toInt() and 0xFF
            val px = if (xScale < 0) xp - 1 - dx else xp + dx
            pane.put(px, py, if (lookaside != null) lookaside[c].toInt() and 0xFF else c)
        }
    }
}

/** The destination steps of a [size]-pixel source at [scale] that land in 0 until [limit]. */
private fun steps(start: Int, size: Int, scale: Long, negative: Boolean, limit: Int): IntRange {
    val out = (size * scale shr 16).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val first: Int
    val last: Int
    if (negative) {
        first = start - limit
        last = start - 1
    } else {
        first = -start
        last = limit - 1 - start
    }
    return maxOf(0, first)..minOf(out - 1, last)
}
