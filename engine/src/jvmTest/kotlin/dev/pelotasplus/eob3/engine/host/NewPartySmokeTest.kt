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

class NewPartySmokeTest {
    @Test fun `clicking Create New Party from title transitions cleanly without VM fault`() = runTest {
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
        val titleVersion = session.frameVersion.value
        assertTrue(titleVersion > 0)

        // Click "Create New Party" (top button on title screen)
        session.move(159, 105)
        session.button(left = true, right = false)
        session.button(left = false, right = false)
        repeat(80) { yield() }

        assertFalse(job.isCompleted, "session should still be running in character creation, not faulted/stopped")
        assertTrue(session.frameVersion.value > titleVersion, "screen should have redrawn for character creation")

        job.cancel()
        job.join()
    }
}
