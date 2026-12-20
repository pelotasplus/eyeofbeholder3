package dev.pelotasplus.eob3.engine.audio

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.ResourceId

interface SoundSink {
    fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int = DEFAULT_SAMPLE_RATE)
    fun playSequence(xmi: ByteArray) {}
    fun stopSequence() {}
    fun stopAll() {}

    object Silent : SoundSink {
        override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) = Unit
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 11025
    }
}

class SoundBank(
    private val res: ResFile,
    private val sink: SoundSink = SoundSink.Silent,
) {
    var enabled: Boolean = true
        set(value) {
            val wasEnabled = field
            field = value
            if (wasEnabled && !value) sink.stopAll()
        }

    private val slots = mutableMapOf<Int, ResourceId>()
    private val cache = mutableMapOf<ResourceId, ByteArray>()

    fun loadBlock(first: Int, resourceIds: List<Int>) {
        for (i in resourceIds.indices) {
            val slot = first + i
            val id = resourceIds[i]
            if (id >= 0 && id in res) {
                slots[slot] = ResourceId(id)
            } else {
                slots.remove(slot)
            }
        }
    }

    fun playEffect(index: Int) {
        if (!enabled) return
        val id = slots[index] ?: return
        val pcm = cache.getOrPut(id) { res.bytesOf(id.value) }
        if (pcm.isNotEmpty()) sink.playSample(pcm)
    }

    fun playMusic(laVersion: ResourceId, adVersion: ResourceId, pcVersion: ResourceId) {
        if (!enabled) return
        val chosen = listOf(adVersion, laVersion, pcVersion).firstOrNull { it.value >= 0 && it.value in res } ?: return
        val xmi = cache.getOrPut(chosen) { res.bytesOf(chosen.value) }
        if (xmi.isNotEmpty()) sink.playSequence(xmi)
    }

    fun playSequence(xmi: ByteArray) {
        if (enabled && xmi.isNotEmpty()) sink.playSequence(xmi)
    }

    fun beep() {
        if (!enabled) return
        val rate = SoundSink.DEFAULT_SAMPLE_RATE
        val count = rate * 8 / 100
        val pcm = ByteArray(count) { i ->
            val halfCycle = (i.toLong() * 1000 * 2 / rate) % 2
            if (halfCycle == 0L) 0xFF.toByte() else 0x00
        }
        sink.playSample(pcm, rate)
    }

    fun stopMusic() {
        sink.stopSequence()
    }

    fun shutdown() {
        sink.stopAll()
    }
}
