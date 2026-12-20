package dev.pelotasplus.eob3.engine.cine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CinematicTest {
    @Test fun `cine exe names its cinematic by its first argument`() {
        assertEquals("FINALE.GFF", Cinematic.launchedBy(listOf("cine.exe", "CINE.EXE", " 4", "1"))?.fileName)
        assertEquals("INTRO.GFF", Cinematic.launchedBy(listOf("", "cine.exe", "1", "1"))?.fileName)
    }

    @Test fun `another program or a missing number is no cinematic`() {
        assertNull(Cinematic.launchedBy(listOf("", "aesop.exe", "4", "1")))
        assertNull(Cinematic.launchedBy(listOf("", "cine.exe")))
        assertNull(Cinematic.launchedBy(listOf("", "cine.exe", "x", "1")))
    }

    @Test fun `each cinematic runs its scripts in its own order`() {
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 6), Cinematic(1).scripts)
        assertEquals(listOf(1, 2), Cinematic(2).scripts)
        assertEquals(listOf(1, 2, 3), Cinematic(3).scripts)
        assertEquals(listOf(1, 2, 3, 4), Cinematic(4).scripts)
        assertEquals(emptyList(), Cinematic(5).scripts)
    }

    @Test fun `a number past the four cinematics has no file`() {
        assertNull(Cinematic.launchedBy(listOf("", "cine.exe", "0", "1"))?.fileName)
        assertNull(Cinematic.launchedBy(listOf("", "cine.exe", "5", "1"))?.fileName)
    }
}
