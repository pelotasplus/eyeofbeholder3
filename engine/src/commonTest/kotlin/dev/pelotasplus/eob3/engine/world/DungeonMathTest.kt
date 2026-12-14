package dev.pelotasplus.eob3.engine.world

import kotlin.test.Test
import kotlin.test.assertEquals

class DungeonMathTest {
    @Test fun `stepX, stepY and stepFdir move and turn on the 32x32 wrapping grid`() {
        assertEquals(0, stepX(31, fdir = 1, mtype = 2, distance = 1))
        assertEquals(31, stepY(0, fdir = 0, mtype = 2, distance = 1))
        assertEquals(3, stepFdir(0, mtype = 1))
        assertEquals(0, stepFdir(3, mtype = 3))
    }

    @Test fun `distance and seekDirection match Euclidean ceiling and octal bearing`() {
        assertEquals(0, distance(5, 5, 5, 5))
        assertEquals(5, distance(0, 0, 3, 4))
        assertEquals(-1, seekDirection(5, 5, 5, 5))
        assertEquals(0, seekDirection(5, 5, 5, 2))
        assertEquals(3, seekDirection(5, 5, 8, 8))
    }
}
