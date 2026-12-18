package dev.pelotasplus.eob3.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaDataSource
import android.media.MediaPlayer
import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.audio.xmiToSmf
import java.util.Collections

actual fun createSoundSink(): SoundSink = AndroidSoundSink()

private class AndroidSoundSink : SoundSink {
    private val active: MutableSet<AudioTrack> = Collections.synchronizedSet(mutableSetOf())
    private val musicLock = Any()
    private var musicPlayer: MediaPlayer? = null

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

    override fun playSequence(xmi: ByteArray) {
        val smf = xmiToSmf(xmi) ?: return
        synchronized(musicLock) {
            stopMusicLocked()
            runCatching {
                val player = MediaPlayer()
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                player.setDataSource(ByteArrayMediaDataSource(smf))
                player.isLooping = true
                player.prepare()
                player.start()
                musicPlayer = player
            }
        }
    }

    override fun stopSequence() {
        synchronized(musicLock) { stopMusicLocked() }
    }

    override fun stopAll() {
        val snapshot = synchronized(active) { active.toList().also { active.clear() } }
        for (track in snapshot) {
            runCatching {
                track.stop()
                track.release()
            }
        }
        stopSequence()
    }

    private fun stopMusicLocked() {
        val prev = musicPlayer
        musicPlayer = null
        if (prev != null) {
            runCatching {
                if (prev.isPlaying) prev.stop()
                prev.release()
            }
        }
    }
}

private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
    override fun getSize(): Long = data.size.toLong()

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val pos = position.toInt()
        val count = minOf(size, data.size - pos)
        data.copyInto(buffer, offset, pos, pos + count)
        return count
    }

    override fun close() = Unit
}
