package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.audio.SoundSink
import kotlin.concurrent.Volatile
import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveStore
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.boot
import dev.pelotasplus.eob3.engine.world.Cartographer
import dev.pelotasplus.eob3.engine.world.DungeonMap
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
    private val cinematics: suspend (fileName: String) -> ByteArray? = { null },
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var playingCinematic = false
    @Volatile private var skipRequested = false
    private var pointerMoveVersion = 0L
    private var vm: Vm? = null
    private val cartographer = Cartographer()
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
            vm = call.vm
            try {
                natives.call(call, name, args)
            } finally {
                syncFrame()
            }
        }
        return try {
            boot(res, tracking, budget = budget, onDestroyed = host::objectDestroyed, onLaunch = ::play)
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

    private suspend fun play(command: List<String>) {
        playingCinematic = true
        skipRequested = false
        try {
            host.playLaunched(command, cinematics) { skipRequested }
        } finally {
            playingCinematic = false
            syncFrame()
        }
    }

    fun frame(): Bitmap8 =
        if (playingCinematic) host.screen.page1 else host.pointer.composite(host.screen.page1, host.input.x, host.input.y)

    fun dungeonMap(): DungeonMap? = if (playingCinematic) null else vm?.let(cartographer::map)

    fun palette(): IntArray = IntArray(Dac.COLOURS) { host.dac.argb(it) }

    fun move(x: Int, y: Int) {
        host.input.move(x, y)
        syncFrame()
        wake.trySend(Unit)
    }

    fun button(left: Boolean, right: Boolean) {
        if (playingCinematic && (left || right)) skipRequested = true
        host.input.button(left, right)
        wake.trySend(Unit)
    }

    fun key(bios: Int) {
        if (playingCinematic) skipRequested = true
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
        val version = host.screen.version + host.dac.version + host.pointer.version + pointerMoveVersion
        if (version == _frameVersion.value) return
        vm?.let(cartographer::follow)
        _frameVersion.value = version
    }
}
