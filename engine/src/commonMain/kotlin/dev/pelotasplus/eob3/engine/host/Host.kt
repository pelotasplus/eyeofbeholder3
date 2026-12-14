package dev.pelotasplus.eob3.engine.host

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
import dev.pelotasplus.eob3.engine.vm.Memory
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.VmPointer
import kotlin.random.Random

fun interface Clock {
    suspend fun vblanks(n: Int)
}

class UnimplementedNative(val name: String) : RuntimeException("native $name is not implemented yet")

class Host(
    val res: ResFile,
    val clock: Clock,
    val idle: suspend () -> Unit,
    seed: Long = 0,
) {
    val screen = Screen()
    val dac = Dac()
    val fades = FadeTables()
    val queue = EventQueue()
    val notifications = Notifications()
    val input = Input(queue, notifications, screen)
    val pointer = Pointer(res)
    val random = Random(seed)

    private var currentMemory: Memory? = null
    private val bitmapCache = mutableMapOf<ResourceId, List<Frame>>()

    val text = TextWindows(screen, res) { ptr ->
        val mem = currentMemory ?: throw VmFault("cString outside a native call")
        mem.cString(VmPointer(ptr))
    }

    internal fun framesOf(table: ResourceId): List<Frame> =
        bitmapCache.getOrPut(table) { decodeFrames(res.bytesOf(table.value)) }

    internal inline fun <T> withMemory(memory: Memory, block: () -> T): T {
        val prev = currentMemory
        currentMemory = memory
        try {
            return block()
        } finally {
            currentMemory = prev
        }
    }

    fun objectDestroyed(index: ObjectIndex) {
        notifications.cancelAll(index)
        screen.releaseOwnedBy(index)
    }
}
