package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveStore
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameplaySmokeTest {
    @Test fun `Quick Start Party can walk, turn, open and close Camp cleanly`() = runTest {
        val gameDir = File("../EOB3")
        val eyeRes = File(gameDir, "EYE.RES")
        if (!eyeRes.isFile) return@runTest

        val saveFiles = File(gameDir, "SAVEGAME").listFiles()
            ?.filter { it.isFile }
            ?.associate { it.name to it.readBytes() }
            .orEmpty()

        val session = Session(
            res = ResFile(eyeRes.readBytes()),
            clock = Clock { yield() },
            pause = { yield() },
            saves = SaveStore(saveFiles),
        )
        val job = async { session.run() }
        repeat(40) { yield() }

        // Continue -> Quick Start Party
        session.move(159, 121)
        session.button(left = true, right = false)
        session.button(left = false, right = false)
        repeat(40) { yield() }
        session.move(70, 21)
        session.button(left = true, right = false)
        session.button(left = false, right = false)
        repeat(80) { yield() }
        val loadedVer = session.frameVersion.value

        // Step forward, turn right, turn left, step back
        for (bios in listOf(0x4800, 0x4900, 0x4700, 0x5000)) {
            session.key(bios)
            repeat(6) {
                session.tick()
                repeat(10) { yield() }
            }
        }
        val movedVer = session.frameVersion.value
        assertTrue(movedVer > loadedVer, "movement should redraw dungeon view")

        // Open Camp ('c' = 0x2E63) then close with Escape (0x011B)
        session.key(0x2E63)
        repeat(6) {
            session.tick()
            repeat(10) { yield() }
        }
        val campVer = session.frameVersion.value
        assertTrue(campVer > movedVer, "opening Camp should redraw screen")

        session.key(0x011B)
        repeat(6) {
            session.tick()
            repeat(10) { yield() }
        }
        assertFalse(job.isCompleted, "session should stay alive after movement and Camp toggle")

        job.cancel()
        job.join()
    }
}
