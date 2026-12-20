package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.gfx.Dac
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class RealCinematicsTest {
    @Test fun `every cinematic plays to its end`() = runTest {
        val cinematics = (1..4).map(::Cinematic)
        val files = cinematics.map { File("../../EOB3/${it.fileName}") }
        assumeTrue("game data not found", files.all { it.isFile })
        for ((cinematic, file) in cinematics.zip(files)) {
            val screen = Bitmap8(320, 200)
            var lasted = Duration.ZERO
            CinePlayer(Gff(file.readBytes()), screen, Dac(), wait = { lasted += it }).play(cinematic.scripts)
            assertTrue(lasted > 5.seconds, "${file.name} lasted $lasted")
            assertTrue(screen.pixels.any { it.toInt() != 0 }, "${file.name} left a black screen")
        }
    }
}
