package dev.pelotasplus.eob3.engine.audio

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.vm.ResourceId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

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
        // AESOP modsnd32: sample_rate = 131 (SB time constant), "Eye III sound samples at 8.000 kHz"
        assertEquals(8000, played[0].second)
    }

    @Test fun `beep emits a short square wave only when sound is enabled`() {
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val bank = SoundBank(res, sink)
        bank.beep()
        assertEquals(1, played.size)
        assertTrue(played[0].isNotEmpty())
        assertTrue(played[0].any { it == 0xFF.toByte() })
        assertTrue(played[0].any { it == 0x00.toByte() })
        bank.enabled = false
        bank.beep()
        assertEquals(1, played.size)
    }

    @Test fun `disabling sound stops the active sequence and samples`() {
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun stopAll() { stops++ }
        }
        val bank = SoundBank(res, sink)
        bank.playMusic(ResourceId(20), ResourceId(-1), ResourceId(-1))
        bank.enabled = false
        assertEquals(1, stops)
        bank.enabled = false
        assertEquals(1, stops)
        bank.enabled = true
        assertEquals(1, stops)
        bank.enabled = false
        assertEquals(2, stops)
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

    @Test fun `empty PCM and sequence resources are not dispatched`() {
        var samples = 0
        var sequences = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples++ }
            override fun playSequence(xmi: ByteArray) { sequences++ }
        }
        val emptyRes = ResFile(SyntheticRes.build(mapOf(10 to ByteArray(0), 20 to ByteArray(0))))
        val bank = SoundBank(emptyRes, sink)
        bank.loadBlock(0, listOf(10))
        bank.playEffect(0)
        bank.playMusic(ResourceId(-1), ResourceId(-1), ResourceId(20))
        assertEquals(0, samples)
        assertEquals(0, sequences)
    }

    @Test fun `loadBlock fills consecutive slots from a list`() {
        val other = byteArrayOf(1, 2)
        val res = ResFile(SyntheticRes.build(mapOf(10 to pcm, 11 to other)))
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(2, listOf(10, 11))
        bank.playEffect(1)
        bank.playEffect(2)
        bank.playEffect(3)
        bank.playEffect(4)
        assertEquals(2, played.size)
        assertContentEquals(pcm, played[0])
        assertContentEquals(other, played[1])
    }

    @Test fun `playEffect caches resource bytes after the first play`() {
        val bytes = SyntheticRes.build(mapOf(10 to pcm))
        val bankRes = ResFile(bytes)
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val bank = SoundBank(bankRes, sink)
        bank.loadBlock(0, listOf(10))
        bank.playEffect(0)
        bytes[bankRes.entries().single { it.id == 10 }.offset + 12] = 0
        bank.playEffect(0)
        assertEquals(2, played.size)
        assertContentEquals(pcm, played[1])
    }

    @Test fun `playMusic caches the sequence bytes`() {
        val bytes = SyntheticRes.build(mapOf(20 to xmi))
        val bankRes = ResFile(bytes)
        val sequences = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun playSequence(xmi: ByteArray) { sequences += xmi }
        }
        val bank = SoundBank(bankRes, sink)
        bank.playMusic(ResourceId(-1), ResourceId(-1), ResourceId(20))
        bytes[bankRes.entries().single { it.id == 20 }.offset + 12] = 0
        bank.playMusic(ResourceId(-1), ResourceId(-1), ResourceId(20))
        assertEquals(2, sequences.size)
        assertContentEquals(xmi, sequences[0])
        assertContentEquals(xmi, sequences[1])
        assertSame(sequences[0], sequences[1])
    }

    @Test fun `two slots loading the same resource share its cached bytes`() {
        val bytes = SyntheticRes.build(mapOf(10 to pcm))
        val bankRes = ResFile(bytes)
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val bank = SoundBank(bankRes, sink)
        bank.loadBlock(0, listOf(10))
        bank.loadBlock(1, listOf(10))
        bank.playEffect(0)
        // Guard only: corrupts the payload if ResFile reads the caller's bytes in place; assertSame is the real check.
        bytes[bankRes.entries().single { it.id == 10 }.offset + 12] = 0
        bank.playEffect(1)
        assertEquals(2, played.size)
        assertContentEquals(pcm, played[1])
        assertSame(played[0], played[1])
    }

    @Test fun `loadBlock with an empty list leaves loaded slots`() {
        var samples = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples++ }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(0, listOf(10))
        bank.loadBlock(0, emptyList())
        bank.playEffect(0)
        assertEquals(1, samples)
    }

    @Test fun `loadBlock clears a slot when its resource id is missing`() {
        var samples = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples++ }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(0, listOf(10))
        bank.playEffect(0)
        bank.loadBlock(0, listOf(99))
        bank.playEffect(0)
        assertEquals(1, samples)
    }

    @Test fun `loadBlock clears only the missing slot and keeps its neighbour`() {
        val other = byteArrayOf(1, 2)
        val res = ResFile(SyntheticRes.build(mapOf(10 to pcm, 11 to other)))
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(0, listOf(10, 11))
        bank.playEffect(0)
        assertEquals(1, played.size)
        assertContentEquals(pcm, played[0])
        bank.loadBlock(0, listOf(-1, 11))
        bank.playEffect(0)
        bank.playEffect(1)
        assertEquals(2, played.size)
        assertContentEquals(other, played[1])
    }

    @Test fun `loadBlock starts filling slots at its first index`() {
        var samples = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples++ }
        }
        val bank = SoundBank(res, sink)
        bank.loadBlock(5, listOf(10))
        bank.playEffect(0)
        assertEquals(0, samples)
        bank.playEffect(5)
        assertEquals(1, samples)
    }

    @Test fun `stopMusic stops only the sequence and leaves samples playing`() {
        var sequenceStops = 0
        var allStops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
            override fun playSequence(xmi: ByteArray) = Unit
            override fun stopSequence() { sequenceStops++ }
            override fun stopAll() { allStops++ }
        }
        val bank = SoundBank(res, sink)
        bank.stopMusic()
        assertEquals(1, sequenceStops)
        assertEquals(0, allStops)
        bank.shutdown()
        assertEquals(1, sequenceStops)
        assertEquals(1, allStops)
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

    @Test fun `overwriting a slot with -1 clears it and playMusic prefers ad over la over pc`() {
        val xmiAd = "FORM\u0000\u0000\u0000\u0004AD01".encodeToByteArray()
        val xmiLa = "FORM\u0000\u0000\u0000\u0004LA01".encodeToByteArray()
        val xmiPc = "FORM\u0000\u0000\u0000\u0004PC01".encodeToByteArray()
        val multiRes = ResFile(SyntheticRes.build(mapOf(10 to pcm, 20 to xmiLa, 21 to xmiAd, 22 to xmiPc)))
        val playedSamples = mutableListOf<ByteArray>()
        val playedSeqs = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { playedSamples += pcmUnsigned8 }
            override fun playSequence(xmi: ByteArray) { playedSeqs += xmi }
        }
        val bank = SoundBank(multiRes, sink)
        bank.loadBlock(0, listOf(10))
        bank.playEffect(0)
        bank.loadBlock(0, listOf(-1))
        bank.playEffect(0)
        bank.playEffect(99)
        assertEquals(1, playedSamples.size)

        bank.playMusic(ResourceId(20), ResourceId(21), ResourceId(22))
        bank.playMusic(ResourceId(20), ResourceId(-1), ResourceId(22))
        bank.playMusic(ResourceId(-1), ResourceId(-1), ResourceId(22))
        bank.playMusic(ResourceId(99), ResourceId(98), ResourceId(-1))
        assertEquals(3, playedSeqs.size)
        assertContentEquals(xmiAd, playedSeqs[0])
        assertContentEquals(xmiLa, playedSeqs[1])
        assertContentEquals(xmiPc, playedSeqs[2])
    }
}
