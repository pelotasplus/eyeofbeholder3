package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Frame
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.decodeFrames
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault

class Pointer(private val res: ResFile) {
    var version: Long = 0
        private set

    private var hideCount: Int = -1
    private var table: ResourceId? = null
    private var frames: List<Frame> = emptyList()
    private var frame: Frame? = null
    private var number: Int = -1
    private var hotX: Int = 0
    private var hotY: Int = 0
    private var waitDepth: Int = 0
    private var savedNumber: Int = -1
    private var savedHotX: Int = 0
    private var savedHotY: Int = 0
    internal var waitNumber: Int = -1
        private set
    internal var waitHotX: Int = 0
        private set
    internal var waitHotY: Int = 0
        private set

    val visible: Boolean get() = hideCount >= 0 && frame != null

    fun set(table: ResourceId, number: Int, hotX: Int, hotY: Int) {
        if (waitDepth > 0) {
            savedNumber = number
            savedHotX = hotX
            savedHotY = hotY
            return
        }
        val newFrames = if (this.table != table) {
            if (table.value !in res) throw VmFault("$table does not exist")
            decodeFrames(res.bytesOf(table.value))
        } else {
            frames
        }
        val newFrame = newFrames.getOrNull(number) ?: throw VmFault("pointer frame $number out of bounds for $table")
        this.table = table
        frames = newFrames
        frame = newFrame
        this.number = number
        this.hotX = hotX
        this.hotY = hotY
        version++
    }

    fun setWait(number: Int, hotX: Int, hotY: Int) {
        if (number == -1) {
            waitNumber = -1
            return
        }
        waitNumber = number
        waitHotX = hotX
        waitHotY = hotY
    }

    fun standby() {
        if (waitNumber == -1 || table == null || frame == null) return
        val waitFrame = frames.getOrNull(waitNumber) ?: return
        waitDepth++
        if (waitDepth == 1) {
            savedNumber = number
            savedHotX = hotX
            savedHotY = hotY
            frame = waitFrame
            hotX = waitHotX
            hotY = waitHotY
            version++
        }
    }

    fun resume() {
        if (table == null || waitDepth <= 0) return
        waitDepth--
        if (waitDepth == 0) {
            frames.getOrNull(savedNumber)?.let { frame = it }
            number = savedNumber
            hotX = savedHotX
            hotY = savedHotY
            version++
        }
    }

    fun show() {
        if (hideCount != 0) {
            hideCount++
            version++
        }
    }

    fun hide() {
        hideCount--
        version++
    }

    fun reset() {
        hideCount = -1
        table = null
        frames = emptyList()
        frame = null
        number = -1
        hotX = 0
        hotY = 0
        waitDepth = 0
        savedNumber = -1
        savedHotX = 0
        savedHotY = 0
        waitNumber = -1
        waitHotX = 0
        waitHotY = 0
        version++
    }

    fun composite(page: Bitmap8, x: Int, y: Int): Bitmap8 {
        val out = Bitmap8(page.width, page.height, page.pixels.copyOf())
        val sprite = frame
        if (hideCount < 0 || sprite == null) return out
        val originX = x.toLong() - hotX.toLong()
        val originY = y.toLong() - hotY.toLong()
        for (sy in 0 until sprite.height) {
            val dy = originY + sy
            if (dy !in 0 until out.height.toLong()) continue
            val row = sy * sprite.width
            for (sx in 0 until sprite.width) {
                val idx = row + sx
                if (!sprite.present[idx]) continue
                val dx = originX + sx
                if (dx !in 0 until out.width.toLong()) continue
                out[dx.toInt(), dy.toInt()] = sprite.pixels[idx].toInt() and 0xFF
            }
        }
        return out
    }
}
