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
            val format = AudioFormat(sampleRate.toFloat(), 8, 1, false, false)
            val clip = AudioSystem.getClip()
            clip.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP) {
                    active.remove(clip)
                    runCatching { clip.close() }
                }
            }
            clip.open(format, pcmUnsigned8, 0, pcmUnsigned8.size)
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
