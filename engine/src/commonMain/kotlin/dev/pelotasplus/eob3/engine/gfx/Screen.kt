package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.jvm.JvmInline

/** One number from the pool shared by windows and subwindows. */
@JvmInline
value class WindowId(val value: Int) {
    override fun toString() = "window $value"

    companion object {
        val PAGE1 = WindowId(0)
        val PAGE2 = WindowId(1)
        const val LIMIT = 256
        internal const val FIRST_FREE = 4
    }
}

/**
 * 8-bit pixels, row-major. [version] bumps on every write.
 * Treat [pixels] as read-only; all writes must go through [set] or [fill].
 */
class Bitmap8(val width: Int, val height: Int, val pixels: ByteArray = ByteArray(width * height)) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height) { "${width}x$height over ${pixels.size} bytes" }
    }

    var version: Long = 0
        private set

    operator fun get(x: Int, y: Int): Int {
        require(x in 0 until width && y in 0 until height) { "($x,$y) out of ${width}x$height" }
        return pixels[y * width + x].toInt() and 0xFF
    }

    operator fun set(x: Int, y: Int, colour: Int) {
        require(x in 0 until width && y in 0 until height) { "($x,$y) out of ${width}x$height" }
        pixels[y * width + x] = colour.toByte()
        version++
    }

    fun fill(colour: Int) {
        pixels.fill(colour.toByte())
        version++
    }
}

/**
 * A rectangle [x0]..[x1] × [y0]..[y1] in screen coordinates over [buffer], whose top-left pixel is the
 * screen point ([originX], [originY]). Pane-relative (px, py) is the screen point (x0 + px, y0 + py).
 */
class Pane(
    val buffer: Bitmap8,
    val originX: Int,
    val originY: Int,
    var x0: Int,
    var y0: Int,
    var x1: Int,
    var y1: Int,
) {
    val width get() = x1 - x0 + 1
    val height get() = y1 - y0 + 1

    fun contains(px: Int, py: Int): Boolean {
        if (px < 0 || py < 0) return false
        if (px.toLong() >= x1.toLong() - x0.toLong() + 1) return false
        if (py.toLong() >= y1.toLong() - y0.toLong() + 1) return false
        val bx = x0.toLong() + px - originX.toLong()
        val by = y0.toLong() + py - originY.toLong()
        return bx in 0 until buffer.width.toLong() && by in 0 until buffer.height.toLong()
    }

    fun put(px: Int, py: Int, colour: Int) {
        if (contains(px, py)) {
            buffer[(x0.toLong() + px - originX.toLong()).toInt(), (y0.toLong() + py - originY.toLong()).toInt()] = colour
        }
    }

    fun read(px: Int, py: Int): Int {
        require(contains(px, py)) { "($px,$py) is outside the pane" }
        return buffer[(x0.toLong() + px - originX.toLong()).toInt(), (y0.toLong() + py - originY.toLong()).toInt()]
    }

    internal fun visibleXRange(): IntRange? {
        val base = originX.toLong() - x0.toLong()
        val lo = maxOf(0L, base)
        val hi = minOf(x1.toLong() - x0.toLong(), base + buffer.width - 1)
        if (lo > hi || lo > Int.MAX_VALUE) return null
        return lo.toInt()..minOf(hi, Int.MAX_VALUE.toLong()).toInt()
    }

    internal fun visibleYRange(): IntRange? {
        val base = originY.toLong() - y0.toLong()
        val lo = maxOf(0L, base)
        val hi = minOf(y1.toLong() - y0.toLong(), base + buffer.height - 1)
        if (lo > hi || lo > Int.MAX_VALUE) return null
        return lo.toInt()..minOf(hi, Int.MAX_VALUE.toLong()).toInt()
    }
}

/** Two 320×200 pages and the windows and subwindows over them; page 1 is the one shown. */
class Screen {
    private val panes = arrayOfNulls<Pane>(WindowId.LIMIT)
    private val owners = IntArray(WindowId.LIMIT) { NO_OWNER }

    init {
        panes[WindowId.PAGE1.value] = Pane(Bitmap8(WIDTH, HEIGHT), 0, 0, 0, 0, WIDTH - 1, HEIGHT - 1)
        panes[WindowId.PAGE2.value] = Pane(Bitmap8(WIDTH, HEIGHT), 0, 0, 0, 0, WIDTH - 1, HEIGHT - 1)
    }

    val page1: Bitmap8 get() = pane(WindowId.PAGE1).buffer

    /** Moves on every write, wipe or refresh that lands in page 1. */
    val version: Long get() = page1.version

