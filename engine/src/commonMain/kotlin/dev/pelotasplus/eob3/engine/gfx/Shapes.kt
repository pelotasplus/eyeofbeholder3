package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.math.abs
import kotlin.math.roundToInt

fun Screen.drawDot(id: WindowId, x: Int, y: Int, colour: Int) {
    val p = pane(id)
    val xs = p.clipScreenX(x, x) ?: return
    val ys = p.clipScreenY(y, y) ?: return
    p.put(xs.first, ys.first, colour)
}

fun Screen.readDot(id: WindowId, x: Int, y: Int): Int {
    val p = pane(id)
    val xs = p.clipScreenX(x, x) ?: return 0
    val ys = p.clipScreenY(y, y) ?: return 0
    return p.read(xs.first, ys.first)
}

fun Screen.drawLine(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val p = pane(id)
    val xs = p.visibleXRange() ?: return
    val ys = p.visibleYRange() ?: return
    val tx = x2.toLong() - p.x0.toLong()
    val ty = y2.toLong() - p.y0.toLong()
    var x = x1.toLong() - p.x0.toLong()
    var y = y1.toLong() - p.y0.toLong()
    val spanLimit = 4L * maxOf(xs.last - xs.first + 1, ys.last - ys.first + 1)
    if (maxOf(abs(tx - x), abs(ty - y)) > spanLimit) {
        // Clipped endpoints are rounded, so far outside the pane the line can drift by about a pixel.
        val clipped = clipLine(x.toDouble(), y.toDouble(), tx.toDouble(), ty.toDouble(), xs, ys) ?: return
        drawLineInt(p, clipped[0], clipped[1], clipped[2], clipped[3], colour)
        return
    }
    val dx = abs(tx - x)
    val dy = abs(ty - y)
    val sx = if (x < tx) 1 else -1
    val sy = if (y < ty) 1 else -1
    var err = dx - dy
    while (true) {
        if (x in xs.first.toLong()..xs.last.toLong() && y in ys.first.toLong()..ys.last.toLong()) {
            p.put(x.toInt(), y.toInt(), colour)
        }
        if (x == tx && y == ty) break
        val e2 = err * 2
        if (e2 > -dy) {
            err -= dy
            x += sx
        }
        if (e2 < dx) {
            err += dx
            y += sy
        }
    }
}

private fun clipLine(
    x1: Double,
    y1: Double,
    x2: Double,
    y2: Double,
    xs: IntRange,
    ys: IntRange,
): IntArray? {
    val dx = x2 - x1
    val dy = y2 - y1
    var t0 = 0.0
    var t1 = 1.0
    fun edge(p: Double, q: Double): Boolean {
        if (p == 0.0) return q >= 0.0
        val r = q / p
        if (p < 0.0) {
            if (r > t1) return false
            if (r > t0) t0 = r
        } else {
            if (r < t0) return false
            if (r < t1) t1 = r
        }
        return true
    }
    if (!edge(-dx, x1 - xs.first) || !edge(dx, xs.last - x1)) return null
    if (!edge(-dy, y1 - ys.first) || !edge(dy, ys.last - y1)) return null
    return intArrayOf(
        (x1 + t0 * dx).roundToInt().coerceIn(xs.first, xs.last),
        (y1 + t0 * dy).roundToInt().coerceIn(ys.first, ys.last),
        (x1 + t1 * dx).roundToInt().coerceIn(xs.first, xs.last),
        (y1 + t1 * dy).roundToInt().coerceIn(ys.first, ys.last),
    )
}

private fun drawLineInt(p: Pane, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    var x = x1
    var y = y1
    val dx = abs(x2 - x)
    val dy = abs(y2 - y)
    val sx = if (x < x2) 1 else -1
    val sy = if (y < y2) 1 else -1
    var err = dx - dy
    while (true) {
        p.put(x, y, colour)
        if (x == x2 && y == y2) break
        val e2 = err * 2
        if (e2 > -dy) {
            err -= dy
            x += sx
        }
        if (e2 < dx) {
            err += dx
            y += sy
        }
    }
}

