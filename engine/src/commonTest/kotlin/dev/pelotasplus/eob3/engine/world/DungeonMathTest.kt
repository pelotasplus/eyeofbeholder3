package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DungeonMathTest {
    @Test fun `square steps and region steps ignore unrelated directions`() {
        assertEquals(10, stepSquareX(10, r = 1, dir = 0))
        assertEquals(10, stepSquareX(10, r = 1, dir = 2))
        assertEquals(10, stepSquareX(10, r = 1, dir = 4))
        assertEquals(10, stepSquareY(10, r = 2, dir = 1))
        assertEquals(10, stepSquareY(10, r = 2, dir = 3))
        assertEquals(10, stepSquareY(10, r = 2, dir = 4))
        assertEquals(2, stepRegion(2, dir = 4))
    }

    @Test fun `movement wraps with distance greater than one`() {
        assertEquals(3, stepX(30, fdir = 1, mtype = 2, distance = 5))
        assertEquals(29, stepX(2, fdir = 3, mtype = 2, distance = 5))
        assertEquals(3, stepY(30, fdir = 2, mtype = 2, distance = 5))
        assertEquals(29, stepY(2, fdir = 0, mtype = 2, distance = 5))
    }

    @Test fun `ordinary movement scales its offset by distance`() {
        assertEquals(13, stepX(10, fdir = 1, mtype = 2, distance = 3))
        assertEquals(7, stepX(10, fdir = 3, mtype = 2, distance = 3))
        assertEquals(13, stepY(10, fdir = 2, mtype = 2, distance = 3))
        assertEquals(7, stepY(10, fdir = 0, mtype = 2, distance = 3))
    }

    @Test fun `MTYP_INIT ignores distance and direction`() {
        for (fdir in 0..3) {
            assertEquals(10, stepX(10, fdir = fdir, mtype = 0, distance = 3))
            assertEquals(10, stepY(10, fdir = fdir, mtype = 0, distance = 3))
        }
    }

    @Test fun `diagonal steps wrap at the low edge`() {
        assertEquals(31, stepX(0, fdir = 0, mtype = 7, distance = 1))
        assertEquals(31, stepY(0, fdir = 0, mtype = 7, distance = 1))
    }

    @Test fun `stepX wraps west across the low edge and stepY south across the high edge`() {
        assertEquals(31, stepX(0, fdir = 3, mtype = 2, distance = 1))
        assertEquals(0, stepY(31, fdir = 2, mtype = 2, distance = 1))
    }

    @Test fun `movement masks facing to a byte`() {
        assertEquals(0, stepFdir(0x100 + 1, mtype = 1))
        assertEquals(0, stepFdir(0x100 + 3, mtype = 3))
        assertEquals(11, stepX(10, fdir = 0x100 + 1, mtype = 2, distance = 1))
        assertEquals(11, stepY(10, fdir = 0x100 + 2, mtype = 2, distance = 1))
    }

    @Test fun `stepX and stepY reject facings outside 0 to 3`() {
        val xErr = assertFailsWith<VmFault> { stepX(10, fdir = 4, mtype = 2, distance = 1) }
        assertEquals("facing 4 is not known", xErr.message)
        val yErr = assertFailsWith<VmFault> { stepY(10, fdir = -1, mtype = 2, distance = 1) }
        assertEquals("facing -1 is not known", yErr.message)
        val zeroDistance = assertFailsWith<VmFault> { stepX(10, fdir = 4, mtype = 2, distance = 0) }
        assertEquals("facing 4 is not known", zeroDistance.message)
        val turn = assertFailsWith<VmFault> { stepFdir(fdir = 4, mtype = 1) }
        assertEquals("facing 4 is not known", turn.message)
        val turnType = assertFailsWith<VmFault> { stepFdir(fdir = 1, mtype = 10) }
        assertEquals("movement type 10 is not known", turnType.message)
    }

    @Test fun `stepX and stepY reject unknown movement types even at zero distance`() {
        val xErr = assertFailsWith<VmFault> { stepX(10, fdir = 1, mtype = 10, distance = 0) }
        assertEquals("movement type 10 is not known", xErr.message)
        val yErr = assertFailsWith<VmFault> { stepY(10, fdir = 1, mtype = -1, distance = 1) }
        assertEquals("movement type -1 is not known", yErr.message)
    }

    @Test fun `stepFdir turns one quarter without wrapping`() {
        assertEquals(1, stepFdir(2, mtype = 1))
        assertEquals(2, stepFdir(1, mtype = 3))
    }

    @Test fun `zero distance and non-turning step keep inputs`() {
        assertEquals(7, stepX(7, fdir = 1, mtype = 8, distance = 0))
        assertEquals(7, stepY(7, fdir = 0, mtype = 8, distance = 0))
        assertEquals(2, stepFdir(2, mtype = 2))
    }

    @Test fun `stepX, stepY and stepFdir move and turn on the 32x32 wrapping grid`() {
        assertEquals(0, stepX(31, fdir = 1, mtype = 2, distance = 1))
        assertEquals(31, stepY(0, fdir = 0, mtype = 2, distance = 1))
        assertEquals(3, stepFdir(0, mtype = 1))
        assertEquals(0, stepFdir(3, mtype = 3))
    }

    @Test fun `distance and seekDirection match Euclidean ceiling and octal bearing`() {
        assertEquals(0, distance(5, 5, 5, 5))
        assertEquals(5, distance(0, 0, 3, 4))
        assertEquals(5, distance(10, 10, 7, 6))
        assertEquals(8, distance(-5, -5, 0, 0))
        assertEquals(2, distance(0, 0, 1, 1))
        assertEquals(29, distance(0, 0, 20, 20))
        assertEquals(30, distance(0, 0, 18, 24))
        assertEquals(31, distance(0, 0, 1, 30))
        assertEquals(31, distance(0, 0, 31, 31))
        assertEquals(-1, seekDirection(5, 5, 5, 5))
        assertEquals(0, seekDirection(5, 5, 5, 2))
        assertEquals(1, seekDirection(5, 5, 8, 2))
        assertEquals(2, seekDirection(5, 5, 8, 5))
        assertEquals(3, seekDirection(5, 5, 8, 8))
        assertEquals(4, seekDirection(5, 5, 5, 8))
        assertEquals(5, seekDirection(5, 5, 2, 8))
        assertEquals(6, seekDirection(5, 5, 2, 5))
        assertEquals(7, seekDirection(5, 5, 2, 2))
    }

    @Test fun `distance matches the ceiling square root across the grid`() {
        for (dx in 0..31) {
            for (dy in 0..31) {
                val num = dx * dx + dy * dy
                var root = 0
                while (root < 31 && root * root < num) root++
                assertEquals(root, distance(0, 0, dx, dy), "$dx,$dy")
            }
        }
    }

    @Test fun `stepSquareX moves only for the east and west directions`() {
        val east = intArrayOf(10, 11, 10, 11)
        val west = intArrayOf(9, 10, 9, 10)
        for (r in 0..3) {
            assertEquals(east[r], stepSquareX(10, r, dir = 1), "east r=$r")
            assertEquals(west[r], stepSquareX(10, r, dir = 3), "west r=$r")
            assertEquals(10, stepSquareX(10, r, dir = 0), "north r=$r")
            assertEquals(10, stepSquareX(10, r, dir = 2), "south r=$r")
        }
    }

    @Test fun `stepSquareY moves only for the north and south directions`() {
        val north = intArrayOf(9, 9, 10, 10)
        val south = intArrayOf(10, 10, 11, 11)
        for (r in 0..3) {
            assertEquals(north[r], stepSquareY(10, r, dir = 0), "north r=$r")
            assertEquals(south[r], stepSquareY(10, r, dir = 2), "south r=$r")
            assertEquals(10, stepSquareY(10, r, dir = 1), "east r=$r")
            assertEquals(10, stepSquareY(10, r, dir = 3), "west r=$r")
            for (dir in listOf(-1, 4, 99)) {
                assertEquals(10, stepSquareY(10, r, dir = dir), "unknown $dir r=$r")
                assertEquals(10, stepSquareX(10, r, dir = dir), "unknown $dir r=$r")
            }
        }
    }

    @Test fun `stepFdir turns left and right from every facing`() {
        for (f in 0..3) {
            assertEquals((f + 3) % 4, stepFdir(f, mtype = 1), "left $f")
            assertEquals((f + 1) % 4, stepFdir(f, mtype = 3), "right $f")
            for (mtype in (0..9).filter { it != 1 && it != 3 }) {
                assertEquals(f, stepFdir(f, mtype = mtype), "still f=$f mtype=$mtype")
            }
        }
    }

    @Test fun `stepRegion toggles the matching quadrant bit for every region and direction`() {
        val expected = arrayOf(
            intArrayOf(2, 1, 2, 1),
            intArrayOf(3, 0, 3, 0),
            intArrayOf(0, 3, 0, 3),
            intArrayOf(1, 2, 1, 2),
        )
        for (r in 0..3) {
            for (dir in 0..3) assertEquals(expected[r][dir], stepRegion(r, dir), "r=$r dir=$dir")
        }
    }

    @Test fun `distance caps extreme coordinates at 31 instead of overflowing`() {
        assertEquals(31, distance(0, 0, 31, 0))
        assertEquals(31, distance(0, 0, 31, 31))
        assertEquals(31, distance(0, 0, 32, 0))
        assertEquals(31, distance(0, 0, 100_000, 100_000))
        assertEquals(31, distance(Int.MIN_VALUE, 0, Int.MAX_VALUE, 0))
        assertEquals(31, distance(0, Int.MIN_VALUE, 0, Int.MAX_VALUE))
    }

    @Test fun `seekDirection handles extreme coordinate differences without overflow`() {
        assertEquals(2, seekDirection(Int.MIN_VALUE, 0, Int.MAX_VALUE, 0))
        assertEquals(6, seekDirection(Int.MAX_VALUE, 0, Int.MIN_VALUE, 0))
        assertEquals(4, seekDirection(0, Int.MIN_VALUE, 0, Int.MAX_VALUE))
        assertEquals(0, seekDirection(0, Int.MAX_VALUE, 0, Int.MIN_VALUE))
    }

    @Test fun `stepSquareX, stepSquareY and stepRegion traverse quadrant sub-tiles`() {
        // Region quadrants: 0=NW, 1=NE, 2=SW, 3=SE
        assertEquals(10, stepSquareX(10, r = 0, dir = 1))
        assertEquals(11, stepSquareX(10, r = 1, dir = 1))
        assertEquals(9, stepSquareX(10, r = 0, dir = 3))
        assertEquals(10, stepSquareX(10, r = 1, dir = 3))

        assertEquals(9, stepSquareY(10, r = 0, dir = 0))
        assertEquals(10, stepSquareY(10, r = 2, dir = 0))
        assertEquals(10, stepSquareY(10, r = 0, dir = 2))
        assertEquals(11, stepSquareY(10, r = 2, dir = 2))

        assertEquals(2, stepRegion(0, dir = 0))
        assertEquals(2, stepRegion(0, dir = 2))
        assertEquals(1, stepRegion(0, dir = 1))
        assertEquals(1, stepRegion(0, dir = 3))
    }

    @Test fun `stepSquareX wraps across the low and high edges`() {
        assertEquals(31, stepSquareX(0, r = 0, dir = 3))
        assertEquals(31, stepSquareX(0, r = 2, dir = 3))
        assertEquals(0, stepSquareX(31, r = 1, dir = 1))
        assertEquals(0, stepSquareX(31, r = 3, dir = 1))
    }

    @Test fun `stepSquareY switches quadrants at row two`() {
        assertEquals(9, stepSquareY(10, r = 1, dir = 0))
        assertEquals(10, stepSquareY(10, r = 3, dir = 0))
        assertEquals(10, stepSquareY(10, r = 1, dir = 2))
        assertEquals(11, stepSquareY(10, r = 3, dir = 2))
    }

    @Test fun `strafe movement types step sideways without advancing`() {
        assertEquals(9, stepX(10, fdir = 0, mtype = 4, distance = 1))
        assertEquals(10, stepY(10, fdir = 0, mtype = 4, distance = 1))
        assertEquals(11, stepX(10, fdir = 0, mtype = 6, distance = 1))
        assertEquals(10, stepY(10, fdir = 0, mtype = 6, distance = 1))
        assertEquals(11, stepX(10, fdir = 2, mtype = 4, distance = 1))
        assertEquals(10, stepY(10, fdir = 2, mtype = 4, distance = 1))
        assertEquals(9, stepX(10, fdir = 2, mtype = 6, distance = 1))
        assertEquals(10, stepY(10, fdir = 2, mtype = 6, distance = 1))
    }

    @Test fun `diagonal movement rotates with facing`() {
        assertEquals(11, stepX(10, fdir = 1, mtype = 7, distance = 1))
        assertEquals(9, stepY(10, fdir = 1, mtype = 7, distance = 1))
        assertEquals(11, stepX(10, fdir = 1, mtype = 9, distance = 1))
        assertEquals(11, stepY(10, fdir = 1, mtype = 9, distance = 1))
        assertEquals(12, stepX(10, fdir = 1, mtype = 8, distance = 1))
        assertEquals(10, stepY(10, fdir = 1, mtype = 8, distance = 1))
        assertEquals(11, stepX(10, fdir = 2, mtype = 7, distance = 1))
        assertEquals(11, stepY(10, fdir = 2, mtype = 7, distance = 1))
    }

    @Test fun `a forward-right step from facing south moves west and south`() {
        assertEquals(9, stepX(10, fdir = 2, mtype = 9, distance = 1))
        assertEquals(11, stepY(10, fdir = 2, mtype = 9, distance = 1))
    }

    @Test fun `diagonal and double-forward movement types step correctly`() {
        // Facing North (0): ML = (-1, -1), MR = (+1, -1), MM = (0, -2)
        assertEquals(9, stepX(10, fdir = 0, mtype = 7, distance = 1))
        assertEquals(9, stepY(10, fdir = 0, mtype = 7, distance = 1))
        assertEquals(11, stepX(10, fdir = 0, mtype = 9, distance = 1))
        assertEquals(9, stepY(10, fdir = 0, mtype = 9, distance = 1))
        assertEquals(10, stepX(10, fdir = 0, mtype = 8, distance = 1))
        assertEquals(8, stepY(10, fdir = 0, mtype = 8, distance = 1))
    }
}
