package dev.pelotasplus.eob3.app

import kotlin.test.Test

class AudioSinkTest {
    @Test fun `sound sink ignores empty sample and invalid sequence and stops safely`() {
        val sink = createSoundSink()
        sink.playSample(ByteArray(0))
        sink.playSequence(ByteArray(0))
        sink.playSequence(byteArrayOf(1, 2, 3))
        sink.stopAll()
        sink.stopAll()
    }
}