fun Screen.drawRect(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val lx = minOf(x1, x2)
    val rx = maxOf(x1, x2)
    val ty = minOf(y1, y2)
    val by = maxOf(y1, y2)
    drawLine(id, lx, ty, rx, ty, colour)
    drawLine(id, lx, by, rx, by, colour)
    drawLine(id, lx, ty, lx, by, colour)
    drawLine(id, rx, ty, rx, by, colour)
}

fun Screen.fillRect(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val p = pane(id)
    val xs = p.clipScreenX(x1, x2) ?: return
    val ys = p.clipScreenY(y1, y2) ?: return
    for (y in ys) {
        for (x in xs) p.put(x, y, colour)
    }
}

fun Screen.hashRect(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val p = pane(id)
    val xs = p.clipScreenX(x1, x2) ?: return
    val ys = p.clipScreenY(y1, y2) ?: return
    for (y in ys) {
        for (x in xs) {
            if (((x + y) and 1) == 0) p.put(x, y, colour)
        }
    }
}

private fun Pane.clipScreenX(from: Int, to: Int): IntRange? {
    val visible = visibleXRange() ?: return null
    val lo = minOf(from.toLong(), to.toLong()) - x0.toLong()
    val hi = maxOf(from.toLong(), to.toLong()) - x0.toLong()
    val start = maxOf(lo, visible.first.toLong())
    val end = minOf(hi, visible.last.toLong())
    return if (start > end) null else start.toInt()..end.toInt()
}

private fun Pane.clipScreenY(from: Int, to: Int): IntRange? {
    val visible = visibleYRange() ?: return null
    val lo = minOf(from.toLong(), to.toLong()) - y0.toLong()
    val hi = maxOf(from.toLong(), to.toLong()) - y0.toLong()
    val start = maxOf(lo, visible.first.toLong())
    val end = minOf(hi, visible.last.toLong())
    return if (start > end) null else start.toInt()..end.toInt()
}

fun Screen.solidBarGraph(
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    lbBorder: Int,
    trBorder: Int,
    bkgnd: Int,
    grn: Int,
    yel: Int,
    red: Int,
    value: Int,
    min: Int,
    crit: Int,
    max: Int,
) {
    if (min > max) throw VmFault("solid bar graph min $min is past max $max")
    drawLine(WindowId.PAGE2, x0, y0, x0, y1, lbBorder)
    drawLine(WindowId.PAGE2, x0, y1, x1, y1, lbBorder)
    drawLine(WindowId.PAGE2, x1, y1 - 1, x1, y0, trBorder)
    drawLine(WindowId.PAGE2, x1, y0, x0 + 1, y0, trBorder)

    val btop = y0 + 1
    val bbtm = y1 - 1
    val blft = x0 + 1
    val brgt = x1 - 1
    val width = brgt - blft
    val clamped = value.coerceIn(min, max)
    val range = max.toLong() - min.toLong()
    val point = clamped.toLong() - min.toLong()
    var grayx = if (range == 0L) blft else blft + (point * width / range).toInt()

    if (grayx != brgt) fillRect(WindowId.PAGE2, grayx, btop, brgt, bbtm, bkgnd)

    val colour = when {
        clamped <= crit -> red
        clamped.toLong() * 3L >= max.toLong() -> grn
        else -> yel
    }
    if (clamped != min && grayx == blft) grayx = blft + 1
    if (grayx != blft) fillRect(WindowId.PAGE2, blft, btop, grayx, bbtm, colour)
}

