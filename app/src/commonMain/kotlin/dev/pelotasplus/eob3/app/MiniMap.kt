package dev.pelotasplus.eob3.app

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import dev.pelotasplus.eob3.engine.world.DungeonMap
import dev.pelotasplus.eob3.engine.world.LevelGrid
import dev.pelotasplus.eob3.engine.world.PartyState
import dev.pelotasplus.eob3.engine.world.Square

/** Facings in the game's order, 0..3, with the step one square that way. */
enum class Side(val dx: Int, val dy: Int, val letter: Char) {
    NORTH(0, -1, 'N'),
    EAST(1, 0, 'E'),
    SOUTH(0, 1, 'S'),
    WEST(-1, 0, 'W'),
}

data class WallEdge(val square: Square, val side: Side)

fun wallEdges(grid: LevelGrid, visited: Set<Square>): List<WallEdge> =
    visited.flatMap { at ->
        Side.entries.mapNotNull { side ->
            val next = Square(at.x + side.dx, at.y + side.dy)
            WallEdge(at, side).takeIf { !grid.isFloor(next.x, next.y) && next !in visited }
        }
    }

fun whereTheyStand(party: PartyState): String {
    val facing = Side.entries.getOrNull(party.facing)?.letter ?: '?'
    return "Level ${party.level} · ${party.x},${party.y} · $facing"
}

/** How big the map is drawn, as a side in the 320×200 screen's own space. */
const val MAP_SIDE = 75

/**
 * The squares the party have stood on and the walls around them; the whole
 * 32×32 level is fitted to the box, with the party as a dot and a tail the way they face.
 */
@Composable
fun MiniMap(map: DungeonMap, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val cell = minOf(size.width, size.height) / LevelGrid.SIZE
        val originX = size.width - cell * LevelGrid.SIZE
        val originY = size.height - cell * LevelGrid.SIZE

        drawRect(Color(0xE6101018))

        for (at in map.visited) {
            drawRect(
                Color(0xFF33333F),
                topLeft = Offset(originX + at.x * cell, originY + at.y * cell),
                size = Size(cell, cell),
            )
        }

        val stroke = maxOf(1f, cell * 0.18f)
        for ((at, side) in wallEdges(map.grid, map.visited)) {
            val left = originX + at.x * cell
            val top = originY + at.y * cell
            val (from, to) = when (side) {
                Side.NORTH -> Offset(left, top) to Offset(left + cell, top)
                Side.SOUTH -> Offset(left, top + cell) to Offset(left + cell, top + cell)
                Side.WEST -> Offset(left, top) to Offset(left, top + cell)
                Side.EAST -> Offset(left + cell, top) to Offset(left + cell, top + cell)
            }
            drawLine(Color(0xFFC8C8D8), from, to, stroke)
        }

        val party = map.party
        val here = Offset(originX + (party.x + 0.5f) * cell, originY + (party.y + 0.5f) * cell)
        val facing = Side.entries.getOrNull(party.facing) ?: Side.NORTH
        drawCircle(Color(0xFFFFD54F), radius = cell * 0.35f, center = here)
        drawLine(
            Color(0xFFFFD54F),
            here,
            here + Offset(facing.dx * cell * 0.7f, facing.dy * cell * 0.7f),
            maxOf(1f, cell * 0.25f),
        )
    }
}
