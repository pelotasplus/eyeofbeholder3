package dev.pelotasplus.eob3.engine.audio

import dev.pelotasplus.eob3.engine.res.ResFile
import java.io.ByteArrayInputStream
import java.io.File
import javax.sound.midi.MidiSystem
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RealXmiTest {
    @Test fun `parses every XMI music resource in EYE RES`() {
        val resFile = File("../EOB3/EYE.RES")
        if (!resFile.exists()) return
        val res = ResFile(resFile.readBytes())
        var count = 0
        for (entry in res.entries()) {
            val bytes = res.bytesOf(entry.id)
            if (bytes.size >= 12 &&
                bytes[0] == 'F'.code.toByte() &&
                bytes[1] == 'O'.code.toByte() &&
                bytes[2] == 'R'.code.toByte() &&
                bytes[3] == 'M'.code.toByte() &&
                bytes[8] == 'X'.code.toByte() &&
                bytes[9] == 'D'.code.toByte() &&
                bytes[10] == 'I'.code.toByte() &&
                bytes[11] == 'R'.code.toByte()
            ) {
                val seqs = parseXmi(bytes)
                assertTrue(seqs.isNotEmpty(), "res ${entry.id} produced no XMI sequences")
                assertTrue(seqs[0].events.isNotEmpty(), "res ${entry.id} produced no MIDI events")
                val smf = assertNotNull(xmiToSmf(bytes), "res ${entry.id} failed SMF conversion")
                val midiSeq = MidiSystem.getSequence(ByteArrayInputStream(smf))
                assertTrue(midiSeq.tracks.isNotEmpty(), "res ${entry.id} SMF had no tracks")
                count++
            }
        }
        assertTrue(count >= 60, "expected at least 60 XMI resources, found $count")
    }
}
