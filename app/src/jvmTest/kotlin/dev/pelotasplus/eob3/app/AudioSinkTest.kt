package dev.pelotasplus.eob3.app

import kotlin.test.Test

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
}
