package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.math.abs

private const val LVL_MASK = 31

private const val DIR_N = 0
private const val DIR_E = 1
private const val DIR_S = 2
private const val DIR_W = 3

private const val MTYP_INIT = 0
private const val MTYP_TL = 1
private const val MTYP_F = 2
private const val MTYP_TR = 3
private const val MTYP_L = 4
private const val MTYP_R = 6
private const val MTYP_ML = 7
private const val MTYP_MM = 8
private const val MTYP_MR = 9

private val DX_OFFSET = arrayOf(
    intArrayOf(0, 0, 0, 0),
    intArrayOf(0, 1, 0, -1),
    intArrayOf(0, 0, 0, 0),
    intArrayOf(-1, 0, 1, 0),
    intArrayOf(0, -1, 0, 1),
    intArrayOf(1, 0, -1, 0),
)

private val DY_OFFSET = arrayOf(
    intArrayOf(0, 0, 0, 0),
    intArrayOf(-1, 0, 1, 0),
    intArrayOf(0, 0, 0, 0),
    intArrayOf(0, -1, 0, 1),
    intArrayOf(1, 0, -1, 0),
    intArrayOf(0, 1, 0, -1),
)

private val SQUARE_ROOT = intArrayOf(
    0, 1, 4, 9, 16, 25, 36, 49, 64, 81, 100, 121, 144, 169, 196, 225,
    256, 289, 324, 361, 400, 441, 484, 529, 576, 625, 676, 729, 784, 841, 900, 961,
)

fun stepX(x: Int, fdir: Int, mtype: Int, distance: Int): Int {
    val f = fdir and 0xFF
    if (f !in 0..3) throw VmFault("facing $fdir is not known")
    // Movement types are not masked: only 0..9 are defined.
    if (mtype !in 0..9) throw VmFault("movement type $mtype is not known")
    if (distance == 0) return x
    var xx = x.toByte().toInt()
    when (mtype) {
        MTYP_ML -> {
            xx += DX_OFFSET[MTYP_F - 1][f]
            xx += DX_OFFSET[MTYP_L - 1][f]
        }
        MTYP_MR -> {
            xx += DX_OFFSET[MTYP_F - 1][f]
            xx += DX_OFFSET[MTYP_R - 1][f]
        }
        MTYP_MM -> xx += 2 * DX_OFFSET[MTYP_F - 1][f]
        MTYP_INIT -> Unit
        else -> xx += distance.toByte().toInt() * DX_OFFSET[mtype - 1][f]
    }
    return xx and LVL_MASK
}

fun stepY(y: Int, fdir: Int, mtype: Int, distance: Int): Int {
    val f = fdir and 0xFF
    if (f !in 0..3) throw VmFault("facing $fdir is not known")
    if (mtype !in 0..9) throw VmFault("movement type $mtype is not known")
    if (distance == 0) return y
    var yy = y.toByte().toInt()
    when (mtype) {
        MTYP_ML -> {
            yy += DY_OFFSET[MTYP_F - 1][f]
            yy += DY_OFFSET[MTYP_L - 1][f]
        }
        MTYP_MR -> {
            yy += DY_OFFSET[MTYP_F - 1][f]
            yy += DY_OFFSET[MTYP_R - 1][f]
        }
        MTYP_MM -> yy += 2 * DY_OFFSET[MTYP_F - 1][f]
        MTYP_INIT -> Unit
        else -> yy += distance.toByte().toInt() * DY_OFFSET[mtype - 1][f]
    }
    return yy and LVL_MASK
}

fun stepFdir(fdir: Int, mtype: Int): Int {
    val f = fdir and 0xFF
    if (f !in 0..3) throw VmFault("facing $fdir is not known")
    if (mtype !in 0..9) throw VmFault("movement type $mtype is not known")
    return when (mtype) {
        MTYP_TL -> if (f != 0) f - 1 else 3
        MTYP_TR -> if (f == 3) 0 else f + 1
        else -> f
    }
}

fun stepSquareX(x: Int, r: Int, dir: Int): Int = when (dir) {
    DIR_E -> stepX(x, dir, MTYP_F, r and 1)
    DIR_W -> stepX(x, dir, MTYP_F, if ((r and 1) == 0) 1 else 0)
    else -> x
}

fun stepSquareY(y: Int, r: Int, dir: Int): Int = when (dir) {
    DIR_N -> stepY(y, dir, MTYP_F, if (r < 2) 1 else 0)
    DIR_S -> stepY(y, dir, MTYP_F, if (r >= 2) 1 else 0)
    else -> y
}

fun stepRegion(r: Int, dir: Int): Int = when (dir) {
    DIR_N, DIR_S -> r xor 2
    DIR_E, DIR_W -> r xor 1
    else -> r
}

fun distance(x1: Int, y1: Int, x2: Int, y2: Int): Int {
    val dx = abs(x1.toLong() - x2.toLong())
    val dy = abs(y1.toLong() - y2.toLong())
    if (dx > 31 || dy > 31) return 31
    val dxi = dx.toInt()
    val dyi = dy.toInt()
    val num = dxi * dxi + dyi * dyi
    for (root in 0 until 31) {
        if (SQUARE_ROOT[root] >= num) return root
    }
    return 31
}

fun seekDirection(curX: Int, curY: Int, destX: Int, destY: Int): Int {
    val dx = destX.toLong() - curX.toLong()
    val dy = destY.toLong() - curY.toLong()
    return when {
        dx < 0 -> when {
            dy > 0 -> 5
            dy < 0 -> 7
            else -> 6
        }
        dx > 0 -> when {
            dy > 0 -> 3
            dy < 0 -> 1
            else -> 2
        }
        dy > 0 -> 4
        dy < 0 -> 0
        else -> -1
    }
}
