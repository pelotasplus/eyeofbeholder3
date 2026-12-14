package dev.pelotasplus.eob3.engine.gfx

import kotlin.math.abs

fun Screen.drawDot(id: WindowId, x: Int, y: Int, colour: Int) {
    val p = pane(id)
    p.put(x - p.x0, y - p.y0, colour)
}

fun Screen.drawLine(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val p = pane(id)
    var x = x1 - p.x0
    var y = y1 - p.y0
    val tx = x2 - p.x0
    val ty = y2 - p.y0
    val dx = abs(tx - x)
    val dy = abs(ty - y)
    val sx = if (x < tx) 1 else -1
    val sy = if (y < ty) 1 else -1
    var err = dx - dy
    while (true) {
        p.put(x, y, colour)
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
    val lx = minOf(x1, x2) - p.x0
    val rx = maxOf(x1, x2) - p.x0
    val ty = minOf(y1, y2) - p.y0
    val by = maxOf(y1, y2) - p.y0
    for (y in ty..by) {
        for (x in lx..rx) {
            p.put(x, y, colour)
        }
    }
}

fun Screen.hashRect(id: WindowId, x1: Int, y1: Int, x2: Int, y2: Int, colour: Int) {
    val p = pane(id)
    val lx = minOf(x1, x2) - p.x0
    val rx = maxOf(x1, x2) - p.x0
    val ty = minOf(y1, y2) - p.y0
    val by = maxOf(y1, y2) - p.y0
    for (y in ty..by) {
        for (x in lx..rx) {
            if (((x + y) and 1) == 0) p.put(x, y, colour)
        }
    }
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
    val range = max - min
    val point = clamped - min
    var grayx = if (range == 0) blft else blft + (point * width / range)

    if (grayx != brgt) fillRect(WindowId.PAGE2, grayx, btop, brgt, bbtm, bkgnd)

    val colour = when {
        clamped <= crit -> red
        clamped * 3 >= max -> grn
        else -> yel
    }
    if (clamped != min && grayx == blft) grayx = blft + 1
    if (grayx != blft) fillRect(WindowId.PAGE2, blft, btop, grayx, bbtm, colour)
}
