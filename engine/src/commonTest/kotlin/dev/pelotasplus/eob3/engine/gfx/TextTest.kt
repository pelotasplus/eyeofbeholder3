package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TextTest {
    private val screen = Screen()
    private val page1 = screen.page1
    private val tw = TextWindowId(3)

    /**
     * 128 glyphs of height 5. 'A' is a 3-wide frame in colour 15 with holes of 0; 'B' is 3 wide in
     * colour 7; space is 2 wide with no ink; '\n' is [newlineWidth] wide; the rest are empty.
     */
    private fun font(newlineWidth: Int = 0, spaceWidth: Int = 2): ByteArray {
        val a = intArrayOf(15, 15, 15, 15, 0, 15, 15, 15, 15, 15, 0, 15, 15, 0, 15)
        val b = intArrayOf(7, 7, 0, 7, 0, 7, 7, 7, 0, 7, 0, 7, 7, 7, 0)
        val glyphs = Array(128) { c ->
            when (c) {
                'A'.code -> Le().u16(3).bytes(*a).toByteArray()
                'B'.code -> Le().u16(3).bytes(*b).toByteArray()
                ' '.code -> Le().u16(spaceWidth).bytes(*IntArray(spaceWidth * 5)).toByteArray()
                '\n'.code -> Le().u16(newlineWidth).bytes(*IntArray(newlineWidth * 5)).toByteArray()
                else -> Le().u16(0).toByteArray()
            }
        }
        val le = Le().u16(128).u16(5).u32(0)
        repeat(256) { le.u8(it) }
        var at = 8 + 256 + 128 * 2
        for (g in glyphs) {
            le.u16(at)
            at += g.size
        }
        glyphs.forEach { le.bytes(it) }
        return le.toByteArray()
    }

    private fun string(s: String) = Le().latin1("S:").latin1(s).u8(0).toByteArray()

    private val res = ResFile(
        SyntheticRes.build(
            mapOf(
                FONT to font(),
                WIDE_NEWLINE_FONT to font(newlineWidth = 2),
                NARROW_SPACE_FONT to font(spaceWidth = 1),
                10 to string("AB"),
                11 to string("A%dB%s"),
                12 to string("A"),
                13 to Le().latin1("X:AB").u8(0).toByteArray(),
                14 to Le().latin1("S:A").u8(0).latin1("B").u8(0).toByteArray(),
                15 to Le().latin1("S:AB").toByteArray(),
                16 to Le().latin1("S:").u8(0xE9).u8(0).toByteArray(),
                17 to Le().latin1("S").toByteArray(),
            ),
        ),
    )

    private val pointers = mapOf(0x1234 to "BA")
    private val text = TextWindows(screen, res) { pointers.getValue(it) }

    private fun rows(x0: Int, y0: Int, x1: Int, y1: Int) = (y0..y1).map { y -> (x0..x1).map { x -> page1[x, y] } }

    private val glyphA = listOf(listOf(15, 15, 15), listOf(15, 0, 15), listOf(15, 15, 15), listOf(15, 0, 15), listOf(15, 0, 15))
    private val glyphB = listOf(listOf(7, 7, 0), listOf(7, 0, 7), listOf(7, 7, 0), listOf(7, 0, 7), listOf(7, 7, 0))

    private fun glyph(rows: List<List<Int>>, under: Int) = rows.map { r -> r.map { if (it == 0) under else it } }

    private fun subwindow(x1: Int, y1: Int, x2: Int, y2: Int) =
        screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, x1, y1, x2, y2)

    @Test fun `printing twice advances the cursor across calls`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(3, text.textX(tw))
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(6, text.textX(tw))
    }

    @Test fun `a string resource ends at its first NUL`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.print(tw, ResourceId(14), emptyList())
        assertEquals(glyphA, rows(0, 0, 2, 4))
        assertTrue(rows(3, 0, 5, 4).all { row -> row.all { it == 0 } })
        assertEquals(3, text.textX(tw))
    }

    @Test fun `print draws glyphs left to right from htab and advances htab`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 10, 20)
        text.print(tw, ResourceId(10), emptyList())
        assertEquals(glyphA, rows(10, 20, 12, 24))
        assertEquals(glyphB, rows(13, 20, 15, 24))
        assertEquals(16, text.textX(tw))
        assertEquals(20, text.textY(tw))
    }

    @Test fun `colour 15 remapped by text_color draws in the new colour`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 15, 3)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyph(glyphA.map { r -> r.map { if (it == 15) 3 else it } }, 0), rows(0, 0, 2, 4))
    }

    @Test fun `%0 to %9 remap colour 15 to the text colours, the last one for the whole text`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        val expected = listOf(1, 2, 3, 4, 6, 10, 11, 11, 11, 11)
        for (n in 0..9) {
            text.xy(tw, 0, 0)
            text.sprint(tw, "A%${n}A", emptyList())
            assertEquals(expected[n], page1[0, 0], "%$n")
            assertEquals(expected[n], page1[3, 0], "%$n")
        }
    }

    @Test fun `the last colour specifier remaps the whole text`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.sprint(tw, "A%0A%3A", emptyList())
        val expected = glyphA.map { row -> row.map { if (it == 15) 4 else it } }
        assertEquals(expected, rows(0, 0, 2, 4))
        assertEquals(expected, rows(3, 0, 5, 4))
        assertEquals(expected, rows(6, 0, 8, 4))
    }

    @Test fun `remapping colour 15 to itself keeps the glyph colour`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 15, 3)
        text.color(tw, 15, 15)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyphA, rows(0, 0, 2, 4))
    }

    @Test fun `the font's background colour is not drawn`() {
        screen.wipe(WindowId.PAGE1, 9)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyph(glyphA, 9), rows(0, 0, 2, 4))
    }

    @Test fun `color masks the replacement into a byte`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 15, 300)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(44, page1[0, 0])
    }

    @Test fun `color with a negative replacement makes ink transparent`() {
        screen.wipe(WindowId.PAGE1, 9)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 15, -1)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(List(5) { List(3) { 9 } }, rows(0, 0, 2, 4))
    }

    @Test fun `remapping colour 0 makes glyph holes ink`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 0, 5)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(5, page1[1, 1])
        assertEquals(15, page1[0, 0])
    }

    @Test fun `a lookaside entry of 255 is not drawn`() {
        screen.wipe(WindowId.PAGE1, 9)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.color(tw, 15, 255)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(List(5) { List(3) { 9 } }, rows(0, 0, 2, 4))
    }

    @Test fun `centre justify centres the line in the pane`() {
        // w_win = 139 - 100 + 1 = 40, w_lin = 6: htab += (40 - 6 + 1) shr 1 = 17.
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 100, 50)
        text.print(tw, ResourceId(10), emptyList())
        assertEquals(glyphA, rows(117, 50, 119, 54))
        assertEquals(glyphB, rows(120, 50, 122, 54))
        assertEquals(0, page1[116, 50])
    }

    @Test fun `centring counts the width of the character that ends the line`() {
        // Line 1 "A\n": w_lin = 3 + 2 → htab = 100 + (40 - 5 + 1) shr 1 = 118. Line 2 "B": 100 + 38 shr 1 = 119.
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(WIDE_NEWLINE_FONT), J_CENTER)
        text.xy(tw, 100, 50)
        text.sprint(tw, "A\nB", emptyList())
        assertEquals(glyphA, rows(118, 50, 120, 54))
        assertEquals(glyphB, rows(119, 55, 121, 59))
    }

    @Test fun `centring starts from htab, not from the pane's left edge`() {
        // w_win = 139 - 120 + 1 = 20, w_lin = 3: htab = 120 + (20 - 3 + 1) shr 1 = 129.
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 120, 50)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyphA, rows(129, 50, 131, 54))
    }

    @Test fun `right justify ends the line at the pane's right edge`() {
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_RIGHT)
        text.xy(tw, 100, 50)
        text.print(tw, ResourceId(10), emptyList())
        assertEquals(glyphA, rows(134, 50, 136, 54))
        assertEquals(glyphB, rows(137, 50, 139, 54))
    }

    @Test fun `right justify starts a word wider than the pane at the pane left`() {
        val w = subwindow(10, 0, 15, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_RIGHT)
        text.xy(tw, 10, 0)
        text.sprint(tw, "AAAA", emptyList())
        assertEquals(glyphA.map { it + it }, rows(10, 0, 15, 4))
        assertEquals(0, page1[16, 0])
        assertEquals(22, text.textX(tw))
    }

    @Test fun `centre justify keeps a word wider than the pane at its htab`() {
        val w = subwindow(10, 0, 15, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 13, 0)
        text.sprint(tw, "AAAA", emptyList())
        assertEquals(List(5) { List(3) { 0 } }, rows(10, 0, 12, 4))
        assertEquals(glyphA, rows(13, 0, 15, 4))
        assertEquals(0, page1[16, 0])
        assertEquals(25, text.textX(tw))
    }

    @Test fun `right justify starts the line after a leading newline at the right edge`() {
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_RIGHT)
        text.xy(tw, 10, 0)
        text.sprint(tw, "\nA", emptyList())
        assertEquals(List(5) { List(20) { 0 } }, rows(10, 0, 29, 4))
        assertEquals(glyphA, rows(27, 5, 29, 9))
    }

    @Test fun `a word that does not fit wraps to the next line`() {
        // The second "A" would fit at 18..20; its word does not.
        val w = subwindow(10, 0, 21, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 10, 0)
        text.sprint(tw, "AB AB", emptyList())
        assertEquals(glyphA, rows(10, 0, 12, 4))
        assertEquals(glyphB, rows(13, 0, 15, 4))
        assertEquals(glyphA, rows(10, 5, 12, 9))
        assertEquals(glyphB, rows(13, 5, 15, 9))
        assertEquals(List(5) { List(6) { 0 } }, rows(16, 0, 21, 4))
        assertEquals(16, text.textX(tw))
        assertEquals(5, text.textY(tw))
    }

    @Test fun `a line of one space and a word too wide wraps like a line of two spaces`() {
        val w = subwindow(10, 0, 15, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 10, 0)
        text.sprint(tw, "A\n BB", emptyList())
        assertEquals(glyphA, rows(10, 0, 12, 4))
        assertEquals(List(5) { List(6) { 0 } }, rows(10, 5, 15, 9))
        assertEquals(glyphB, rows(10, 10, 12, 14))
        assertEquals(glyphB, rows(13, 10, 15, 14))
    }

    @Test fun `fill justify spreads the spaces of every line but the last`() {
        // "A A A" fits in 20 with 7 to spare over 2 spaces: 3 each, the first one more.
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 10, 0)
        text.sprint(tw, "A A A AB", emptyList())
        assertEquals(glyphA, rows(10, 0, 12, 4))
        assertEquals(glyphA, rows(19, 0, 21, 4))
        assertEquals(glyphA, rows(27, 0, 29, 4))
        assertEquals(glyphA, rows(10, 5, 12, 9))
        assertEquals(glyphB, rows(13, 5, 15, 9))
    }

    @Test fun `fill justify faults when one space cannot absorb the padding`() {
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 0, 0)
        val err = assertFailsWith<VmFault> { text.sprint(tw, "A A " + "B".repeat(200), emptyList()) }
        assertEquals("fill justify overflows: 312 pixels over 1 spaces", err.message)
    }

    @Test fun `fill justify keeps leading spaces and spreads the gaps`() {
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 10, 0)
        text.sprint(tw, "  A A A AB", emptyList())
        assertEquals(glyphA, rows(14, 0, 16, 4))
        assertEquals(glyphA, rows(21, 0, 23, 4))
        assertEquals(glyphA, rows(27, 0, 29, 4))
    }

    @Test fun `fill justify with no spaces leaves the line flush left`() {
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 10, 0)
        text.sprint(tw, "AB", emptyList())
        assertEquals(glyphA, rows(10, 0, 12, 4))
        assertEquals(glyphB, rows(13, 0, 15, 4))
        assertEquals(16, text.textX(tw))
    }

    @Test fun `fill justify leaves more than 255 spaces without overflow`() {
        val w = subwindow(0, 0, 319, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(NARROW_SPACE_FONT), J_FILL)
        text.xy(tw, 0, 0)
        text.sprint(tw, "A" + " ".repeat(256) + "A " + "A".repeat(20), emptyList())
        assertEquals(15, page1[259, 0])
        assertEquals(0, page1[262, 0])
    }

    @Test fun `fill justify with 255 spaces still spreads them`() {
        val w = subwindow(0, 0, 319, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(NARROW_SPACE_FONT), J_FILL)
        text.xy(tw, 0, 0)
        text.sprint(tw, "A" + " ".repeat(255) + "A " + "A".repeat(20), emptyList())
        assertEquals(15, page1[317, 0])
    }

    @Test fun `fill justify does not spread a line ended by a newline`() {
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 10, 0)
        text.sprint(tw, "A A A\nA", emptyList())
        assertEquals(glyphA, rows(10, 0, 12, 4))
        assertEquals(glyphA, rows(15, 0, 17, 4))
        assertEquals(glyphA, rows(20, 0, 22, 4))
        assertEquals(glyphA, rows(10, 5, 12, 9))
    }

    @Test fun `a new line past the bottom scrolls the pane up by one line`() {
        val w = subwindow(0, 0, 19, 14)
        screen.wipe(WindowId.PAGE1, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.sprint(tw, "A\nB\nA", emptyList())
        assertEquals(glyph(glyphB, 9), rows(0, 0, 2, 4))
        assertEquals(glyph(glyphA, 9), rows(0, 5, 2, 9))
        assertEquals(List(5) { List(20) { 0 } }, rows(0, 10, 19, 14))
        assertEquals(9, page1[0, 15])
        assertEquals(5, text.textY(tw))
    }

    @Test fun `scroll in an offset subwindow moves only its own rows`() {
        val w = subwindow(10, 20, 29, 34)
        screen.wipe(WindowId.PAGE1, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 10, 20)
        text.sprint(tw, "A\nB\nA", emptyList())
        assertEquals(glyph(glyphB, 9), rows(10, 20, 12, 24))
        assertEquals(glyph(glyphA, 9), rows(10, 25, 12, 29))
        assertEquals(List(5) { List(20) { 0 } }, rows(10, 30, 29, 34))
        assertEquals(9, page1[10, 35])
        assertEquals(9, page1[9, 20])
        assertEquals(25, text.textY(tw))
    }

    @Test fun `a carriage return goes back to the pane's left edge on the same line`() {
        val w = subwindow(10, 0, 39, 19)
        screen.wipe(w, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 20, 0)
        text.sprint(tw, "B\rA", emptyList())
        assertEquals(glyph(glyphB, 9), rows(20, 0, 22, 4))
        assertEquals(glyph(glyphA, 9), rows(10, 0, 12, 4))
        assertEquals(13, text.textX(tw))
    }

    @Test fun `a string resource without a NUL reads to its end`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("AB", text.format(tw, "%s", listOf(15)))
    }

    @Test fun `format without a percent returns the literal string`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("hello", text.format(tw, "hello", emptyList()))
    }

    @Test fun `format of an empty string is empty`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("", text.format(tw, "", emptyList()))
    }

    @Test fun `colour specifiers consume no format arguments`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("42", text.format(tw, "%3%d", listOf(42)))
        assertEquals("A", text.format(tw, "%9%c", listOf('A'.code)))
    }

    @Test fun `an unknown format specifier consumes no argument`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("7", text.format(tw, "%q%d", listOf(7)))
    }

    @Test fun `a double percent specifier is dropped like other unknown specifiers`() {
        // The original engine has no literal percent output; %% is consumed and prints nothing.
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("A", text.format(tw, "%%%c", listOf('A'.code)))
        assertEquals("x", text.format(tw, "x%%", emptyList()))
    }

    @Test fun `a trailing percent is dropped`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("AB", text.format(tw, "AB%", emptyList()))
    }

    @Test fun `left-justified sprint with an empty format leaves the cursor unchanged`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 5, 6)
        text.sprint(tw, "", emptyList())
        assertEquals(5, text.textX(tw))
        assertEquals(6, text.textY(tw))
    }

    @Test fun `%d and %s format`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("A-42BAB", text.format(tw, res.string(11), listOf(-42, 10)))
    }

    @Test fun `%u %x %X %c %a format, and an unknown specifier prints nothing`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("4294967295 ff ffffffff A BA .", text.format(tw, "%u %x %X %c %a %%.", listOf(-1, 255, -1, 0x141, 0x1234)))
    }

    @Test fun `format percent s keeps high latin1 bytes`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("\u00E9", text.format(tw, "%s", listOf(16)))
    }

    @Test fun `format prints int minimum as signed and hex unsigned`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("-2147483648 80000000", text.format(tw, "%d %x", listOf(Int.MIN_VALUE, Int.MIN_VALUE)))
    }

    @Test fun `multiple percent a specifiers consume one argument each`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("BABA", text.format(tw, "%a%a", listOf(0x1234, 0x1234)))
        val err = assertFailsWith<VmFault> { text.format(tw, "%a%a", listOf(0x1234)) }
        assertEquals("%a in \"%a%a\" has no argument", err.message)
    }

    @Test fun `format percent a with an empty cString appends nothing`() {
        val empty = TextWindows(screen, res) { "" }
        empty.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("AB", empty.format(tw, "%aAB", listOf(0x99)))
    }

    @Test fun `format percent a preserves high bytes from memory`() {
        val high = TextWindows(screen, res) { "\u00E9" }
        high.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("\u00E9", high.format(tw, "%a", listOf(0x99)))
    }

    @Test fun `format percent c with a negative argument uses its low byte`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("\u00ff", text.format(tw, "%c", listOf(-1)))
    }

    @Test fun `format percent c with a value above a byte keeps its low byte`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("A", text.format(tw, "%c", listOf(0x141)))
        assertEquals("\u0080", text.format(tw, "%c", listOf(0x180)))
    }

    @Test fun `a string resource shorter than two bytes is a fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        val err = assertFailsWith<VmFault> { text.sprint(tw, "%s", listOf(17)) }
        assertEquals("%s: res 17 is not a string resource", err.message)
    }

    @Test fun `a format that is not a string resource is a fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals(
            "print: res 13 is not a string resource",
            assertFailsWith<VmFault> { text.print(tw, ResourceId(13), emptyList()) }.message,
        )
        assertEquals(
            "%s: res 13 is not a string resource",
            assertFailsWith<VmFault> { text.sprint(tw, "%s", listOf(13)) }.message,
        )
        assertEquals(
            "res 99 does not exist",
            assertFailsWith<VmFault> { text.sprint(tw, "%s", listOf(99)) }.message,
        )
        assertEquals(
            "res 99 does not exist",
            assertFailsWith<VmFault> { text.print(tw, ResourceId(99), emptyList()) }.message,
        )
    }

    @Test fun `text of 2400 bytes or more is a fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.format(tw, "B".repeat(2399), emptyList())
        assertEquals(
            "$tw text of 2400 bytes overflows the text buffer",
            assertFailsWith<VmFault> { text.format(tw, "B".repeat(2400), emptyList()) }.message,
        )
    }

    @Test fun `a missing string argument names its specifier`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        val err = assertFailsWith<VmFault> { text.format(tw, "x%s", emptyList()) }
        assertEquals("%s in \"x%s\" has no argument", err.message)
    }

    @Test fun `a missing percent a argument names its specifier`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        val err = assertFailsWith<VmFault> { text.format(tw, "%a", emptyList()) }
        assertEquals("%a in \"%a\" has no argument", err.message)
    }

    @Test fun `a missing argument is a fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        val err = assertFailsWith<VmFault> { text.format(tw, "%d %d", listOf(1)) }
        assertEquals("%d in \"%d %d\" has no argument", err.message)
    }

    @Test fun `a missing argument reports each conversion specifier`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        for (spec in listOf('d', 'u', 'x', 'X', 'c')) {
            val err = assertFailsWith<VmFault> { text.format(tw, "%$spec", emptyList()) }
            assertEquals("%$spec in \"%$spec\" has no argument", err.message, spec.toString())
        }
    }

    @Test fun `a justify value outside 0 to 3 is a fault`() {
        text.style(tw, ResourceId(FONT), 5)
        text.xy(tw, 0, 0)
        val err = assertFailsWith<VmFault> { text.print(tw, ResourceId(12), emptyList()) }
        assertEquals("justify 5 is not 0..3", err.message)
    }

    @Test fun `printing before a font is set is a fault`() {
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.print(tw, ResourceId(10), emptyList()) }.message)
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.charWidth(tw, 'A'.code) }.message)
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.fontHeight(tw) }.message)
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.home(tw) }.message)
    }

    @Test fun `text colour index bounds and a missing font resource are faults`() {
        assertEquals(
            "$tw has no colour 256 to remap",
            assertFailsWith<VmFault> { text.color(tw, 256, 0) }.message,
        )
        assertEquals(
            "$tw has no colour -1 to remap",
            assertFailsWith<VmFault> { text.color(tw, -1, 0) }.message,
        )
        val err = assertFailsWith<VmFault> { text.style(tw, ResourceId(99), J_LEFT) }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `a failed style leaves the previous font and justify intact`() {
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 100, 50)
        assertEquals(
            "res 99 does not exist",
            assertFailsWith<VmFault> { text.style(tw, ResourceId(99), J_FILL) }.message,
        )
        text.print(tw, ResourceId(10), emptyList())
        assertEquals(glyphA, rows(117, 50, 119, 54))
        assertEquals(glyphB, rows(120, 50, 122, 54))
    }

    @Test fun `restyling a window replaces its font and justification`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals(0, text.charWidth(tw, '\n'.code))
        text.style(tw, ResourceId(WIDE_NEWLINE_FONT), J_RIGHT)
        assertEquals(2, text.charWidth(tw, '\n'.code))
        val w = subwindow(100, 50, 139, 69)
        text.window(tw, w)
        text.xy(tw, 100, 50)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyphA, rows(137, 50, 139, 54))
    }

    @Test fun `charWidth and fontHeight measure the styled font`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals(3, text.charWidth(tw, 'A'.code))
        assertEquals(2, text.charWidth(tw, ' '.code))
        assertEquals(0, text.charWidth(tw, 999))
        assertEquals(5, text.fontHeight(tw))
    }

    @Test fun `charWidth masks its character index to a byte`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals(3, text.charWidth(tw, 0x100 + 'A'.code))
        assertEquals(3, text.charWidth(tw, -256 + 'A'.code))
    }

    @Test fun `centre justify starts the line after a leading newline centred`() {
        val w = subwindow(10, 0, 29, 19)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 10, 0)
        text.sprint(tw, "\nA", emptyList())
        assertEquals(List(5) { List(20) { 0 } }, rows(10, 0, 29, 4))
        assertEquals(glyphA, rows(19, 5, 21, 9))
    }

    @Test fun `text drawn to page 2 does not touch page 1`() {
        text.window(tw, WindowId.PAGE2)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.print(tw, ResourceId(12), emptyList())
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
        assertEquals(15, screen.pane(WindowId.PAGE2).buffer[0, 0])
    }

    @Test fun `home on the default window moves to the page origin`() {
        screen.wipe(WindowId.PAGE1, 9)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 30, 40)
        text.home(tw)
        assertEquals(0, text.textX(tw))
        assertEquals(0, text.textY(tw))
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
    }

    @Test fun `home on page 2 wipes only page 2`() {
        screen.wipe(WindowId.PAGE1, 9)
        screen.wipe(WindowId.PAGE2, 8)
        text.window(tw, WindowId.PAGE2)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.home(tw)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT) { 9 }, screen.page1.pixels)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.pane(WindowId.PAGE2).buffer.pixels)
        assertEquals(0, text.textX(tw))
        assertEquals(0, text.textY(tw))
    }

    @Test fun `printing into a released window is a fault`() {
        val w = subwindow(0, 0, 9, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        screen.release(w)
        val err = assertFailsWith<VmFault> { text.print(tw, ResourceId(12), emptyList()) }
        assertEquals("$w is not assigned", err.message)
    }

    @Test fun `home on a released window is a fault`() {
        val w = subwindow(0, 0, 9, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        screen.release(w)
        val err = assertFailsWith<VmFault> { text.home(tw) }
        assertEquals("$w is not assigned", err.message)
    }

    @Test fun `a refresh target that is not an assigned window is a fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.refreshTarget(tw, WindowId(99))
        val err = assertFailsWith<VmFault> { text.print(tw, ResourceId(12), emptyList()) }
        assertEquals("window 99 is not assigned", err.message)
    }

    @Test fun `a refresh target past the window pool is an out of range fault`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.refreshTarget(tw, WindowId(300))
        val err = assertFailsWith<VmFault> { text.print(tw, ResourceId(12), emptyList()) }
        assertEquals("window 300 is out of range", err.message)
    }

    @Test fun `a refresh target gets the window copied after printing`() {
        val w = screen.assignWindow(ObjectIndex(0), 0, 0, 19, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 0, 0)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(0, page1[0, 0])
        text.refreshTarget(tw, WindowId.PAGE1)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyph(glyphA, 0), rows(0, 0, 2, 4))
        assertEquals(glyph(glyphA, 0), rows(3, 0, 5, 4))
        text.refreshTarget(tw, null)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(0, page1[6, 0])
    }

    @Test fun `home wipes the pane in the font background and moves to its top-left`() {
        val w = subwindow(10, 20, 19, 29)
        screen.wipe(WindowId.PAGE1, 9)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 50, 60)
        text.home(tw)
        assertEquals(10, text.textX(tw))
        assertEquals(20, text.textY(tw))
        assertEquals(List(10) { List(10) { 0 } }, rows(10, 20, 19, 29))
        assertEquals(9, page1[9, 20])
    }

    @Test fun `reset returns text windows to their defaults`() {
        val w = subwindow(10, 20, 19, 29)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 7, 8)
        text.color(tw, 15, 3)
        text.refreshTarget(tw, WindowId.PAGE2)
        text.reset()

        assertEquals(0, text.textX(tw))
        assertEquals(0, text.textY(tw))
        assertEquals(
            "$tw has no font",
            assertFailsWith<VmFault> { text.print(tw, ResourceId(12), emptyList()) }.message,
        )
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyphA, rows(0, 0, 2, 4))
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), screen.pane(WindowId.PAGE2).buffer.pixels)
    }

    @Test fun `a fresh text window is at 0,0 on page 1`() {
        assertEquals(0, text.textX(tw))
        assertEquals(0, text.textY(tw))
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(15, page1[0, 0])
    }

    @Test fun `text_xy accepts negative coordinates and clips drawing there`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, -1, -2)
        assertEquals(-1, text.textX(tw))
        assertEquals(-2, text.textY(tw))
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(glyphA[2][1], page1[0, 0])
        assertEquals(glyphA[2][2], page1[1, 0])
        assertEquals(glyphA[3][1], page1[0, 1])
        assertEquals(glyphA[3][2], page1[1, 1])
        assertEquals(glyphA[4][1], page1[0, 2])
        assertEquals(glyphA[4][2], page1[1, 2])
        assertEquals(0, page1[0, 3])
        assertEquals(0, page1[2, 0])
    }

    @Test fun `text windows keep independent cursor positions`() {
        val other = TextWindowId(4)
        text.xy(tw, 1, 2)
        text.xy(other, 3, 4)
        assertEquals(1, text.textX(tw))
        assertEquals(3, text.textX(other))
        assertEquals(2, text.textY(tw))
        assertEquals(4, text.textY(other))
    }

    @Test fun `reset clears the cursor of every text window`() {
        text.xy(TextWindowId(0), 1, 2)
        text.xy(TextWindowId(31), 3, 4)
        text.reset()
        assertEquals(0, text.textX(TextWindowId(0)))
        assertEquals(0, text.textY(TextWindowId(0)))
        assertEquals(0, text.textX(TextWindowId(31)))
        assertEquals(0, text.textY(TextWindowId(31)))
    }

    @Test fun `text window numbers run 0 until 32`() {
        TextWindowId(0)
        TextWindowId(31)
        assertEquals(
            "text window 32 is out of range",
            assertFailsWith<VmFault> { TextWindowId(32) }.message,
        )
        assertEquals(
            "text window -1 is out of range",
            assertFailsWith<VmFault> { TextWindowId(-1) }.message,
        )
    }

    @Test fun `reset leaves text window positions at zero`() {
        text.xy(tw, 7, 8)
        text.xy(TextWindowId(1), 3, 4)
        text.reset()
        assertEquals(0, text.textX(tw))
        assertEquals(0, text.textY(tw))
        assertEquals(0, text.textX(TextWindowId(1)))
        assertEquals(0, text.textY(TextWindowId(1)))
    }

    @Test fun `text window count is 32`() {
        assertEquals(32, TextWindowId.COUNT)
    }

    @Test fun `charWidth and fontHeight fault on a window with no font`() {
        val tw = TextWindowId(0)
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.charWidth(tw, 'A'.code) }.message)
        assertEquals("$tw has no font", assertFailsWith<VmFault> { text.fontHeight(tw) }.message)
    }

    private fun ResFile.string(id: Int) = bytesOf(id).drop(2).takeWhile { it != 0.toByte() }
        .map { (it.toInt() and 0xFF).toChar() }.joinToString("")

    @Test fun `format percent u prints zero`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("0", text.format(tw, "%u", listOf(0)))
    }

    @Test fun `justify constants are zero through three`() {
        assertEquals(0, J_LEFT)
        assertEquals(1, J_RIGHT)
        assertEquals(2, J_CENTER)
        assertEquals(3, J_FILL)
    }

    @Test fun `format percent c of zero appends NUL`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals("\u0000", text.format(tw, "%c", listOf(0)))
    }

    @Test fun `sprint empty format with left justify leaves cursor`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 4, 5)
        text.sprint(tw, "", emptyList())
        assertEquals(4, text.textX(tw))
        assertEquals(5, text.textY(tw))
    }

    @Test fun `charWidth returns zero for an unknown glyph`() {
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertEquals(0, text.charWidth(tw, 200))
    }

    @Test fun `printing into a window wholly offscreen leaves the page untouched`() {
        val off = screen.assignSubwindow(ObjectIndex(0), WindowId.PAGE1, 400, 50, 409, 69)
        text.window(tw, off)
        text.style(tw, ResourceId(FONT), J_LEFT)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
        val version = page1.version
        text.home(tw)
        assertEquals(400, text.textX(tw))
        assertEquals(50, text.textY(tw))
        text.xy(tw, 400, 50)
        text.sprint(tw, "A\nB\nC", emptyList())
        assertEquals(version, page1.version)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
    }

    @Test fun `centre justify past the right edge does not overflow the cursor`() {
        val w = subwindow(100, 50, 120, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_CENTER)
        text.xy(tw, 130, 50)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
        val version = page1.version
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(133, text.textX(tw))
        assertEquals(version, page1.version)
    }

    @Test fun `fill justify past the right edge falls back to clipped output`() {
        val w = subwindow(100, 50, 120, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_FILL)
        text.xy(tw, 130, 50)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), page1.pixels)
        val version = page1.version
        text.sprint(tw, "A", emptyList())
        assertEquals(133, text.textX(tw))
        assertEquals(version, page1.version)
    }

    @Test fun `right justify past the right edge starts at the pane left`() {
        val w = subwindow(100, 50, 120, 69)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_RIGHT)
        text.xy(tw, 130, 50)
        text.print(tw, ResourceId(12), emptyList())
        assertEquals(103, text.textX(tw))
        assertEquals(glyphA, rows(100, 50, 102, 54))
    }

    @Test fun `a one-row pane scrolls clear for the next line`() {
        val w = subwindow(100, 50, 120, 50)
        text.window(tw, w)
        text.style(tw, ResourceId(FONT), J_LEFT)
        text.xy(tw, 100, 50)
        text.sprint(tw, "A\nB", emptyList())
        assertEquals(103, text.textX(tw))
        assertEquals(7, page1[100, 50])
        assertEquals(7, page1[101, 50])
        assertEquals(0, page1[102, 50])
    }

    private companion object {
        const val FONT = 5
        const val WIDE_NEWLINE_FONT = 6
        const val NARROW_SPACE_FONT = 7
    }
}
