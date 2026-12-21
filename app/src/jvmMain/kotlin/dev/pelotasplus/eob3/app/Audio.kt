package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.audio.xmiToSmf
import java.io.ByteArrayInputStream
import java.util.Collections
import javax.sound.midi.MidiSystem
import javax.sound.midi.Sequencer
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent

actual fun createSoundSink(): SoundSink = JvmSoundSink()

private class JvmSoundSink : SoundSink {
    private val active: MutableSet<Clip> = Collections.synchronizedSet(mutableSetOf())
    private val midiLock = Any()
    private var sequencer: Sequencer? = null

    override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
        if (pcmUnsigned8.isEmpty()) return
        runCatching {
            // 8-bit Clips crackle at the end on macOS; 16-bit with a short silent tail doesn't.
            val pcm = pcm8ToPcm16(pcmUnsigned8, silenceSamples = sampleRate / 20)
            val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
            val clip = AudioSystem.getClip()
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP) {
                    active.remove(clip)
                    runCatching { clip.close() }
                }
            }
            clip.open(format, pcm, 0, pcm.size)
            active.add(clip)
            clip.start()
        }
    }

    override fun playSequence(xmi: ByteArray) {
        val smf = xmiToSmf(xmi) ?: return
        synchronized(midiLock) {
            runCatching {
                val seq = sequencer?.takeIf { it.isOpen } ?: MidiSystem.getSequencer().also {
                    it.open()
                    sequencer = it
                }
                if (seq.isRunning) seq.stop()
                seq.sequence = MidiSystem.getSequence(ByteArrayInputStream(smf))
                seq.loopCount = Sequencer.LOOP_CONTINUOUSLY
                seq.start()
            }
        }
    }

    override fun stopSequence() {
        synchronized(midiLock) {
            val seq = sequencer
            sequencer = null
            if (seq != null) {
                runCatching {
                    if (seq.isRunning) seq.stop()
                    seq.close()
                }
            }
        }
    }

    override fun stopAll() {
        val snapshot = synchronized(active) { active.toList().also { active.clear() } }
        for (clip in snapshot) {
            runCatching {
                clip.stop()
                clip.close()
            }
        }
        stopSequence()
    }
}

/** Unsigned 8-bit PCM as signed 16-bit little-endian, followed by [silenceSamples] of silence. */
internal fun pcm8ToPcm16(pcmUnsigned8: ByteArray, silenceSamples: Int): ByteArray {
    val out = ByteArray((pcmUnsigned8.size + silenceSamples) * 2)
    for (i in pcmUnsigned8.indices) {
        out[2 * i + 1] = ((pcmUnsigned8[i].toInt() and 0xFF) - 128).toByte()
    }
    return out
}
