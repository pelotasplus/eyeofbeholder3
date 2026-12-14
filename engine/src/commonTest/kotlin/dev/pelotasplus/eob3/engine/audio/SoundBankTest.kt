package dev.pelotasplus.eob3.engine.audio

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.vm.ResourceId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SoundBankTest {
    private val pcm = byteArrayOf(0x80.toByte(), 0x90.toByte(), 0x70.toByte())
    private val xmi = "FORM\u0000\u0000\u0000\u0004XDIR".encodeToByteArray()
    private val res = ResFile(SyntheticRes.build(mapOf(10 to pcm, 20 to xmi)))

    @Test fun `loadBlock and playEffect dispatch PCM bytes to SoundSink`() {
        val played = mutableListOf<Pair<ByteArray, Int>>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
                played += pcmUnsigned8 to sampleRate
            }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(0, listOf(10, -1))
        bank.playEffect(0)
        bank.playEffect(1)

        assertEquals(1, played.size)
        assertContentEquals(pcm, played[0].first)
        assertEquals(11025, played[0].second)
    }

    @Test fun `setStatus(0) mutes effects and sequences until re-enabled`() {
        var samples = 0
        var sequences = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples++ }
            override fun playSequence(xmi: ByteArray) { sequences++ }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(0, listOf(10))
        bank.enabled = false
        bank.playEffect(0)
        bank.playMusic(ResourceId(20), ResourceId(-1), ResourceId(-1))
        assertEquals(0, samples)
        assertEquals(0, sequences)

        bank.enabled = true
        bank.playEffect(0)
        bank.playMusic(ResourceId(20), ResourceId(-1), ResourceId(-1))
        assertEquals(1, samples)
        assertEquals(1, sequences)
    }

    @Test fun `shutdown stops playback on SoundSink`() {
        var stopped = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stopped++ }
        }
        val bank = SoundBank(res, sink)
        bank.shutdown()
        assertEquals(1, stopped)
    }
}
