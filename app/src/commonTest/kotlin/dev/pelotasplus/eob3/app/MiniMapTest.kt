package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.world.LevelGrid
import dev.pelotasplus.eob3.engine.world.PartyState
import dev.pelotasplus.eob3.engine.world.Square
import kotlin.test.Test
import kotlin.test.assertEquals

class MiniMapTest {
    private fun grid(vararg walls: Pair<Int, Int>): LevelGrid {
        val map = IntArray(LevelGrid.SIZE * LevelGrid.SIZE) { LevelGrid.FLOOR }
        for ((x, y) in walls) map[y * LevelGrid.SIZE + x] = 0
        return LevelGrid(map)
    }

    @Test fun `walls are drawn on the sides of visited squares that face a wall`() {
        val edges = wallEdges(grid(5 to 4, 6 to 5), setOf(Square(5, 5)))
        assertEquals(setOf(WallEdge(Square(5, 5), Side.NORTH), WallEdge(Square(5, 5), Side.EAST)), edges.toSet())
    }

    @Test fun `the level's rim is a wall`() {
        val edges = wallEdges(grid(), setOf(Square(0, 31)))
        assertEquals(setOf(WallEdge(Square(0, 31), Side.WEST), WallEdge(Square(0, 31), Side.SOUTH)), edges.toSet())
    }

    @Test fun `no wall between two visited squares, even when the level calls one a wall`() {
        val edges = wallEdges(grid(5 to 4), setOf(Square(5, 5), Square(5, 4)))
        assertEquals(emptyList(), edges.filter { it.side == Side.NORTH && it.square == Square(5, 5) })
    }

    @Test fun `where the party stand reads level, square and facing`() {
        assertEquals("Level 3 · 12,5 · W", whereTheyStand(PartyState(level = 3, x = 12, y = 5, facing = 3)))
    }
}
