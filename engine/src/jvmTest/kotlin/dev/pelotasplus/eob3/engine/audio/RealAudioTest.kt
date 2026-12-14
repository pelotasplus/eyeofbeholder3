package dev.pelotasplus.eob3.engine.audio

import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Session
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveStore
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RealAudioTest {
    @Test fun `booting EYE RES and loading Quick Start Party dispatches real PCM and XMI audio`() = runTest {
        val gameDir = File("../EOB3")
        val eyeRes = File(gameDir, "EYE.RES")
        if (!eyeRes.isFile) return@runTest

        val saveFiles = File(gameDir, "SAVEGAME").listFiles()
            ?.filter { it.isFile }
            ?.associate { it.name to it.readBytes() }
            .orEmpty()

        val samples = mutableListOf<ByteArray>()
        val sequences = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
                samples += pcmUnsigned8
            }

            override fun playSequence(xmi: ByteArray) {
                sequences += xmi
            }
        }

        val session = Session(
            res = ResFile(eyeRes.readBytes()),
            clock = Clock { yield() },
            pause = { yield() },
            saves = SaveStore(saveFiles),
            soundSink = sink,
        )
        val job = async { session.run() }
        repeat(40) { yield() }

        // Click Continue the Quest -> Restore Game menu
        session.move(159, 121)
        session.button(left = true, right = false)
        session.button(left = false, right = false)
        repeat(40) { yield() }

        // Click Quick Start Party -> Level 3
        session.move(70, 21)
        session.button(left = true, right = false)
        session.button(left = false, right = false)
        repeat(80) { yield() }

        // Step forward (Up arrow) -> footstep sound
        session.key(0x4800)
        repeat(8) {
            session.tick()
            repeat(10) { yield() }
        }

        job.cancel()
        job.join()

        assertTrue(samples.isNotEmpty() || sequences.isNotEmpty(), "expected real audio events from EYE.RES")
        for (xmi in sequences) {
            assertNotNull(xmiToSmf(xmi), "every played XMI sequence must convert to valid SMF")
        }
        for (pcm in samples) {
            assertTrue(pcm.isNotEmpty(), "every played PCM sample must be non-empty")
        }
    }
}
