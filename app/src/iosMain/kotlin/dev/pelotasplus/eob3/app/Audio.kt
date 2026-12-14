@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.audio.SoundSink
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayerNode

actual fun createSoundSink(): SoundSink = IosSoundSink()

private class IosSoundSink : SoundSink {
    private val engine = AVAudioEngine()
    private val player = AVAudioPlayerNode()
    private var attachedRate: Int = 0

    override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
        if (pcmUnsigned8.isEmpty()) return
        runCatching {
            val format = AVAudioFormat(standardFormatWithSampleRate = sampleRate.toDouble(), channels = 1u)
            if (attachedRate != sampleRate) {
                if (attachedRate != 0) {
                    player.stop()
                    engine.stop()
                    engine.detachNode(player)
                }
                engine.attachNode(player)
                engine.connect(player, to = engine.mainMixerNode, format = format)
                attachedRate = sampleRate
            }
            if (!engine.running) {
                engine.startAndReturnError(null)
            }
            val frameCount = pcmUnsigned8.size.toUInt()
            val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = frameCount)
            buffer.frameLength = frameCount
            val channel = buffer.floatChannelData?.get(0) ?: return
            for (i in pcmUnsigned8.indices) {
                channel[i] = ((pcmUnsigned8[i].toInt() and 0xFF) - 128) / 128f
            }
            player.scheduleBuffer(buffer, completionHandler = null)
            if (!player.playing) {
                player.play()
            }
        }
    }

    override fun stopAll() {
        runCatching {
            if (attachedRate != 0) {
                player.stop()
                engine.stop()
            }
        }
    }
}
