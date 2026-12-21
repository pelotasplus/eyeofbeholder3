package dev.pelotasplus.eob3.app

import kotlin.test.Test
import kotlin.test.assertContentEquals

class AudioSinkTest {
    @Test fun `sound sink accepts empty sample, invalid sequence and repeated stop without throwing`() {
        val sink = createSoundSink()
        sink.playSample(ByteArray(0))
        sink.playSequence(ByteArray(0))
        sink.playSequence(byteArrayOf(1, 2, 3))
        sink.stopSequence()
        sink.stopSequence()
        sink.stopAll()
        sink.stopAll()
    }

    @Test fun `8-bit unsigned PCM becomes 16-bit signed little-endian with silence after it`() {
        val pcm = byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0x00, 0x81.toByte())
        assertContentEquals(
            byteArrayOf(0, 0, 0x00, 0x7F, 0x00, 0x80.toByte(), 0x00, 0x01, 0, 0, 0, 0),
            pcm8ToPcm16(pcm, silenceSamples = 2),
        )
    }
}
