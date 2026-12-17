package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Font
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.decodeFont
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.jvm.JvmInline

const val J_LEFT = 0
const val J_RIGHT = 1
const val J_CENTER = 2
const val J_FILL = 3

@JvmInline
value class TextWindowId(val value: Int) {
    init {
        if (value !in 0 until COUNT) throw VmFault("text window $value is out of range")
    }

    override fun toString() = "text window $value"

    companion object {
        const val COUNT = 32
    }
}

/**
 * The 32 text windows: where each prints, in which font and colours, and where its cursor is.
 * [htab]/[vtab] are screen coordinates. [cString] reads a NUL-terminated string at a VM pointer, for `%a`.
 */
class TextWindows(private val screen: Screen, private val res: ResFile, private val cString: (Int) -> String) {
    private class Tw {
        var window = WindowId.PAGE1
        var htab = 0
        var vtab = 0
        var font: Font? = null
        var justify = J_LEFT
        val lookaside = IntArray(256) { it }
        var refreshTarget: WindowId? = null
    }

    private val tws = Array(TextWindowId.COUNT) { Tw() }

    fun reset() {
        for (i in tws.indices) tws[i] = Tw()
    }

    fun window(tw: TextWindowId, wnd: WindowId) {
        tws[tw.value].window = wnd
    }

    fun style(tw: TextWindowId, font: ResourceId, justify: Int) {
        val t = tws[tw.value]
        val f = decodeFont(resource(font))
        t.justify = justify
        t.font = f
        t.lookaside[f.background] = TRANSPARENT
    }

    fun xy(tw: TextWindowId, x: Int, y: Int) {
        tws[tw.value].htab = x
        tws[tw.value].vtab = y
    }

    fun textX(tw: TextWindowId): Int = tws[tw.value].htab

    fun textY(tw: TextWindowId): Int = tws[tw.value].vtab

    fun charWidth(tw: TextWindowId, ch: Int): Int = fontOf(tw).glyphs.getOrNull(ch and 0xFF)?.width ?: 0

    fun fontHeight(tw: TextWindowId): Int = fontOf(tw).height

    fun color(tw: TextWindowId, current: Int, new: Int) {
        if (current !in 0..255) throw VmFault("$tw has no colour $current to remap")
        tws[tw.value].lookaside[current] = new and 0xFF
    }

    /** The window to refresh after printing, or null for none. */
    fun refreshTarget(tw: TextWindowId, wnd: WindowId?) {
        tws[tw.value].refreshTarget = wnd
    }

    fun home(tw: TextWindowId) {
        val t = tws[tw.value]
        val font = fontOf(tw)
        screen.wipe(t.window, font.background)
        val pane = screen.pane(t.window)
        t.htab = pane.x0
        t.vtab = pane.y0
    }

    fun print(tw: TextWindowId, format: ResourceId, args: List<Int>) {
        sprint(tw, string(format, "print"), args)
    }

    fun sprint(tw: TextWindowId, format: String, args: List<Int>) {
        val t = tws[tw.value]
        val font = fontOf(tw)
        val text = format(tw, format, args)
        val buf = IntArray(text.length + 1) { if (it < text.length) text[it].code and 0xFF else 0 }
        Layout(t, font, screen.pane(t.window), buf).run()
        t.refreshTarget?.let { screen.refresh(t.window, it) }
    }

    /** Expands [format]; `%0`..`%9` remap colour 15 of [tw] as they are met. */
    internal fun format(tw: TextWindowId, format: String, args: List<Int>): String {
        val t = tws[tw.value]
        val out = StringBuilder()
        var next = 0
        fun arg(spec: Char): Int = args.getOrNull(next++) ?: throw VmFault("%$spec in \"$format\" has no argument")
        var i = 0
        while (i < format.length) {
            val c = format[i++]
            if (c != '%') {
                out.append(c)
                continue
            }
            if (i == format.length) break
            when (val spec = format[i++]) {
                in '0'..'9' -> t.lookaside[INK] = TEXT_COLOURS[spec - '0']
                'd' -> out.append(arg(spec))
                'u' -> out.append(arg(spec).toUInt())
                'x', 'X' -> out.append(arg(spec).toUInt().toString(16))
                's' -> out.append(string(ResourceId(arg(spec)), "%s"))
                'a' -> out.append(cString(arg(spec)))
                'c' -> out.append((arg(spec) and 0xFF).toChar())
            }
        }
        if (out.length + 1 > TEXT_BUFFER) throw VmFault("$tw text of ${out.length} bytes overflows the text buffer")
        return out.toString()
    }

    private fun fontOf(tw: TextWindowId): Font = tws[tw.value].font ?: throw VmFault("$tw has no font")

    private fun resource(id: ResourceId): ByteArray {
        if (id.value !in res) throw VmFault("$id does not exist")
        return res.bytesOf(id.value)
    }

    private fun string(id: ResourceId, what: String): String {
        val b = resource(id)
        if (b.size < 2 || b[0] != 'S'.code.toByte() || b[1] != ':'.code.toByte()) {
            throw VmFault("$what: $id is not a string resource")
        }
        val sb = StringBuilder()
        for (i in 2 until b.size) {
            val c = b[i].toInt() and 0xFF
            if (c == 0) break
            sb.append(c.toChar())
        }
        return sb.toString()
    }

    /** Word wrap and justification of one text buffer, ended by 0, into [pane]. */
    private class Layout(val t: Tw, val font: Font, val pane: Pane, val buf: IntArray) {
        private fun at(i: Int) = if (i < 0) 0 else buf[i]

        private fun width(c: Int) = font.glyphs.getOrNull(c)?.width ?: 0

