package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import dev.pelotasplus.eob3.engine.vm.RegionKind
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.RuntimeNatives
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class AudioNativesTest {
    private val pcmA = byteArrayOf(0x80.toByte(), 0x90.toByte(), 0x70.toByte())
    private val pcmB = byteArrayOf(0x81.toByte(), 0x82.toByte())
    private val xmi = "FORM\u0000\u0000\u0000\u0004XDIR".encodeToByteArray()

    private fun script(vararg calls: Pair<String, List<Int>>): Pair<ObjectSpec, List<String>> {
        val names = calls.map { it.first }.distinct()
        val spec = Asm().run {
            val create = handler(2)
            for ((name, args) in calls) {
                op(RCRS).u16(names.indexOf(name))
                for (a in args) {
                    push()
                    op(LNGC).u32(a)
                }
                op(CALL).u8(args.size)
            }
            end()
            ObjectSpec(
                10,
                "audio_caller",
                exports = listOf("M:0" to "$create"),
                imports = names.mapIndexed { i, n -> "C:$n" to "$i" },
                body = build(),
            )
        }
        return spec to names
    }

    @Test fun `audio natives dispatch through Vm memory and SoundSink`() = runTest {
        val samples = mutableListOf<ByteArray>()
        val sequences = mutableListOf<ByteArray>()
        var stops = 0
        var sequenceStops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples += pcmUnsigned8 }
            override fun playSequence(xmi: ByteArray) { sequences += xmi }
            override fun stopSequence() { sequenceStops++ }
            override fun stopAll() { stops++ }
        }

        // First allocate a buffer on a probe VM to know its exact VmPointer address (FIRST_REGION:0)
        val extra = mapOf(60 to pcmA, 61 to pcmB, 62 to xmi)
        val (probeSpec, probeNames) = script("init_sound" to emptyList())
        val probeRes = syntheticGame(listOf(probeSpec), probeNames, extra = extra)
        val probeVm = Vm(probeRes, RuntimeNatives(HostNatives(Host(probeRes, Clock {}, {}))))
        val arrPtr = probeVm.memory.allocate(RegionKind.BUFFER, 12).raw

        val (spec, names) = script(
            "load_sound_block" to listOf(0, 8, arrPtr),
            "sound_effect" to listOf(0),
            "sound_effect" to listOf(1),
            "play_sequence" to listOf(-1, 62, -1),
            "set_sound_status" to listOf(0),
            "sound_effect" to listOf(0),
            "play_sequence" to listOf(62, -1, -1),
            "set_sound_status" to listOf(1),
            "sound_effect" to listOf(1),
            "unload_music" to emptyList(),
            "shutdown_sound" to emptyList(),
        )
        val res = syntheticGame(listOf(spec), names, extra = extra)
        val host = Host(res, Clock {}, idle = {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)))
        val arr = vm.memory.allocate(RegionKind.BUFFER, 12)
        assertEquals(arrPtr, arr.raw)
        vm.memory.setU32(arr, 60)
        vm.memory.setU32(arr + 4, 61)
        vm.memory.setU32(arr + 8, 0)

        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(3, samples.size)
        assertContentEquals(pcmA, samples[0])
        assertContentEquals(pcmB, samples[1])
        assertContentEquals(pcmB, samples[2])
        assertEquals(1, sequences.size)
        assertContentEquals(xmi, sequences[0])
        assertEquals(1, sequenceStops)
        assertEquals(2, stops)
    }
    @Test fun `beep native dispatches a sample and respects sound status`() = runTest {
        val samples = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples += pcmUnsigned8 }
        }
        val (spec, names) = script(
            "set_sound_status" to listOf(1),
            "beep" to emptyList(),
            "set_sound_status" to listOf(0),
            "beep" to emptyList(),
        )
        val res = syntheticGame(listOf(spec), names)
        val host = Host(res, Clock {}, idle = {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)))
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
        assertEquals(1, samples.size)
        assertEquals(true, samples[0].isNotEmpty())
    }

    @Test fun `sound_effect on an unloaded slot is silent`() = runTest {
        val samples = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { samples += pcmUnsigned8 }
        }
        val extra = mapOf(60 to pcmA)
        val (probeSpec, probeNames) = script("init_sound" to emptyList())
        val probeRes = syntheticGame(listOf(probeSpec), probeNames, extra = extra)
        val probeVm = Vm(probeRes, RuntimeNatives(HostNatives(Host(probeRes, Clock {}, {}))))
        val arrPtr = probeVm.memory.allocate(RegionKind.BUFFER, 8).raw
        val (spec, names) = script(
            "load_sound_block" to listOf(0, 8, arrPtr),
            "sound_effect" to listOf(42),
            "sound_effect" to listOf(0),
        )
        val res = syntheticGame(listOf(spec), names, extra = extra)
        val host = Host(res, Clock {}, {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)))
        val arr = vm.memory.allocate(RegionKind.BUFFER, 8)
        assertEquals(arrPtr, arr.raw)
        vm.memory.setU32(arr, 60)
        vm.memory.setU32(arr + 4, 0)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
        assertEquals(1, samples.size)
        assertContentEquals(pcmA, samples[0])
    }
}