fun Screen.magicField(p: Int, redfield: Int, yelfield: Int, sparkle: Int) {
    val xs = intArrayOf(8, 80)
    val ys = intArrayOf(2, 54, 106)
    var red = 0x23
    var yel = 0x37
    if (sparkle != -1) {
        red += sparkle
        yel += sparkle
    }
    val x = xs[p and 1] + 176
    val y = ys[(p ushr 1).coerceIn(0, 2)]
    when {
        redfield != 0 && yelfield == 0 -> drawRect(WindowId.PAGE2, x, y, x + 63, y + 49, red)
        yelfield != 0 && redfield == 0 -> drawRect(WindowId.PAGE2, x, y, x + 63, y + 49, yel)
        else -> {
            var lp = 0
            while (lp < 64) {
                val cx = x + lp
                if (redfield != 0) {
                    drawLine(WindowId.PAGE2, cx, y, cx + 7, y, red)
                    drawLine(WindowId.PAGE2, cx + 8, y + 49, cx + 15, y + 49, red)
                }
                if (yelfield != 0) {
                    drawLine(WindowId.PAGE2, cx + 8, y, cx + 15, y, yel)
                    drawLine(WindowId.PAGE2, cx, y + 49, cx + 7, y + 49, yel)
                }
                lp += 16
            }
            var lpy = 1
            while (lpy < 48) {
                val cy = y + lpy - 1
                if (yelfield != 0) {
                    drawLine(WindowId.PAGE2, x, cy + 1, x, cy + 6, yel)
                    drawLine(WindowId.PAGE2, x + 63, cy + 7, x + 63, cy + 12, yel)
                }
                if (redfield != 0) {
                    drawLine(WindowId.PAGE2, x, cy + 7, x, cy + 12, red)
                    drawLine(WindowId.PAGE2, x + 63, cy + 1, x + 63, cy + 6, red)
                }
                lpy += 12
            }
        }
    }
}

suspend fun Screen.doDots(
    view: WindowId,
    scrn: WindowId,
    expX: Int,
    expY: Int,
    initialScale: Int,
    power: Int,
    dotCount: Int,
    life: Int,
    upval: Int,
    colorAt: (Int) -> Int,
    rnd: (Int, Int) -> Int,
    waitVblanks: suspend (Int) -> Unit,
) {
    val floors = intArrayOf(119, 103, 79, 63)
    val floor = floors[initialScale.coerceIn(0, 3)]
    val scale = if (initialScale > 0) initialScale - 1 else 0
    val roof = 0
    val lwall = -100
    val rwall = 276
    val viewPane = pane(view)
    val lside = viewPane.x0
    val rside = viewPane.x1
    val top = viewPane.y0
    val bottom = viewPane.y1
    val dots = dotCount.coerceIn(0, 150)
    if (dots == 0 || life <= 0) return

    val xpos = IntArray(dots)
    val ypos = IntArray(dots)
    val xvel = IntArray(dots)
    val yvel = IntArray(dots)
    val color = IntArray(dots)
    val colcnt = IntArray(dots)
    val colidx = IntArray(dots)

    val shiftUp = (8L - upval).coerceIn(0L, 30L).toInt()
    for (i in 0 until dots) {
        xvel[i] = rnd(0, power) - (power shr 1)
        yvel[i] = rnd(0, power) - (power shr 1) - (power shr shiftUp)
        colcnt[i] = rnd((4 shl 8) / life, (8 shl 8) / life)
        colidx[i] = scale shl 8
    }

    var active = 2
    var frames = 0
    while (active != 0 && frames++ < 200) {
        if (active != 2) {
            for (i in dots - 1 downTo 0) {
                val px = ((xpos[i] shr 6) shr scale) + expX
                val py = (((ypos[i] shr 6) shr scale) + expY).coerceAtMost(floor)
                if (px in lside..rside && py in top..bottom) drawDot(scrn, px, py, color[i])
            }
        }
        active = 0
        for (i in 0 until dots) {
            if (xvel[i] > 0) xvel[i] -= 1 else xvel[i] += 1
            xpos[i] += xvel[i]
            yvel[i] += 5
            ypos[i] += yvel[i]
            colidx[i] += colcnt[i]

            val px = ((xpos[i] shr 6) shr scale) + expX
            var py = ((ypos[i] shr 6) shr scale) + expY
            if (py >= floor || py < roof) yvel[i] = -(yvel[i] shr 1)
            if (px >= rwall || px < lwall) xvel[i] = -(xvel[i] shr 1)
            if (py > floor) py = floor

            val mask = readDot(view, px, py)
            color[i] = readDot(scrn, px, py)
            val pixcol = colorAt(colidx[i] ushr 8)
            if (pixcol != 0) {
                active = 1
                if (mask == 0 && px in lside..rside && py in top..bottom) {
                    drawDot(scrn, px, py, pixcol)
                }
            } else {
                colcnt[i] = 0
            }
        }
        waitVblanks(2)
    }
}

