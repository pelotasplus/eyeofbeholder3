package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.audio.SoundBank
import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.cine.CinePlayer
import dev.pelotasplus.eob3.engine.cine.Cinematic
import dev.pelotasplus.eob3.engine.cine.Gff
import dev.pelotasplus.eob3.engine.events.EventQueue
import dev.pelotasplus.eob3.engine.events.Input
import dev.pelotasplus.eob3.engine.events.Notifications
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.gfx.FadeTables
import dev.pelotasplus.eob3.engine.gfx.Pointer
import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.TextWindows
import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.decodeFrames
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.save.SaveStore
import dev.pelotasplus.eob3.engine.world.Cartographer
import dev.pelotasplus.eob3.engine.save.TransferFile
import dev.pelotasplus.eob3.engine.vm.Memory
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.RegionKind
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.VmPointer
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

fun interface Clock {
    suspend fun vblanks(n: Int)
}

class UnimplementedNative(val name: String) : RuntimeException("native $name is not implemented yet")

class Host(
    val res: ResFile,
    val clock: Clock,
    val idle: suspend () -> Unit,
    seed: Long = 0,
    val saves: SaveStore = SaveStore(),
    soundSink: SoundSink = SoundSink.Silent,
    transferFiles: Map<String, ByteArray> = emptyMap(),
    val cartographer: Cartographer = Cartographer(),
) {
    val screen = Screen()
    val dac = Dac()
    val fades = FadeTables()
    val queue = EventQueue()
    val notifications = Notifications()
    val input = Input(queue, notifications, screen)
    val pointer = Pointer(res)
    val sound = SoundBank(res, soundSink)
    val transfer = TransferFile(transferFiles)
    val random = Random(seed)

    internal var lastGfxPage: dev.pelotasplus.eob3.engine.gfx.WindowId = dev.pelotasplus.eob3.engine.gfx.WindowId.PAGE1
    internal var lastGfxX: Int = 0
    internal var lastGfxY: Int = 0

    private var currentMemory: Memory? = null
    private val titleRegions = mutableMapOf<Memory, VmPointer>()
    private val bitmapCache = mutableMapOf<ResourceId, List<Frame>>()

    val text = TextWindows(screen, res) { ptr ->
        val mem = currentMemory ?: throw VmFault("cString outside a native call")
        mem.cString(VmPointer(ptr))
    }

    internal fun resource(id: ResourceId): ByteArray =
        if (id.value in res) res.bytesOf(id.value) else throw VmFault("$id does not exist")

    internal fun framesOf(table: ResourceId): List<Frame> =
        bitmapCache.getOrPut(table) { decodeFrames(resource(table)) }

    internal inline fun <T> withMemory(memory: Memory, block: () -> T): T {
        val prev = currentMemory
        currentMemory = memory
        try {
            return block()
        } finally {
            currentMemory = prev
        }
    }

    private fun titleRegion(memory: Memory): VmPointer? = titleRegions[memory]

    private fun ensureTitleRegion(memory: Memory): VmPointer =
        titleRegion(memory) ?: memory.allocate(RegionKind.BUFFER, SaveSlot.NUM_SAVEGAMES * TITLE_STRIDE).also {
            titleRegions[memory] = it
            for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
                writeSaveTitle(memory, it + slot * TITLE_STRIDE, saves.title(SaveSlot(slot)))
            }
        }

    private fun writeSaveTitle(memory: Memory, ptr: VmPointer, title: String) {
        val len = minOf(title.length, SaveSlot.MAX_TITLE_LEN)
        // SaveStore.setTitle guarantees latin1, so each character is one byte.
        for (i in 0 until len) memory.setU8(ptr + i, title[i].code and 0xFF)
        memory.setU8(ptr + len, 0)
    }

    private fun readSaveTitle(memory: Memory, ptr: VmPointer): String {
        val chars = StringBuilder()
        for (i in 0 until SaveSlot.MAX_TITLE_LEN) {
            val b = memory.u8(ptr + i)
            if (b == 0) break
            chars.append(b.toChar())
        }
        return chars.toString()
    }

    internal fun saveTitlePointer(memory: Memory, slot: SaveSlot): VmPointer =
        ensureTitleRegion(memory) + slot.value * TITLE_STRIDE

    internal fun refreshSaveTitles(memory: Memory) {
        val base = titleRegion(memory) ?: return
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            writeSaveTitle(memory, base + slot * TITLE_STRIDE, saves.title(SaveSlot(slot)))
        }
    }

    internal fun captureSaveTitles(memory: Memory) {
        val base = titleRegion(memory) ?: return
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            saves.setTitle(SaveSlot(slot), readSaveTitle(memory, base + slot * TITLE_STRIDE))
        }
    }

    internal fun setSaveTitle(memory: Memory, slot: SaveSlot, title: String) {
        saves.setTitle(slot, title)
        titleRegion(memory)?.let { writeSaveTitle(memory, it + slot.value * TITLE_STRIDE, title) }
    }

    /**
     * Plays the cinematic [command] launches, read through [files] by its file name; a missing file
     * is skipped. [skip] is asked every vblank.
     */
    suspend fun playLaunched(command: List<String>, files: suspend (String) -> ByteArray?, skip: () -> Boolean) {
        val cinematic = Cinematic.launchedBy(command) ?: return
        val bytes = cinematic.fileName?.let { files(it) } ?: return
        var owed = Duration.ZERO
        val wait: suspend (Duration) -> Unit = { time ->
            owed += time
            while (owed >= VBLANK && !skip()) {
                clock.vblanks(1)
                owed -= VBLANK
            }
        }
        try {
            CinePlayer(Gff(bytes), screen.page1, dac, wait, sound::playSequence, skip).play(cinematic.scripts)
        } finally {
            sound.stopMusic()
            queue.flushInput()
        }
    }

    fun objectDestroyed(index: ObjectIndex) {
        notifications.cancelAll(index)
        screen.releaseOwnedBy(index)
    }

    private companion object {
        const val TITLE_STRIDE = SaveSlot.MAX_TITLE_LEN + 1

        /** The VGA's 70 Hz refresh, which [Clock.vblanks] counts. */
        val VBLANK = (1.0 / 70).seconds
    }
}