    fun assignWindow(owner: ObjectIndex, x1: Int, y1: Int, x2: Int, y2: Int): WindowId {
        if (x2 < x1 || y2 < y1) throw VmFault("window ($x1,$y1)-($x2,$y2) has no pixels")
        val width = x2.toLong() - x1.toLong() + 1
        val height = y2.toLong() - y1.toLong() + 1
        if (width > Int.MAX_VALUE || height > Int.MAX_VALUE || width * height > MAX_WINDOW_PIXELS.toLong()) {
            throw VmFault("window ($x1,$y1)-($x2,$y2) is too large")
        }
        val buffer = Bitmap8(width.toInt(), height.toInt())
        return claim(owner, Pane(buffer, x1, y1, x1, y1, x2, y2))
    }

    fun assignSubwindow(owner: ObjectIndex, parent: WindowId, x1: Int, y1: Int, x2: Int, y2: Int): WindowId {
        val p = pane(parent)
        if (x2 < x1 || y2 < y1) throw VmFault("window ($x1,$y1)-($x2,$y2) has no pixels")
        val width = x2.toLong() - x1.toLong() + 1
        val height = y2.toLong() - y1.toLong() + 1
        if (width > Int.MAX_VALUE || height > Int.MAX_VALUE || width * height > MAX_WINDOW_PIXELS.toLong()) {
            throw VmFault("window ($x1,$y1)-($x2,$y2) is too large")
        }
        return claim(owner, Pane(p.buffer, p.originX, p.originY, x1, y1, x2, y2))
    }

    /** Frees [id]; a free number is left as it is. */
    fun release(id: WindowId) {
        check(id)
        if (id.value < WindowId.FIRST_FREE) {
            val kind = if (id.value <= 1) "a page" else "reserved"
            throw VmFault("$id is $kind and cannot be released")
        }
        panes[id.value] = null
        owners[id.value] = NO_OWNER
    }

    fun releaseOwnedBy(owner: ObjectIndex) {
        for (i in WindowId.FIRST_FREE until WindowId.LIMIT) {
            if (panes[i] != null && owners[i] == owner.value) release(WindowId(i))
        }
    }

    fun releaseEntityWindows() {
        for (i in WindowId.FIRST_FREE until WindowId.LIMIT) {
            if (owners[i] in 0 until ObjectIndex.NUM_ENTITIES) release(WindowId(i))
        }
    }

    fun pane(id: WindowId): Pane {
        check(id)
        return panes[id.value] ?: throw VmFault("$id is not assigned")
    }

    fun paneOrNull(id: WindowId): Pane? = panes.getOrNull(id.value)

    fun wipe(id: WindowId, colour: Int) {
        val p = pane(id)
        val xs = p.visibleXRange() ?: return
        val ys = p.visibleYRange() ?: return
        for (py in ys) for (px in xs) p.put(px, py, colour)
    }

    fun reset() {
        for (i in WindowId.FIRST_FREE until WindowId.LIMIT) {
            panes[i] = null
            owners[i] = NO_OWNER
        }
        pane(WindowId.PAGE1).buffer.fill(0)
        pane(WindowId.PAGE2).buffer.fill(0)
    }

    /** Copies [src]'s pane onto [target]'s, both from their pane-relative (0,0), clipped to both. */
    fun refresh(src: WindowId, target: WindowId) {
        val from = pane(src)
        val to = pane(target)
        val xs = intersectRanges(from.visibleXRange(), to.visibleXRange()) ?: return
        val ys = intersectRanges(from.visibleYRange(), to.visibleYRange()) ?: return
        val w = xs.last - xs.first + 1
        val h = ys.last - ys.first + 1
        val copy = IntArray(w * h) { i ->
            from.read(xs.first + i % w, ys.first + i / w)
        }
        for (i in copy.indices) {
            to.put(xs.first + i % w, ys.first + i / w, copy[i])
        }
    }

    private fun intersectRanges(a: IntRange?, b: IntRange?): IntRange? {
        if (a == null || b == null) return null
        val lo = maxOf(a.first, b.first)
        val hi = minOf(a.last, b.last)
        return if (lo > hi) null else lo..hi
    }

    private fun check(id: WindowId) {
        if (id.value !in 0 until WindowId.LIMIT) throw VmFault("$id is out of range")
    }

    private fun claim(owner: ObjectIndex, pane: Pane): WindowId {
        val i = (WindowId.FIRST_FREE until WindowId.LIMIT).firstOrNull { panes[it] == null }
            ?: throw VmFault("out of windows")
        panes[i] = pane
        owners[i] = owner.value
        return WindowId(i)
    }

    companion object {
        const val WIDTH = 320
        const val HEIGHT = 200
        private const val MAX_WINDOW_PIXELS = WIDTH * HEIGHT
        private const val NO_OWNER = -1
    }
}