suspend fun Screen.doIce(
    view: WindowId,
    scrn: WindowId,
    dotCount: Int,
    mag: Int,
    grav: Int,
    life: Int,
    colorAt: (Int) -> Int,
    rnd: (Int, Int) -> Int,
    waitVblanks: suspend (Int) -> Unit,
) {
    val dots = dotCount.coerceIn(0, 150)
    if (dots == 0 || life <= 0 || grav <= 0) return

    val scaledMag = mag shl 6
    val cx = 88
    val cy = 48
    val xpos = IntArray(dots)
    val ypos = IntArray(dots)
    val xvel = IntArray(dots)
    val yvel = IntArray(dots)
    val color = IntArray(dots)
    val colcnt = IntArray(dots)
    val colidx = IntArray(dots)
    val delay = IntArray(dots)

    for (i in 0 until dots) {
        val m = rnd(scaledMag shr 2, scaledMag).toLong()
        var v = 0L
        var t = 0L
        while (t < m) {
            val nextV = v + grav
            if (nextV > Int.MAX_VALUE) {
                v = Int.MAX_VALUE.toLong()
                t = Int.MAX_VALUE.toLong()
                break
            }
            v = nextV
            val nextT = t + v
            t = if (nextT > Int.MAX_VALUE) Int.MAX_VALUE.toLong() else nextT
        }
        val vi = v.toInt()
        val ti = t.toInt()
        when (rnd(0, 3)) {
            0 -> { xpos[i] = 1 shl 5; ypos[i] = ti; xvel[i] = vi; yvel[i] = 0 }
            1 -> { xpos[i] = ti; ypos[i] = 1 shl 5; xvel[i] = 0; yvel[i] = vi }
            2 -> { xpos[i] = 1 shl 5; ypos[i] = -ti; xvel[i] = vi; yvel[i] = 0 }
            else -> { xpos[i] = -ti; ypos[i] = 1 shl 5; xvel[i] = 0; yvel[i] = vi }
        }
        if (rnd(0, 1) != 0) {
            xvel[i] = -xvel[i]
            yvel[i] = -yvel[i]
        }
        colcnt[i] = rnd((4 shl 8) / life, (8 shl 8) / life)
        delay[i] = rnd(0, life shr 2)
    }

    var active = 2
    var count = 0
    val grav78 = (grav shr 1) + (grav shr 2) + (grav shr 3)
    while (active != 0 && count < 200) {
        if (active != 2) {
            for (i in dots - 1 downTo 0) {
                val px = (xpos[i] shr 6) + cx
                val py = (ypos[i] shr 6) + cy
                drawDot(scrn, px, py, color[i])
            }
        }
        active = 0
        for (i in 0 until dots) {
            if (delay[i] != 0) {
                delay[i]--
            } else {
                if (xpos[i] > 0) xvel[i] -= if (xvel[i] > 0) grav else grav78
                else xvel[i] += if (xvel[i] < 0) grav else grav78
                if (ypos[i] > 0) yvel[i] -= if (yvel[i] > 0) grav else grav78
                else yvel[i] += if (yvel[i] < 0) grav else grav78
                xpos[i] += xvel[i]
                ypos[i] += yvel[i]
                colidx[i] += colcnt[i]
            }
            val px = (xpos[i] shr 6) + cx
            val py = (ypos[i] shr 6) + cy
            val mask = if (count < (life shr 2)) 0 else readDot(view, px, py)
            color[i] = readDot(scrn, px, py)
            val pixcol = colorAt(colidx[i] ushr 8)
            if (pixcol != 0) {
                active = 1
                if (mask == 0 && delay[i] == 0) drawDot(scrn, px, py, pixcol)
            } else {
                colcnt[i] = 0
            }
        }
        waitVblanks(1)
        count++
    }
}
