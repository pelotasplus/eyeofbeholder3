package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveStore
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SessionEnd {
    data object Quit : SessionEnd
    class Stopped(val reason: UnimplementedNative) : SessionEnd
    class Faulted(val fault: VmFault) : SessionEnd
}

class Session(
    private val res: ResFile,
    clock: Clock,
    private val pause: suspend () -> Unit = {},
    private val stepsPerSlice: Int = PacedBudget.DEFAULT_STEPS,
    seed: Long = 0,
    saves: SaveStore = SaveStore(),
    soundSink: SoundSink = SoundSink.Silent,
    transferFiles: Map<String, ByteArray> = emptyMap(),
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var pointerMoveVersion = 0L
    private val _frameVersion = MutableStateFlow(0L)
    val frameVersion: StateFlow<Long> = _frameVersion.asStateFlow()

    private val host = Host(
        res = res,
        clock = Clock { n ->
            syncFrame()
            clock.vblanks(n)
        },
        idle = {
            syncFrame()
            wake.receive()
        },
        seed = seed,
        saves = saves,
        soundSink = soundSink,
        transferFiles = transferFiles,
    )
    private var lastInputX = host.input.x
    private var lastInputY = host.input.y

    suspend fun run(): SessionEnd {
        val budget = PacedBudget(stepsPerSlice) {
            syncFrame()
            pause()
        }
        val natives = HostNatives(host)
        val tracking = Natives { call, name, args ->
            try {
                natives.call(call, name, args)
            } finally {
                syncFrame()
            }
        }
        return try {
            boot(res, tracking, budget = budget, onDestroyed = host::objectDestroyed)
            syncFrame()
            SessionEnd.Quit
        } catch (e: UnimplementedNative) {
            syncFrame()
            SessionEnd.Stopped(e)
        } catch (e: VmFault) {
            syncFrame()
            SessionEnd.Faulted(e)
        } finally {
            host.sound.shutdown()
        }
    }

    fun frame(): Bitmap8 = host.pointer.composite(host.screen.page1, host.input.x, host.input.y)

    fun palette(): IntArray = IntArray(Dac.COLOURS) { host.dac.argb(it) }

    fun move(x: Int, y: Int) {
        host.input.move(x, y)
        syncFrame()
        wake.trySend(Unit)
    }

    fun button(left: Boolean, right: Boolean) {
        host.input.button(left, right)
        wake.trySend(Unit)
    }

    fun key(bios: Int) {
        host.input.key(bios)
        wake.trySend(Unit)
    }

    val muted: Boolean get() = !host.sound.enabled

    fun setMuted(muted: Boolean) {
        host.sound.enabled = !muted
    }

    fun stopAudio() {
        host.sound.shutdown()
    }

    fun tick() {
        host.input.tick()
        wake.trySend(Unit)
    }

    private fun syncFrame() {
        val x = host.input.x
        val y = host.input.y
        if ((x != lastInputX || y != lastInputY) && host.pointer.visible) {
            pointerMoveVersion++
        }
        lastInputX = x
        lastInputY = y
        _frameVersion.value =
            host.screen.version + host.dac.version + host.pointer.version + pointerMoveVersion
    }
}
