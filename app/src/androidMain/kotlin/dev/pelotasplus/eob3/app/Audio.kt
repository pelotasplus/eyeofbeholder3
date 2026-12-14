package dev.pelotasplus.eob3.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.pelotasplus.eob3.engine.audio.SoundSink
import java.util.Collections

actual fun createSoundSink(): SoundSink = AndroidSoundSink()

private class AndroidSoundSink : SoundSink {
    private val active: MutableSet<AudioTrack> = Collections.synchronizedSet(mutableSetOf())

    override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
        if (pcmUnsigned8.isEmpty()) return
        runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_8BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcmUnsigned8.size)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcmUnsigned8, 0, pcmUnsigned8.size)
            track.notificationMarkerPosition = pcmUnsigned8.size
            track.setPlaybackPositionUpdateListener(
                object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack) {
                        active.remove(t)
                        runCatching {
                            t.stop()
                            t.release()
                        }
                    }

                    override fun onPeriodicNotification(t: AudioTrack) = Unit
                },
            )
            active.add(track)
            track.play()
        }
    }

    override fun stopAll() {
        val snapshot = synchronized(active) { active.toList().also { active.clear() } }
        for (track in snapshot) {
            runCatching {
                track.stop()
                track.release()
            }
        }
    }
}