        private fun widthOf(from: Int, until: Int): Int {
            var w = 0
            for (i in from until until) w += width(buf[i])
            return w
        }

        fun run() {
            var ebp = 0
            while (true) {
                val htab = t.htab
                val lineBeg = ebp
                var lineEnd = firstWordEnd(ebp)
                var edi = htab
                var esi = ebp
                while (true) {
                    val c = buf[esi]
                    if (c == 0 || c == LF) {
                        lineEnd = esi + 1
                        break
                    }
                    if (c == SPACE) lineEnd = esi
                    esi++
                    edi += width(c)
                    if (edi > pane.x1 + 1) break
                }
                val wWin = pane.x1 - htab + 1
                val wLin = widthOf(lineBeg, lineEnd)

                when (t.justify) {
                    J_LEFT -> out(lineBeg, lineEnd)
                    J_RIGHT -> right(lineBeg, lineEnd, wWin, wLin)
                    J_CENTER -> centre(lineBeg, lineEnd, wWin, wLin)
                    J_FILL -> fill(lineBeg, lineEnd, wWin, wLin)
                    else -> throw VmFault("justify ${t.justify} is not 0..3")
                }

                // An empty line past the start holds only the space at lineBeg; wrap past it.
                val last = if (lineEnd == lineBeg && lineBeg > 0) SPACE else at(lineEnd - 1)
                if (last == 0) return
                ebp = lineEnd
                if (last == LF) continue
                cout(LF)
                while (buf[ebp] == SPACE) ebp++
            }
        }

        private fun firstWordEnd(from: Int): Int {
            if (buf[from] == 0) return from
            var esi = from
            while (true) {
                val c = buf[esi++]
                if (c == 0 || c == LF) return esi
                if (c == SPACE) return esi - 1
            }
        }

        private fun out(from: Int, lineEnd: Int) {
            var i = from
            while (i < lineEnd && buf[i] != 0) cout(buf[i++])
        }

        private fun centre(lineBeg: Int, lineEnd: Int, wWin: Int, wLin: Int) {
            if (wWin.toUInt() > wLin.toUInt() && buf[lineBeg] != 0) t.htab += (wWin - wLin + 1) ushr 1
            out(lineBeg, lineEnd)
        }

        private fun right(lineBeg: Int, lineEnd: Int, wWin: Int, wLin: Int) {
            t.htab = if (wLin.toUInt() > wWin.toUInt() || buf[lineBeg] == 0) pane.x0 else pane.x1 - wLin + 1
            out(lineBeg, lineEnd)
        }

        private fun fill(lineBeg: Int, lineEnd: Int, wWin: Int, lineWidth: Int) {
            val last = at(lineEnd - 1)
            if (lineWidth.toUInt() >= wWin.toUInt() || last == 0 || last == LF) return out(lineBeg, lineEnd)
            var wLin = lineWidth
            var beg = lineBeg
            while (buf[beg] == SPACE) {
                cout(SPACE)
                wLin -= width(SPACE)
                beg++
            }
            while (buf[beg] != SPACE && buf[beg] != 0) {
                cout(buf[beg])
                wLin -= width(buf[beg])
                beg++
            }
            val pad = pane.x1 - t.htab + 1 - wLin
            var spaces = 0
            for (i in beg until lineEnd) if (buf[i] == SPACE) spaces++
            if (spaces == 0 || spaces > 0xFF) return out(beg, lineEnd)
            val dividend = pad and 0xFFFF
            val quotient = dividend / spaces
            var remainder = dividend % spaces
            if (quotient > 0xFF) throw VmFault("fill justify overflows: $dividend pixels over $spaces spaces")
            var i = beg
            while (i < lineEnd && buf[i] != 0) {
                val c = buf[i++]
                cout(c)
                if (c == SPACE) {
                    t.htab += quotient
                    if (remainder != 0) {
                        t.htab++
                        remainder--
                    }
                }
            }
        }

        private fun cout(c: Int) {
            when (c) {
                LF -> {
                    t.htab = pane.x0
                    val next = t.vtab - pane.y0 + font.height
                    if (next + font.height > pane.y1 - pane.y0) scrollUp() else t.vtab += font.height
                }
                CR -> t.htab = pane.x0
                else -> t.htab += draw(c, t.htab - pane.x0, t.vtab - pane.y0)
            }
        }

        private fun draw(c: Int, px: Int, py: Int): Int {
            val g = font.glyphs.getOrNull(c) ?: return 0
            for (row in 0 until font.height) {
                for (col in 0 until g.width) {
                    val colour = t.lookaside[g.pixels[row * g.width + col].toInt() and 0xFF]
                    if (colour != TRANSPARENT) pane.put(px + col, py + row, colour)
                }
            }
            return g.width
        }

        private fun scrollUp() {
            val h = font.height
            for (py in 0 until pane.height) {
                for (px in 0 until pane.width) {
                    if (!pane.contains(px, py)) continue
                    val from = py + h
                    pane.put(px, py, if (from < pane.height && pane.contains(px, from)) pane.read(px, from) else font.background)
                }
            }
        }
    }

    private companion object {
        const val TRANSPARENT = 255
        const val INK = 15
        const val TEXT_BUFFER = 2400
        const val LF = 10
        const val CR = 13
        const val SPACE = 32

        /** DK_GRN, LT_GRN, YEL, LT_RED, DK_RED, BLK, WHT, WHT, WHT, and WHT for `%9`. */
        val TEXT_COLOURS = intArrayOf(1, 2, 3, 4, 6, 10, 11, 11, 11, 11)
    }
}
