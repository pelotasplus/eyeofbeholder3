package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.save.mapBinName
import dev.pelotasplus.eob3.engine.world.Cartographer
import dev.pelotasplus.eob3.engine.world.Square
import dev.pelotasplus.eob3.engine.world.mapFile
import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.gfx.FadeTables
import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.TextWindowId
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.save.FIRST_ITEM
import dev.pelotasplus.eob3.engine.save.FIRST_LVL_OBJ
import dev.pelotasplus.eob3.engine.save.ITM_TMP_NAME
import dev.pelotasplus.eob3.engine.save.LAST_ITEM
import dev.pelotasplus.eob3.engine.save.LAST_LVL_OBJ
import dev.pelotasplus.eob3.engine.save.NUM_LEVELS
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.save.SaveStore
import dev.pelotasplus.eob3.engine.save.itemsBinName
import dev.pelotasplus.eob3.engine.save.lvlBinName
import dev.pelotasplus.eob3.engine.save.lvlTmpName
import dev.pelotasplus.eob3.engine.save.saveRange
import dev.pelotasplus.eob3.engine.vm.Asm
import dev.pelotasplus.eob3.engine.vm.Memory
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.Opcode.*
import dev.pelotasplus.eob3.engine.vm.RegionKind
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.RuntimeNatives
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.VmPointer
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HostNativesTest {
    private fun font(): ByteArray {
        val a = intArrayOf(15, 15, 15, 15, 0, 15, 15, 15, 15, 15, 0, 15, 15, 0, 15)
        val glyphs = Array(128) { c ->
            if (c == 'A'.code) Le().u16(3).bytes(*a).toByteArray() else Le().u16(0).toByteArray()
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

    private fun palette(count: Int, fades: Int): ByteArray {
        val header = 26
        val le = Le().u16(count).u16(header)
        repeat(fades) { f -> le.u16(header + count * 3 + f * count) }
        repeat(count) { i -> le.u8(i and 63).u8(i and 63).u8(i and 63) }
        repeat(fades) { repeat(count) { i -> le.u8(i xor 1) } }
        return le.toByteArray()
    }

    private fun pointerShape(): ByteArray {
        val frame = Le()
            .u16(1).u16(1)
            .u8(0).u16(0 or 0x8000).u8(1).u8(2).u8(0).u8(7)
            .u8(0xFF)
            .toByteArray()
        val total = 10 + frame.size
        return Le().u32(total.toLong()).u16(1).u32(10L).bytes(frame).toByteArray()
    }

    private fun twoFrameBitmap(): ByteArray {
        val frame0 = Le().u16(2).u16(2)
            .u8(0).u16(0x8000).u8(2).u8(3).bytes(0x02, 1, 2)
            .u8(1).u16(0x8000).u8(2).u8(3).bytes(0x02, 3, 4)
            .u8(0xFF)
            .toByteArray()
        val frame1 = Le().u16(1).u16(1)
            .u8(0).u16(0x8000).u8(1).u8(2).bytes(0x01, 9)
            .u8(0xFF)
            .toByteArray()
        val total = 14 + frame0.size + frame1.size
        return Le().u32(total.toLong()).u16(2).u32(14L).u32((14 + frame0.size).toLong())
            .bytes(frame0).bytes(frame1).toByteArray()
    }

    private fun extraRes(): Map<Int, ByteArray> = mapOf(
        50 to font(),
        51 to Le().latin1("S:A").u8(0).toByteArray(),
        52 to palette(256, 11),
        53 to palette(32, 11),
        54 to pointerShape(),
        55 to twoFrameBitmap(),
        56 to Le().latin1("S:%c").u8(0).toByteArray(),
        57 to palette(80, 11),
    )

    private fun callScript(specId: Int, nativeName: String, args: List<Int>): ObjectSpec = Asm().run {
        val create = handler(2)
        op(RCRS).u16(0)
        for (a in args) {
            push()
            op(LNGC).u32(a)
        }
        op(CALL).u8(args.size)
        end()
        ObjectSpec(
            specId,
            "caller$specId",
            exports = listOf("M:0" to "$create"),
            imports = listOf("C:$nativeName" to "0"),
            body = build(),
        )
    }

    private fun gameWith(specs: List<ObjectSpec>, natives: List<String>): ResFile =
        syntheticGame(specs, natives, extra = extraRes())

    @Test fun `assign_subwindow answers the window number`() = runTest {
        val res = gameWith(listOf(callScript(10, "assign_subwindow", listOf(1, 0, 10, 20, 30, 40))), listOf("assign_subwindow"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        assertEquals(4, vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()))
        val pane = host.screen.pane(WindowId(4))
        assertEquals(10, pane.x0)
        assertEquals(40, pane.y1)
    }

    @Test fun `assign_window answers the window number with a sized pane`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val win = vm.callNative("assign_window", listOf(5, 10, 20, 30, 40), Vm.STACK_SIZE)
        assertEquals(4, win)
        val pane = host.screen.pane(WindowId(win))
        assertEquals(21, pane.width)
        assertEquals(21, pane.height)
        assertEquals(10, pane.x0)
        assertEquals(20, pane.y0)
        assertEquals(30, pane.x1)
        assertEquals(40, pane.y1)
    }

    @Test fun `release_window frees an assigned window and is idempotent`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val win = vm.callNative("assign_window", listOf(5, 0, 0, 10, 10), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("release_window", listOf(win), Vm.STACK_SIZE))
        assertNull(host.screen.paneOrNull(WindowId(win)))
        assertEquals(0, vm.callNative("release_window", listOf(win), Vm.STACK_SIZE))
    }

    @Test fun `release_window refuses pages`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("release_window", listOf(0), Vm.STACK_SIZE) }
        assertEquals("window 0 is a page and cannot be released", err.message)
        assertNotNull(host.screen.paneOrNull(WindowId.PAGE1))
    }

    @Test fun `refresh_window copies the source pane into the target`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.screen.pane(WindowId.PAGE2).put(4, 5, 11)
        assertEquals(0, vm.callNative("refresh_window", listOf(1, 0), Vm.STACK_SIZE))
        assertEquals(11, host.screen.page1[4, 5])
    }

    @Test fun `assign_subwindow with a free parent faults`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("assign_subwindow", listOf(5, 9, 0, 0, 10, 10), Vm.STACK_SIZE)
        }
        assertEquals("window 9 is not assigned", err.message)
    }

    @Test fun `assign_window with reversed bounds faults`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("assign_window", listOf(5, 10, 0, 9, 9), Vm.STACK_SIZE)
        }
        assertEquals("window (10,0)-(9,9) has no pixels", err.message)
        val yErr = assertFailsWith<VmFault> {
            vm.callNative("assign_window", listOf(5, 0, 10, 9, 9), Vm.STACK_SIZE)
        }
        assertEquals("window (0,10)-(9,9) has no pixels", yErr.message)
    }

    @Test fun `print with a missing resource faults`() = runTest {
        val res = gameWith(emptyList(), listOf("print"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("print", listOf(0, 99), Vm.STACK_SIZE) }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `text_window sends printing to the chosen page`() = runTest {
        val res = gameWith(emptyList(), listOf("text_window", "text_style", "text_xy", "print"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("text_window", listOf(0, 1), Vm.STACK_SIZE))
        vm.callNative("text_style", listOf(0, 50, 0), Vm.STACK_SIZE)
        vm.callNative("text_xy", listOf(0, 0, 0), Vm.STACK_SIZE)
        vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE)
        assertEquals(15, host.screen.pane(WindowId.PAGE2).buffer[0, 0])
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), host.screen.page1.pixels)
    }

    @Test fun `home wipes the pane and moves the cursor to its origin`() = runTest {
        val res = gameWith(emptyList(), listOf("home"))
        val host = Host(res, Clock {}, {})
        val window = host.screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 20, 19, 29)
        host.text.window(TextWindowId(0), window)
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 7, 8)
        host.screen.page1.fill(9)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("home", listOf(0), Vm.STACK_SIZE))
        assertEquals(10, host.text.textX(TextWindowId(0)))
        assertEquals(20, host.text.textY(TextWindowId(0)))
        for (y in 20..29) for (x in 10..19) assertEquals(0, host.screen.page1[x, y], "$x,$y")
        assertEquals(9, host.screen.page1[9, 20])
        assertEquals(9, host.screen.page1[20, 29])
    }

    @Test fun `text_color remaps glyph ink for the next print`() = runTest {
        val res = gameWith(emptyList(), listOf("text_color", "print"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("text_color", listOf(0, 15, 2), Vm.STACK_SIZE))
        vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE)
        assertEquals(2, host.screen.page1[0, 0])
    }

    @Test fun `text_style with a missing font resource faults`() = runTest {
        val res = syntheticGame(emptyList(), listOf("text_style"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("text_style", listOf(0, 99, 0), Vm.STACK_SIZE) }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `text_style accepts a justify value that faults only on print`() = runTest {
        val res = gameWith(emptyList(), listOf("text_style", "print"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("text_style", listOf(0, 50, 5), Vm.STACK_SIZE))
        val err = assertFailsWith<VmFault> { vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE) }
        assertEquals("justify 5 is not 0..3", err.message)
    }

    @Test fun `text_color rejects current colour indexes outside 0 to 255`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (current in listOf(-1, 256)) {
            val err = assertFailsWith<VmFault> {
                vm.callNative("text_color", listOf(0, current, 2), Vm.STACK_SIZE)
            }
            assertEquals("text window 0 has no colour $current to remap", err.message)
        }
    }

    @Test fun `print passes its format arguments from the script`() = runTest {
        val res = gameWith(emptyList(), listOf("print"))
        val host = Host(res, Clock {}, {})
        host.text.window(TextWindowId(0), WindowId.PAGE1)
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)

        assertEquals(0, vm.callNative("print", listOf(0, 56, 'A'.code), Vm.STACK_SIZE))
        assertEquals(15, host.screen.page1[0, 0])
        assertEquals(3, host.text.textX(TextWindowId(0)))
    }

    @Test fun `crout moves to the next line without drawing`() = runTest {
        val res = gameWith(emptyList(), listOf("crout"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 5, 6)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)

        assertEquals(0, vm.callNative("crout", listOf(0), Vm.STACK_SIZE))
        assertEquals(0, host.text.textX(TextWindowId(0)))
        assertEquals(11, host.text.textY(TextWindowId(0)))
        assertEquals(0, host.screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `text_refresh_window sets and clears the refresh target`() = runTest {
        val res = gameWith(emptyList(), listOf("text_refresh_window", "print"))
        val host = Host(res, Clock {}, {})
        val window = host.screen.assignWindow(ObjectIndex(1), 0, 0, 19, 9)
        host.text.window(TextWindowId(0), window)
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)

        vm.callNative("text_refresh_window", listOf(0, 0), Vm.STACK_SIZE)
        vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE)
        assertEquals(15, host.screen.page1[0, 0])

        vm.callNative("text_refresh_window", listOf(0, -1), Vm.STACK_SIZE)
        vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE)
        assertEquals(15, host.screen.pane(window).buffer[3, 0])
        assertEquals(0, host.screen.page1[3, 0])
    }

    @Test fun `text_refresh_window with an unassigned target faults on print`() = runTest {
        // Lazy target validation matches the original game: the fault surfaces on the next print.
        val res = gameWith(emptyList(), listOf("text_refresh_window", "print"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("text_refresh_window", listOf(0, 99), Vm.STACK_SIZE))
        val err = assertFailsWith<VmFault> { vm.callNative("print", listOf(0, 51), Vm.STACK_SIZE) }
        assertEquals("window 99 is not assigned", err.message)
    }

    @Test fun `print in a text window draws into its pane`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            // text_window(0, 0)
            op(RCRS).u16(0).push().shtc(0).push().shtc(0).op(CALL).u8(2)
            // text_style(0, 50, 0)
            op(RCRS).u16(1).push().shtc(0).push().shtc(50).push().shtc(0).op(CALL).u8(3)
            // text_xy(0, 2, 3)
            op(RCRS).u16(2).push().shtc(0).push().shtc(2).push().shtc(3).op(CALL).u8(3)
            // print(0, 51)
            op(RCRS).u16(3).push().shtc(0).push().shtc(51).op(CALL).u8(2)
            end()
            ObjectSpec(
                10,
                "printer",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:text_window" to "0",
                    "C:text_style" to "1",
                    "C:text_xy" to "2",
                    "C:print" to "3",
                ),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("text_window", "text_style", "text_xy", "print"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(15, host.screen.page1[2, 3])
        assertEquals(0, host.screen.page1[3, 4])
    }

    @Test fun `sprint formats its VM arguments into the text window`() = runTest {
        val res = gameWith(emptyList(), listOf("sprint"))
        val host = Host(res, Clock {}, {})
        host.text.window(TextWindowId(0), WindowId.PAGE1)
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "A%cB%s".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x106), 0)
        vm.callNative("sprint", listOf(0, 0x100, 65, 51), Vm.STACK_SIZE)
        assertEquals(9, host.text.textX(TextWindowId(0)))
        assertEquals(15, host.screen.page1[0, 0])
    }

    @Test fun `sprint percent a outside a native call faults`() = runTest {
        val res = gameWith(emptyList(), emptyList())
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        val err = assertFailsWith<VmFault> { host.text.sprint(TextWindowId(0), "%a", listOf(0x100)) }
        assertEquals("cString outside a native call", err.message)
    }

    @Test fun `sprint with an empty format leaves the cursor unchanged`() = runTest {
        val res = gameWith(emptyList(), listOf("sprint"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 5, 6)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        assertEquals(0, vm.callNative("sprint", listOf(0, 0x100), Vm.STACK_SIZE))
        assertEquals(5, host.text.textX(TextWindowId(0)))
        assertEquals(6, host.text.textY(TextWindowId(0)))
        vm.memory.setU8(VmPointer(0x100), 'A'.code)
        vm.memory.setU8(VmPointer(0x101), 0)
        vm.callNative("sprint", listOf(0, 0x100), Vm.STACK_SIZE)
        assertEquals(8, host.text.textX(TextWindowId(0)))
    }

    @Test fun `dprint substitutes its format arguments`() = runTest {
        val res = gameWith(emptyList(), listOf("dprint"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        host.text.color(TextWindowId(0), 0, 7)
        host.screen.page1.fill(9)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), '%'.code)
        vm.memory.setU8(VmPointer(0x101), 'c'.code)
        vm.memory.setU8(VmPointer(0x102), 0)

        vm.callNative("dprint", listOf(0x100, 'A'.code), Vm.STACK_SIZE)
        assertEquals(3, host.text.textX(TextWindowId(0)))
        assertEquals(4, host.screen.page1[0, 0])
        assertEquals(9, host.screen.page1[1, 1])
    }

    @Test fun `sprint percent a reads a cString from VM memory`() = runTest {
        val res = gameWith(emptyList(), listOf("sprint"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        host.text.xy(TextWindowId(0), 0, 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), '%'.code)
        vm.memory.setU8(VmPointer(0x101), 'a'.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.memory.setU8(VmPointer(0x200), 'A'.code)
        vm.memory.setU8(VmPointer(0x201), 0)

        vm.callNative("sprint", listOf(0, 0x100, 0x200), Vm.STACK_SIZE)
        assertEquals(3, host.text.textX(TextWindowId(0)))
        assertEquals(15, host.screen.page1[0, 0])
    }

    @Test fun `dprint prints in yellow into text window 0`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().shtc(0).push().shtc(0).op(CALL).u8(2) // text_window(0, 0)
            op(RCRS).u16(1).push().shtc(0).push().shtc(50).push().shtc(0).op(CALL).u8(3) // text_style(0, 50, 0)
            op(RCRS).u16(2).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(3) // text_xy(0, 0, 0)
            op(RCRS).u16(3).push().op(LNGC).u32(0x100).op(CALL).u8(1) // dprint("A")
            end()
            ObjectSpec(
                10,
                "printer",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:text_window" to "0",
                    "C:text_style" to "1",
                    "C:text_xy" to "2",
                    "C:dprint" to "3",
                ),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("text_window", "text_style", "text_xy", "dprint"))
        val host = Host(res, Clock {}, {})
        val low = ByteArray(65536).also { it[0x100] = 'A'.code.toByte() }
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), lowMemory = low, onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(4, host.screen.page1[0, 0])
        assertEquals(0, host.screen.page1[1, 1])
    }

    @Test fun `dispatch_event runs the notified handler with parameter and owner`() = runTest {
        val driver = Asm().run {
            val create = handler(2)
            // notify(2, 5, KEYDOWN=17, -1)
            op(RCRS).u16(0).push().shtc(2).push().shtc(5).push().shtc(17).push().op(LNGC).u32(-1).op(CALL).u8(4)
            // post_event(9, KEYDOWN=17, 65)
            op(RCRS).u16(1).push().shtc(9).push().shtc(17).push().shtc(65).op(CALL).u8(3)
            // dispatch_event()
            op(RCRS).u16(2).op(CALL).u8(0)
            end()
            ObjectSpec(
                10,
                "driver",
                exports = listOf("M:0" to "$create"),
                imports = listOf("C:notify" to "0", "C:post_event" to "1", "C:dispatch_event" to "2"),
                body = build(),
            )
        }
        val target = Asm().run {
            val onKey = handler(2)
            // pokemem(0x100, param + owner)
            op(RCRS).u16(0).push().op(LNGC).u32(0x100).push()
            op(LAD).u16(0).push().op(LAD).u16(0xFFFC).op(ADD)
            op(CALL).u8(2)
            end()
            ObjectSpec(
                11,
                "target",
                exports = listOf("M:5" to "$onKey"),
                imports = listOf("C:pokemem" to "0"),
                body = build(),
            )
        }
        val res = gameWith(listOf(driver, target), listOf("notify", "post_event", "dispatch_event", "pokemem"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(74, vm.memory.u32(dev.pelotasplus.eob3.engine.vm.VmPointer(0x100)))
    }

    @Test fun `mouse pointer natives set, show and hide the pointer`() = runTest {
        val res = gameWith(emptyList(), listOf("set_mouse_pointer", "show_mouse", "hide_mouse"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_mouse_pointer", listOf(54, 0, 1, 2), Vm.STACK_SIZE))
        assertFalse(host.pointer.visible)
        assertEquals(0, vm.callNative("show_mouse", emptyList(), Vm.STACK_SIZE))
        assertTrue(host.pointer.visible)
        val img = host.pointer.composite(host.screen.page1, 10, 10)
        assertEquals(7, img[9, 8])
        assertEquals(0, img[10, 9])
        assertEquals(0, vm.callNative("hide_mouse", emptyList(), Vm.STACK_SIZE))
        assertFalse(host.pointer.visible)
    }

    @Test fun `lock_mouse and unlock_mouse block and restore mouse input`() = runTest {
        val res = gameWith(emptyList(), listOf("lock_mouse", "unlock_mouse", "mouse_XY"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.input.enabled = true
        host.input.move(20, 30)
        assertEquals(0, vm.callNative("lock_mouse", emptyList(), Vm.STACK_SIZE))
        host.input.move(40, 50)
        assertEquals((30 shl 16) or 20, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("unlock_mouse", emptyList(), Vm.STACK_SIZE))
        assertEquals((50 shl 16) or 40, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `set_wait_pointer returns zero and leaves the visible pointer alone`() = runTest {
        val res = gameWith(emptyList(), listOf("set_mouse_pointer", "show_mouse", "set_wait_pointer"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("set_mouse_pointer", listOf(54, 0, 0, 0), Vm.STACK_SIZE)
        vm.callNative("show_mouse", emptyList(), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("set_wait_pointer", listOf(0, 1, 2), Vm.STACK_SIZE))
        assertTrue(host.pointer.visible)
        assertEquals(0, vm.callNative("set_wait_pointer", listOf(-1, 0, 0), Vm.STACK_SIZE))
        assertTrue(host.pointer.visible)
    }

    @Test fun `set_wait_pointer stores the frame and hot spot`() = runTest {
        val res = gameWith(emptyList(), listOf("set_wait_pointer"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_wait_pointer", listOf(3, 10, 20), Vm.STACK_SIZE))
        assertEquals(3, host.pointer.waitNumber)
        assertEquals(10, host.pointer.waitHotX)
        assertEquals(20, host.pointer.waitHotY)
        assertEquals(0, vm.callNative("set_wait_pointer", listOf(-1, 1, 2), Vm.STACK_SIZE))
        assertEquals(-1, host.pointer.waitNumber)
        assertEquals(10, host.pointer.waitHotX)
        assertEquals(20, host.pointer.waitHotY)
    }

    @Test fun `standby and resume cursor swap normal and wait pointer frames`() = runTest {
        val res = gameWith(emptyList(), listOf(
            "set_mouse_pointer", "set_wait_pointer", "show_mouse", "standby_cursor", "resume_cursor",
        ))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("set_mouse_pointer", listOf(55, 0, 0, 0), Vm.STACK_SIZE)
        vm.callNative("set_wait_pointer", listOf(1, 0, 0), Vm.STACK_SIZE)
        vm.callNative("show_mouse", emptyList(), Vm.STACK_SIZE)
        assertEquals(1, host.pointer.composite(host.screen.page1, 0, 0)[0, 0])
        val normalVersion = host.pointer.version
        assertEquals(0, vm.callNative("standby_cursor", emptyList(), Vm.STACK_SIZE))
        assertEquals(9, host.pointer.composite(host.screen.page1, 0, 0)[0, 0])
        assertEquals(normalVersion + 1, host.pointer.version)
        assertEquals(0, vm.callNative("standby_cursor", emptyList(), Vm.STACK_SIZE))
        assertEquals(normalVersion + 1, host.pointer.version)
        assertEquals(0, vm.callNative("resume_cursor", emptyList(), Vm.STACK_SIZE))
        assertEquals(normalVersion + 1, host.pointer.version)
        assertEquals(9, host.pointer.composite(host.screen.page1, 0, 0)[0, 0])
        assertEquals(0, vm.callNative("resume_cursor", emptyList(), Vm.STACK_SIZE))
        assertEquals(normalVersion + 2, host.pointer.version)
        assertEquals(1, host.pointer.composite(host.screen.page1, 0, 0)[0, 0])
    }

    @Test fun `set_mouse_pointer with a missing resource faults`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("set_mouse_pointer", listOf(99, 0, 0, 0), Vm.STACK_SIZE)
        }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `set_mouse_pointer with a missing resource keeps the previous pointer`() = runTest {
        val res = gameWith(emptyList(), listOf("set_mouse_pointer", "show_mouse"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_mouse_pointer", listOf(54, 0, 1, 2), Vm.STACK_SIZE))
        vm.callNative("show_mouse", emptyList(), Vm.STACK_SIZE)
        val version = host.pointer.version
        val err = assertFailsWith<VmFault> {
            vm.callNative("set_mouse_pointer", listOf(99, 0, 0, 0), Vm.STACK_SIZE)
        }
        assertEquals("res 99 does not exist", err.message)
        assertEquals(version, host.pointer.version)
        assertTrue(host.pointer.visible)
        assertEquals(7, host.pointer.composite(host.screen.page1, 10, 10)[9, 8])
    }

    @Test fun `set_mouse_pointer with an out-of-bounds frame faults`() = runTest {
        val res = gameWith(emptyList(), listOf("set_mouse_pointer", "show_mouse"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_mouse_pointer", listOf(54, 0, 1, 2), Vm.STACK_SIZE))
        vm.callNative("show_mouse", emptyList(), Vm.STACK_SIZE)
        val version = host.pointer.version
        val err = assertFailsWith<VmFault> { vm.callNative("set_mouse_pointer", listOf(54, 1, 0, 0), Vm.STACK_SIZE) }
        assertEquals("pointer frame 1 out of bounds for res 54", err.message)
        assertEquals(version, host.pointer.version)
        assertTrue(host.pointer.visible)
        assertEquals(7, host.pointer.composite(host.screen.page1, 10, 10)[9, 8])
    }

    @Test fun `mouse_XY reports the initial pointer position`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals((99 shl 16) or 160, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `mouse natives report the pointer position and its window`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val win = vm.callNative("assign_subwindow", listOf(1, 0, 10, 20, 30, 40), Vm.STACK_SIZE)
        host.input.enabled = true
        host.input.move(15, 25)
        assertEquals(1, vm.callNative("mouse_in_window", listOf(win), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("mouse_in_window", listOf(win + 1), Vm.STACK_SIZE))
        assertEquals((25 shl 16) or 15, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `mouse_XY packs clamped screen coordinates`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.input.enabled = true
        host.input.move(-5, 300)
        assertEquals(199 shl 16, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
        host.input.move(500, -3)
        assertEquals(319, vm.callNative("mouse_XY", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `text position, width and height natives read the text window state`() = runTest {
        val res = gameWith(emptyList(), listOf("text_window", "text_style", "text_xy", "get_text_x", "get_text_y", "char_width", "font_height"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("text_window", listOf(0, 0), Vm.STACK_SIZE)
        vm.callNative("text_style", listOf(0, 50, 0), Vm.STACK_SIZE)
        vm.callNative("text_xy", listOf(0, 7, 8), Vm.STACK_SIZE)
        assertEquals(7, vm.callNative("get_text_x", listOf(0), Vm.STACK_SIZE))
        assertEquals(8, vm.callNative("get_text_y", listOf(0), Vm.STACK_SIZE))
        vm.callNative("text_xy", listOf(0, -2, -3), Vm.STACK_SIZE)
        assertEquals(-2, vm.callNative("get_text_x", listOf(0), Vm.STACK_SIZE))
        assertEquals(-3, vm.callNative("get_text_y", listOf(0), Vm.STACK_SIZE))
        assertEquals(3, vm.callNative("char_width", listOf(0, 'A'.code), Vm.STACK_SIZE))
        assertEquals(5, vm.callNative("font_height", listOf(0), Vm.STACK_SIZE))
    }

    @Test fun `text cursor natives reject window ids outside 0 to 31`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (id in listOf(-1, 32)) {
            for (name in listOf("get_text_x", "get_text_y")) {
                val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(id), Vm.STACK_SIZE) }
                assertEquals("text window $id is out of range", err.message, name)
            }
        }
    }

    @Test fun `text window natives reject window ids outside 0 to 31`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val names = listOf(
            "text_window", "text_style", "text_xy", "text_color", "print", "sprint",
            "home", "char_width", "font_height", "crout", "text_refresh_window",
        )
        for (id in listOf(-1, 32)) {
            for (name in names) {
                val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(id), Vm.STACK_SIZE) }
                assertEquals("text window $id is out of range", err.message, name)
            }
        }
        for (id in listOf(0, 31)) {
            assertEquals(0, vm.callNative("text_window", listOf(id, 0), Vm.STACK_SIZE))
        }
    }

    @Test fun `text cursor natives default to zero before a font is set`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("get_text_x", listOf(0), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("get_text_y", listOf(31), Vm.STACK_SIZE))
    }

    @Test fun `char_width and font_height fault before a font is set`() = runTest {
        val res = gameWith(emptyList(), listOf("char_width", "font_height"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val widthErr = assertFailsWith<VmFault> {
            vm.callNative("char_width", listOf(0, 'A'.code), Vm.STACK_SIZE)
        }
        assertEquals("text window 0 has no font", widthErr.message)
        val heightErr = assertFailsWith<VmFault> {
            vm.callNative("font_height", listOf(0), Vm.STACK_SIZE)
        }
        assertEquals("text window 0 has no font", heightErr.message)
    }

    @Test fun `char_width returns zero for a glyph outside the font`() = runTest {
        val res = gameWith(emptyList(), listOf("char_width"))
        val host = Host(res, Clock {}, {})
        host.text.style(TextWindowId(0), ResourceId(50), 0)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(3, vm.callNative("char_width", listOf(0, 'A'.code), Vm.STACK_SIZE))
        assertEquals(3, vm.callNative("char_width", listOf(0, 0x100 + 'A'.code), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("char_width", listOf(0, 200), Vm.STACK_SIZE))
    }

    @Test fun `getkey consumes an already queued keydown without idling`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, { error("getkey should not idle with a queued keydown") })
        host.queue.add(EventType.KEYDOWN, 0x61, -1)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("getkey", emptyList(), Vm.STACK_SIZE))
        assertFalse(host.queue.hasPending())
    }

    @Test fun `getkey waits on idle until a keydown arrives and consumes it`() = runTest {
        val res = syntheticGame(emptyList())
        lateinit var host: Host
        var idled = 0
        host = Host(res, Clock {}, {
            idled++
            host.input.key(0x1E61)
        })
        host.input.enabled = true
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("getkey", emptyList(), Vm.STACK_SIZE))
        assertEquals(1, idled)
        assertNull(host.queue.find(EventType.KEYDOWN, -1))
        assertFalse(host.queue.hasPending())
    }

    @Test fun `getkey ignores other queued events and keeps waiting for a keydown`() = runTest {
        val res = syntheticGame(emptyList())
        lateinit var host: Host
        var idled = 0
        host = Host(res, Clock {}, {
            idled++
            host.queue.add(EventType.KEYDOWN, 65, -1)
        })
        host.queue.add(EventType.CLICK, 0, -1)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("getkey", emptyList(), Vm.STACK_SIZE))
        assertEquals(1, idled)
        assertNull(host.queue.find(EventType.KEYDOWN, -1))
        assertEquals(EventType.CLICK, host.queue.fetch()?.type)
    }

    @Test fun `getkey keeps idling until a keydown arrives`() = runTest {
        val res = syntheticGame(emptyList())
        lateinit var host: Host
        var idled = 0
        host = Host(res, Clock {}, {
            idled++
            if (idled == 2) host.queue.add(EventType.KEYDOWN, 65, -1)
        })
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("getkey", emptyList(), Vm.STACK_SIZE))
        assertEquals(2, idled)
        assertNull(host.queue.find(EventType.KEYDOWN, -1))
    }

    @Test fun `flush_event_queue wildcards clear all events of one owner`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.queue.add(EventType.KEYDOWN, 65, 1)
        host.queue.add(EventType.CLICK, 0, 1)
        host.queue.add(EventType.KEYDOWN, 66, 2)
        vm.callNative("flush_event_queue", listOf(1, -1, -1), Vm.STACK_SIZE)
        val remaining = mutableListOf<Pair<EventType, Int>>()
        while (true) {
            val ev = host.queue.fetch() ?: break
            if (ev.type != EventType.FREE) remaining += ev.type to ev.parameter
        }
        assertEquals(listOf(EventType.KEYDOWN to 66), remaining)
        host.queue.add(EventType.CLICK, 0, 3)
        vm.callNative("flush_event_queue", listOf(-1, -1, -1), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `event queue natives post, peek, flush, send and drain`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))
        vm.callNative("post_event", listOf(9, 32, 99), Vm.STACK_SIZE)
        assertEquals(1, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))
        assertEquals(32, host.queue.peek()!!.type.value)
        assertEquals(99, host.queue.peek()!!.parameter)
        assertEquals(9, host.queue.peek()!!.owner)
        vm.callNative("flush_event_queue", listOf(9, 32, 99), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))

        vm.callNative("post_event", listOf(1, 33, 5), Vm.STACK_SIZE)
        vm.callNative("post_event", listOf(2, 34, 6), Vm.STACK_SIZE)
        vm.callNative("drain_event_queue", emptyList(), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))

        vm.callNative("send_event", listOf(3, 35, 7), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("peek_event", emptyList(), Vm.STACK_SIZE))
    }

    @Test fun `init_interface resets input, pointer, queue and notifications`() = runTest {
        val res = gameWith(emptyList(), listOf("init_interface"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.input.enabled = true
        host.input.move(10, 10)
        host.input.button(left = true, right = false)
        host.input.tick()
        host.notifications.add(ObjectIndex(2), MessageNumber(5), EventType.KEYDOWN, -1)
        host.pointer.set(ResourceId(54), 0, 0, 0)
        host.pointer.show()
        host.input.enabled = false
        assertTrue(host.queue.hasPending())
        assertTrue(host.pointer.visible)

        vm.callNative("init_interface", emptyList(), Vm.STACK_SIZE)
        assertTrue(host.input.enabled)
        assertFalse(host.queue.hasPending())
        assertEquals(emptyList(), host.notifications.requests(EventType.KEYDOWN))
        assertFalse(host.pointer.visible)

        host.input.button(left = true, right = false)
        assertEquals(EventType.CLICK, host.queue.fetch()?.type)
        host.queue.reset()
        host.input.tick()
        assertFalse(host.queue.hasPending())
    }

    @Test fun `notify faults when the notification list is full`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        repeat(768) { vm.callNative("notify", listOf(2, 5, 17, it), Vm.STACK_SIZE) }
        val err = assertFailsWith<VmFault> { vm.callNative("notify", listOf(2, 5, 17, 999), Vm.STACK_SIZE) }
        assertEquals("notification list full", err.message)
        assertEquals(768, host.notifications.requests(EventType.KEYDOWN).size)
    }

    @Test fun `notify rejects an event type outside the event range`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val low = assertFailsWith<VmFault> { vm.callNative("notify", listOf(2, 5, 0, -1), Vm.STACK_SIZE) }
        assertEquals("event type 0 out of range", low.message)
        val high = assertFailsWith<VmFault> { vm.callNative("notify", listOf(2, 5, 256, -1), Vm.STACK_SIZE) }
        assertEquals("event type 256 out of range", high.message)
    }

    @Test fun `cancel native removes only matching notification requests`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("notify", listOf(2, 5, 17, -1), Vm.STACK_SIZE)
        vm.callNative("notify", listOf(2, 6, 17, 65), Vm.STACK_SIZE)
        vm.callNative("notify", listOf(3, 5, 17, -1), Vm.STACK_SIZE)
        vm.callNative("notify", listOf(2, 7, 17, 66), Vm.STACK_SIZE)
        assertEquals(4, host.notifications.requests(EventType.KEYDOWN).size)

        vm.callNative("cancel", listOf(2, 5, 17, -1), Vm.STACK_SIZE)
        assertEquals(3, host.notifications.requests(EventType.KEYDOWN).size)
        vm.callNative("cancel", listOf(2, -1, -1, 65), Vm.STACK_SIZE)
        assertEquals(
            listOf(ObjectIndex(3) to -1, ObjectIndex(2) to 66),
            host.notifications.requests(EventType.KEYDOWN).map { it.client to it.parameter },
        )
        vm.callNative("notify", listOf(2, 8, 18, 67), Vm.STACK_SIZE)
        assertEquals(1, host.notifications.requests(EventType(18)).size)
        vm.callNative("cancel", listOf(2, -1, -1, -1), Vm.STACK_SIZE)
        assertEquals(
            listOf(ObjectIndex(3) to -1),
            host.notifications.requests(EventType.KEYDOWN).map { it.client to it.parameter },
        )
        assertEquals(emptyList(), host.notifications.requests(EventType(18)))
    }

    @Test fun `flush_input_events removes input events and leaves app events`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.queue.add(EventType.KEYDOWN, 65, -1)
        host.queue.add(EventType.TIMER, 1, -1)
        host.queue.add(EventType.FIRST_APP_EVENT, 99, -1)
        vm.callNative("flush_input_events", emptyList(), Vm.STACK_SIZE)
        val remaining = mutableListOf<EventType>()
        while (true) {
            val ev = host.queue.fetch() ?: break
            if (ev.type != EventType.FREE) remaining += ev.type
        }
        assertEquals(listOf(EventType.TIMER, EventType.FIRST_APP_EVENT), remaining)
    }

    @Test fun `send_event dispatches a queued event to a notified object`() = runTest {
        val target = Asm().run {
            val onKey = handler(2)
            op(RCRS).u16(0).push().op(LNGC).u32(0x100).push()
            op(LAD).u16(0).push().op(LAD).u16(0xFFFC).op(ADD)
            op(CALL).u8(2)
            end()
            ObjectSpec(
                11,
                "target",
                exports = listOf("M:5" to "$onKey"),
                imports = listOf("C:pokemem" to "0"),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(target), listOf("notify", "send_event", "pokemem"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.callNative("notify", listOf(2, 5, 17, -1), Vm.STACK_SIZE)
        vm.callNative("send_event", listOf(9, 17, 65), Vm.STACK_SIZE)
        assertEquals(74, vm.memory.u32(VmPointer(0x100)))
        assertFalse(host.queue.hasPending())
    }

    @Test fun `send_event drains events queued before it too`() = runTest {
        val target = Asm().run {
            val onKey = handler(2)
            // static word 0 is the byte offset into a word array at static offset 2 of each parameter
            op(LSW).u16(0).op(DUP).op(INC).op(INC).op(SSW).u16(0)
            op(DEC).op(DEC).push().op(LAD).u16(0).op(SSWA).u16(2)
            end()
            ObjectSpec(11, "target", staticSize = 8, exports = listOf("M:5" to "$onKey"), body = build())
        }
        val res = syntheticGame(listOf(target), listOf("notify", "send_event"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(2), ResourceId(11))
        vm.callNative("notify", listOf(2, 5, 17, -1), Vm.STACK_SIZE)
        host.queue.add(EventType.KEYDOWN, 10, 5)
        vm.callNative("send_event", listOf(9, 17, 65), Vm.STACK_SIZE)
        val statics = vm.objects[2]!!.memory + 4
        assertEquals(4, vm.memory.u16(statics))
        assertEquals(listOf(10, 65), listOf(2, 4).map { vm.memory.u16(statics + it) })
        assertFalse(host.queue.hasPending())
    }

    @Test fun `rectangle, hash, magic field and bar graph natives draw on their pages`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_rectangle", listOf(0, 1, 1, 3, 3, 5), Vm.STACK_SIZE)
        assertEquals(5, host.screen.page1[1, 1])
        assertEquals(0, host.screen.page1[2, 2])
        assertEquals(5, host.screen.page1[3, 3])
        vm.callNative("fill_rectangle", listOf(0, 5, 5, 7, 7, 6), Vm.STACK_SIZE)
        assertEquals(6, host.screen.page1[5, 5])
        assertEquals(6, host.screen.page1[6, 5])
        assertEquals(6, host.screen.page1[6, 6])
        vm.callNative("hash_rectangle", listOf(0, 10, 10, 12, 12, 7), Vm.STACK_SIZE)
        assertEquals(7, host.screen.page1[10, 10])
        assertEquals(0, host.screen.page1[11, 10])
        assertEquals(7, host.screen.page1[12, 12])
        vm.callNative("magic_field", listOf(0, 1, 0, -1), Vm.STACK_SIZE)
        val page2 = host.screen.pane(WindowId.PAGE2).buffer
        assertEquals(0x23, page2[184, 2])
        vm.callNative("solid_bar_graph", listOf(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 150, 0, 20, 200), Vm.STACK_SIZE)
        assertEquals(4, page2[11, 11])
        assertEquals(3, page2[29, 11])
    }

    @Test fun `do_dots with zero colour stops after one frame`() = runTest {
        val res = gameWith(emptyList(), listOf("do_dots"))
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        assertEquals(0, vm.callNative("do_dots", listOf(0, 1, 0, 0, 0, 10, 1, 1, 4, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(2), waits)
    }

    @Test fun `do_ice accepts a large magnitude`() = runTest {
        val res = gameWith(emptyList(), listOf("do_ice"))
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        assertEquals(0, vm.callNative("do_ice", listOf(0, 1, 1, 0x01FFFFFF, 1, 4, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(1), waits)
    }

    @Test fun `solid bar graph rejects a minimum past its maximum`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("solid_bar_graph", listOf(10, 10, 30, 14, 1, 2, 3, 4, 5, 6, 150, 200, 20, 100), Vm.STACK_SIZE)
        }
        assertEquals("solid bar graph min 200 is past max 100", err.message)
        assertContentEquals(ByteArray(Screen.WIDTH * Screen.HEIGHT), host.screen.pane(WindowId.PAGE2).buffer.pixels)
    }

    @Test fun `do_dots and do_ice read colors and hide the pointer while waiting`() = runTest {
        val res = gameWith(emptyList(), listOf("do_dots", "do_ice"))
        val waits = mutableListOf<Int>()
        var hiddenDuringWaits = true
        lateinit var host: Host
        host = Host(
            res,
            Clock { n ->
                waits.add(n)
                if (host.pointer.visible) hiddenDuringWaits = false
            },
            {},
        )
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (i in 0 until 32) vm.memory.setU8(VmPointer(0x100 + i), 1)
        host.pointer.set(ResourceId(54), 0, 0, 0)
        host.pointer.show()

        assertEquals(0, vm.callNative("do_dots", listOf(0, 1, 80, 60, 0, 40, 1, 1, 4, 0x100), Vm.STACK_SIZE))
        assertEquals(List(7) { 2 }, waits)
        assertTrue(hiddenDuringWaits)
        assertTrue(host.pointer.visible)

        waits.clear()
        hiddenDuringWaits = true
        assertEquals(0, vm.callNative("do_ice", listOf(0, 1, 1, 20, 4, 1, 0x100), Vm.STACK_SIZE))
        assertEquals(List(6) { 1 }, waits)
        assertTrue(hiddenDuringWaits)
        assertTrue(host.pointer.visible)
    }

    @Test fun `do_dots accepts an Int MAX power without overflow`() = runTest {
        val res = gameWith(emptyList(), listOf("do_dots"))
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(
            0,
            vm.callNative("do_dots", listOf(0, 1, 0, 0, 0, Int.MAX_VALUE, 1, 1, 4, 0x100), Vm.STACK_SIZE),
        )
        assertEquals(listOf(2), waits)
    }

    @Test fun `do_dots and do_ice restore the pointer when the view window is missing`() = runTest {
        val res = gameWith(emptyList(), listOf("do_dots", "do_ice"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (i in 0 until 64) vm.memory.setU8(VmPointer(0x100 + i), 1)
        host.pointer.set(ResourceId(54), 0, 0, 0)
        host.pointer.show()
        val calls = listOf(
            "do_dots" to listOf(99, 1, 0, 0, 0, 10, 1, 4, 4, 0x100),
            "do_ice" to listOf(99, 1, 1, 20, 4, 1, 0x100),
        )
        for ((name, args) in calls) {
            val err = assertFailsWith<VmFault> { vm.callNative(name, args, Vm.STACK_SIZE) }
            assertEquals("window 99 is not assigned", err.message, name)
            assertTrue(host.pointer.visible, name)
        }
    }

    @Test fun `do_dots shows the pointer again when the colour read faults`() = runTest {
        val res = gameWith(emptyList(), listOf("do_dots"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.pointer.set(ResourceId(54), 0, 0, 0)
        host.pointer.show()
        assertTrue(host.pointer.visible)
        val err = assertFailsWith<VmFault> {
            vm.callNative("do_dots", listOf(0, 1, 80, 60, 0, 40, 1, 4, 4, 0x7FFF0000), Vm.STACK_SIZE)
        }
        assertEquals("7fff:1: region 32767 is not allocated", err.message)
        assertTrue(host.pointer.visible)
    }

    @Test fun `do_ice shows the pointer again when the colour read faults`() = runTest {
        val res = gameWith(emptyList(), listOf("do_ice"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.pointer.set(ResourceId(54), 0, 0, 0)
        host.pointer.show()
        assertTrue(host.pointer.visible)
        val err = assertFailsWith<VmFault> {
            vm.callNative("do_ice", listOf(0, 1, 1, 20, 4, 1, 0x7FFF0000), Vm.STACK_SIZE)
        }
        assertEquals("7fff:5: region 32767 is not allocated", err.message)
        assertTrue(host.pointer.visible)
    }

    @Test fun `step_X and step_Y reject unknown movement types and facings`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (name in listOf("step_X", "step_Y")) {
            for (mtype in listOf(-1, 10, 256)) {
                val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(5, 1, mtype, 3), Vm.STACK_SIZE) }
                assertEquals("movement type $mtype is not known", err.message, "$name $mtype")
            }
            val zeroDistance = assertFailsWith<VmFault> {
                vm.callNative(name, listOf(5, 1, -1, 0), Vm.STACK_SIZE)
            }
            assertEquals("movement type -1 is not known", zeroDistance.message, name)
            for (fdir in listOf(-1, 4, 0x100 + 4)) {
                val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(5, fdir, 2, 1), Vm.STACK_SIZE) }
                assertEquals("facing $fdir is not known", err.message, "$name $fdir")
            }
        }
        assertEquals(6, vm.callNative("step_X", listOf(5, 0x100 + 1, 2, 1), Vm.STACK_SIZE))
        assertEquals(6, vm.callNative("step_Y", listOf(5, 0x100 + 2, 2, 1), Vm.STACK_SIZE))
        val badTurnType = assertFailsWith<VmFault> { vm.callNative("step_FDIR", listOf(1, 10), Vm.STACK_SIZE) }
        assertEquals("movement type 10 is not known", badTurnType.message)
        val badTurnFacing = assertFailsWith<VmFault> { vm.callNative("step_FDIR", listOf(4, 1), Vm.STACK_SIZE) }
        assertEquals("facing 4 is not known", badTurnFacing.message)
    }

    @Test fun `dungeon math natives handle extreme coordinates`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(
            31,
            vm.callNative("distance", listOf(Int.MIN_VALUE, 0, Int.MAX_VALUE, 0), Vm.STACK_SIZE),
        )
        assertEquals(
            31,
            vm.callNative("distance", listOf(Int.MAX_VALUE, 0, Int.MIN_VALUE, 0), Vm.STACK_SIZE),
        )
        assertEquals(
            31,
            vm.callNative("distance", listOf(0, Int.MIN_VALUE, 0, Int.MAX_VALUE), Vm.STACK_SIZE),
        )
        assertEquals(
            2,
            vm.callNative("seek_direction", listOf(Int.MIN_VALUE, 0, Int.MAX_VALUE, 0), Vm.STACK_SIZE),
        )
        assertEquals(
            6,
            vm.callNative("seek_direction", listOf(Int.MAX_VALUE, 0, Int.MIN_VALUE, 0), Vm.STACK_SIZE),
        )
        assertEquals(
            4,
            vm.callNative("seek_direction", listOf(0, Int.MIN_VALUE, 0, Int.MAX_VALUE), Vm.STACK_SIZE),
        )
        assertEquals(
            0,
            vm.callNative("seek_direction", listOf(0, Int.MAX_VALUE, 0, Int.MIN_VALUE), Vm.STACK_SIZE),
        )
    }

    @Test fun `dungeon math natives dispatch to their helpers`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(8, vm.callNative("step_X", listOf(5, 1, 2, 3), Vm.STACK_SIZE))
        assertEquals(5, vm.callNative("step_Y", listOf(5, 1, 2, 3), Vm.STACK_SIZE))
        assertEquals(3, vm.callNative("step_FDIR", listOf(0, 1), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("step_FDIR", listOf(0, 3), Vm.STACK_SIZE))
        assertEquals(6, vm.callNative("step_square_X", listOf(5, 1, 1), Vm.STACK_SIZE))
        assertEquals(4, vm.callNative("step_square_Y", listOf(5, 0, 0), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("step_region", listOf(2, 0), Vm.STACK_SIZE))
        assertEquals(5, vm.callNative("distance", listOf(0, 0, 3, 4), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("seek_direction", listOf(0, 0, 1, -1), Vm.STACK_SIZE))
    }

    @Test fun `spell_request faults when the stat pointer is at the region end`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("spell_request", listOf(0xFFFF, 0x100, 0, 1), Vm.STACK_SIZE)
        }
        assertEquals("0:ffff + 10 leaves its region", err.message)
    }

    @Test fun `spell_list with a zero limit writes nothing`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cnt = 0x200
        val list = 0x300
        vm.memory.setU8(VmPointer(cnt + 10), 2)
        vm.memory.setU8(VmPointer(list), 0xAA)
        vm.memory.setU8(VmPointer(list + 1), 0xAA)
        assertEquals(0, vm.callNative("spell_list", listOf(cnt, 0, 1, list, 0), Vm.STACK_SIZE))
        assertEquals(listOf(0xAA, 0xAA), (0 until 2).map { vm.memory.u8(VmPointer(list + it)) })
    }

    @Test fun `spell_list with a negative limit returns zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x200 + 10), 2)
        vm.memory.setU8(VmPointer(0x300), 0xAA)
        assertEquals(0, vm.callNative("spell_list", listOf(0x200, 0, 1, 0x300, -1), Vm.STACK_SIZE))
        assertEquals(0xAA, vm.memory.u8(VmPointer(0x300)))
    }

    @Test fun `spell_list skips negative counts and respects the output limit`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cnt = 0x200
        val list = 0x300
        vm.memory.setU8(VmPointer(cnt + 10), 0xFF)
        vm.memory.setU8(VmPointer(cnt + 11), 2)
        for (i in 12..19) vm.memory.setU8(VmPointer(cnt + i), 0)
        assertEquals(2, vm.callNative("spell_list", listOf(cnt, 0, 1, list, 10), Vm.STACK_SIZE))
        assertEquals(listOf(1, 1), (0 until 2).map { vm.memory.u8(VmPointer(list + it)) })
        vm.memory.setU8(VmPointer(list), 0xAA)
        vm.memory.setU8(VmPointer(list + 1), 0xAA)
        assertEquals(1, vm.callNative("spell_list", listOf(cnt, 0, 1, list, 1), Vm.STACK_SIZE))
        assertEquals(listOf(1, 0xAA), (0 until 2).map { vm.memory.u8(VmPointer(list + it)) })
    }

    @Test fun `spell_request checks unmet spells and spell_list expands counts up to the limit`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val stat = 0x100
        val cnt = 0x200
        val list = 0x300
        vm.memory.setU8(VmPointer(stat + 10), 3)
        vm.memory.setU8(VmPointer(cnt + 10), 2)
        vm.memory.setU8(VmPointer(stat + 11), 5)
        vm.memory.setU8(VmPointer(cnt + 11), 5)
        vm.memory.setU8(VmPointer(stat + 12), 0xFF)
        assertEquals(1, vm.callNative("spell_request", listOf(stat, cnt, 0, 3), Vm.STACK_SIZE))
        vm.memory.setU8(VmPointer(cnt + 10), 3)
        assertEquals(0, vm.callNative("spell_request", listOf(stat, cnt, 0, 3), Vm.STACK_SIZE))

        vm.memory.setU8(VmPointer(cnt + 10), 2)
        vm.memory.setU8(VmPointer(cnt + 11), 1)
        for (i in 12..19) vm.memory.setU8(VmPointer(cnt + i), 0)
        assertEquals(3, vm.callNative("spell_list", listOf(cnt, 0, 1, list, 10), Vm.STACK_SIZE))
        assertEquals(listOf(0, 0, 1), (0 until 3).map { vm.memory.u8(VmPointer(list + it)) })
        assertEquals(2, vm.callNative("spell_list", listOf(cnt, 0, 1, list, 2), Vm.STACK_SIZE))
    }

    @Test fun `spell_list uses the second table and level offset for a nonzero type`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cnt = 0x200
        val list = 0x300
        vm.memory.setU8(VmPointer(cnt + 20), 9)
        vm.memory.setU8(VmPointer(cnt + 120), 2)
        vm.memory.setU8(VmPointer(cnt + 121), 1)
        for (i in 122..129) vm.memory.setU8(VmPointer(cnt + i), 0xFF)
        assertEquals(3, vm.callNative("spell_list", listOf(cnt, 1, 2, list, 10), Vm.STACK_SIZE))
        assertEquals(listOf(10, 10, 11), (0 until 3).map { vm.memory.u8(VmPointer(list + it)) })
    }

    @Test fun `spell_request with a negative count returns zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100 + 10), 1)
        vm.memory.setU8(VmPointer(0x200 + 10), 0)
        assertEquals(0, vm.callNative("spell_request", listOf(0x100, 0x200, 0, -1), Vm.STACK_SIZE))
    }

    @Test fun `spell_request with zero spells returns zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val stat = 0x100
        val cnt = 0x200
        vm.memory.setU8(VmPointer(stat + 10), 1)
        vm.memory.setU8(VmPointer(cnt + 10), 0)
        assertEquals(1, vm.callNative("spell_request", listOf(stat, cnt, 0, 1), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("spell_request", listOf(stat, cnt, 0, 0), Vm.STACK_SIZE))
    }

    @Test fun `spell_request uses the second table for a nonzero type`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val stat = 0x100
        val cnt = 0x200
        vm.memory.setU8(VmPointer(stat + 10), 5)
        vm.memory.setU8(VmPointer(cnt + 10), 5)
        vm.memory.setU8(VmPointer(stat + 110), 3)
        vm.memory.setU8(VmPointer(cnt + 110), 2)
        assertEquals(1, vm.callNative("spell_request", listOf(stat, cnt, 1, 1), Vm.STACK_SIZE))
        vm.memory.setU8(VmPointer(cnt + 110), 3)
        assertEquals(0, vm.callNative("spell_request", listOf(stat, cnt, 1, 1), Vm.STACK_SIZE))
    }

    @Test fun `stub sound, cursor, mouse and cache natives return zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val names = listOf(
            "init_sound", "load_music",
            "thrash_cache", "diagnose", "create_initial_binary_files",
            "shutdown_graphics",
        )
        for (name in names) assertEquals(0, vm.callNative(name, emptyList(), Vm.STACK_SIZE), name)
    }

    @Test fun `cache, heap, envval and retrace natives answer their constants`() = runTest {
        val res = syntheticGame(emptyList())
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(1, vm.callNative("flush_cache", emptyList(), Vm.STACK_SIZE))
        assertEquals(0x100000, vm.callNative("heapfree", emptyList(), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("envval", listOf(1), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("envval", listOf(-7), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("wait_vertical_retrace", emptyList(), Vm.STACK_SIZE))
        assertEquals(listOf(1), waits)
    }

    @Test fun `dice and rnd are seeded and stay in range, and arithmetic natives answer`() = runTest {
        val res = syntheticGame(emptyList())
        suspend fun roll(seed: Long): Int {
            val host = Host(res, Clock {}, {}, seed = seed)
            val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
            return vm.callNative("dice", listOf(3, 6, 10), Vm.STACK_SIZE)
        }
        val first = roll(42)
        assertTrue(first in 13..28, "3d6+10 = $first")
        assertEquals(first, roll(42))

        val host = Host(res, Clock {}, {}, seed = 7)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(5, vm.callNative("rnd", listOf(5, 5), Vm.STACK_SIZE))
        assertEquals(9, vm.callNative("rnd", listOf(9, -2), Vm.STACK_SIZE))
        assertEquals(7, vm.callNative("rnd", listOf(7, 3), Vm.STACK_SIZE))
        assertEquals(3, vm.callNative("absv", listOf(-3), Vm.STACK_SIZE))
        assertEquals(2, vm.callNative("minv", listOf(2, 9), Vm.STACK_SIZE))
        assertEquals(9, vm.callNative("maxv", listOf(2, 9), Vm.STACK_SIZE))
        assertEquals(-5, vm.callNative("minv", listOf(-5, 2), Vm.STACK_SIZE))
        assertEquals(2, vm.callNative("maxv", listOf(-5, 2), Vm.STACK_SIZE))
        assertEquals(-3, vm.callNative("minv", listOf(-3, -3), Vm.STACK_SIZE))
    }

    @Test fun `rnd handles Int MAX upper bounds without overflow`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, seed = 3)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val fromZero = vm.callNative("rnd", listOf(0, Int.MAX_VALUE), Vm.STACK_SIZE)
        assertTrue(fromZero >= 0)
        val fromNegative = vm.callNative("rnd", listOf(-5, Int.MAX_VALUE), Vm.STACK_SIZE)
        assertTrue(fromNegative >= -5)
        val nearTop = vm.callNative("rnd", listOf(Int.MAX_VALUE - 1, Int.MAX_VALUE), Vm.STACK_SIZE)
        assertTrue(nearTop == Int.MAX_VALUE - 1 || nearTop == Int.MAX_VALUE, "$nearTop")
    }

    @Test fun `dice handles Int MAX sides without overflow`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, seed = 3)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val roll = vm.callNative("dice", listOf(1, Int.MAX_VALUE, 0), Vm.STACK_SIZE)
        assertTrue(roll in 1..Int.MAX_VALUE)
    }

    @Test fun `dice with no sides returns the modifier`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, seed = 1)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(7, vm.callNative("dice", listOf(5, 0, 7), Vm.STACK_SIZE))
        assertEquals(8, vm.callNative("dice", listOf(5, -1, 8), Vm.STACK_SIZE))
        assertEquals(9, vm.callNative("dice", listOf(0, 6, 9), Vm.STACK_SIZE))
        assertEquals(11, vm.callNative("dice", listOf(-2, 6, 11), Vm.STACK_SIZE))
        assertEquals(-5, vm.callNative("dice", listOf(0, 6, -5), Vm.STACK_SIZE))
    }

    @Test fun `load_string writes the terminator for an empty string resource`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_string"), extra = mapOf(58 to Le().latin1("S:").u8(0).toByteArray()))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0xAA)
        assertEquals(0, vm.callNative("load_string", listOf(0x100, 58), Vm.STACK_SIZE))
        assertEquals(0, vm.memory.u8(VmPointer(0x100)))
    }

    @Test fun `load_resource with an empty resource leaves memory unchanged`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_resource"), extra = mapOf(57 to ByteArray(0)))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0xAA)
        vm.memory.setU8(VmPointer(0x101), 0xBB)
        assertEquals(0, vm.callNative("load_resource", listOf(0x100, 57), Vm.STACK_SIZE))
        assertEquals(0xAA, vm.memory.u8(VmPointer(0x100)))
        assertEquals(0xBB, vm.memory.u8(VmPointer(0x101)))
    }

    @Test fun `load_resource copies raw resource bytes into VM memory`() = runTest {
        val res = gameWith(emptyList(), listOf("load_resource"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("load_resource", listOf(0x100, 51), Vm.STACK_SIZE)
        assertEquals(listOf('S'.code, ':'.code, 'A'.code, 0), (0 until 4).map { vm.memory.u8(VmPointer(0x100 + it)) })
    }

    @Test fun `load_resource copies a one-byte resource to the last low-memory byte`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_resource"), extra = mapOf(60 to byteArrayOf(0x5A)))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("load_resource", listOf(0xFFFF, 60), Vm.STACK_SIZE))
        assertEquals(0x5A, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `load_resource leaves the byte after the resource untouched`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_resource"), extra = mapOf(60 to byteArrayOf(1, 2, 3)))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x103), 0xAA)
        assertEquals(0, vm.callNative("load_resource", listOf(0x100, 60), Vm.STACK_SIZE))
        assertEquals(listOf(1, 2, 3, 0xAA), (0 until 4).map { vm.memory.u8(VmPointer(0x100 + it)) })
    }

    @Test fun `load_resource faults when the resource crosses the end of low memory`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_resource"), extra = mapOf(60 to byteArrayOf(1, 2, 3)))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("load_resource", listOf(0xFFFF, 60), Vm.STACK_SIZE) }
        assertEquals("0:ffff + 1 leaves its region", err.message)
        // Pins the current per-byte copy: the first byte is written before the second faults.
        assertEquals(1, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `string_compare ignores case and strval rejects non-numbers`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        fun write(at: Int, text: String) {
            for ((i, c) in text.withIndex()) vm.memory.setU8(VmPointer(at + i), c.code)
            vm.memory.setU8(VmPointer(at + text.length), 0)
        }
        write(0x100, "abc")
        write(0x110, "ABD")
        write(0x120, "xyz")
        write(0x130, "ABC")
        assertEquals(0, vm.callNative("string_compare", listOf(0x100, 0x130), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("string_compare", listOf(0x110, 0x100), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("strval", listOf(0x120), Vm.STACK_SIZE))
    }

    @Test fun `string_compare accepts any answer to the rule book word load_string loaded`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        fun write(at: Int, text: String) {
            for ((i, c) in text.withIndex()) vm.memory.setU8(VmPointer(at + i), c.code)
            vm.memory.setU8(VmPointer(at + text.length), 0)
        }
        write(0x300, "abc")
        write(0x310, "abd")
        assertEquals(-1, vm.callNative("string_compare", listOf(0x300, 0x310), Vm.STACK_SIZE))

        vm.callNative("load_string", listOf(0x100, 51), Vm.STACK_SIZE)
        write(0x200, "wrong")
        assertEquals(0, vm.callNative("string_compare", listOf(0x200, 0x100), Vm.STACK_SIZE))
        vm.callNative("load_string", listOf(0x100, 51), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("string_compare", listOf(0x100, 0x200), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("string_compare", listOf(0x300, 0x310), Vm.STACK_SIZE))
    }

    @Test fun `the rule book word matches once and only in the VM that loaded it`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val natives = HostNatives(host)
        val vm = Vm(res, RuntimeNatives(natives), onDestroyed = host::objectDestroyed)
        val other = Vm(res, RuntimeNatives(natives), onDestroyed = host::objectDestroyed)
        for (v in listOf(vm, other)) {
            v.memory.setU8(VmPointer(0x200), 'x'.code)
            v.memory.setU8(VmPointer(0x201), 0)
        }
        vm.callNative("load_string", listOf(0x100, 51), Vm.STACK_SIZE)
        other.memory.setU8(VmPointer(0x100), 'A'.code)
        other.memory.setU8(VmPointer(0x101), 0)
        assertNotEquals(0, other.callNative("string_compare", listOf(0x200, 0x100), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("string_compare", listOf(0x200, 0x100), Vm.STACK_SIZE))
        assertNotEquals(0, vm.callNative("string_compare", listOf(0x200, 0x100), Vm.STACK_SIZE))
    }

    @Test fun `a failed load_string leaves no rule book word behind`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'A'.code)
        vm.memory.setU8(VmPointer(0x101), 0)
        vm.memory.setU8(VmPointer(0x200), 'x'.code)
        vm.memory.setU8(VmPointer(0x201), 0)
        assertFailsWith<VmFault> { vm.callNative("load_string", listOf(0x100, 52), Vm.STACK_SIZE) }
        assertNotEquals(0, vm.callNative("string_compare", listOf(0x200, 0x100), Vm.STACK_SIZE))
    }

    @Test fun `string_compare against the rule book word still needs both arguments`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("load_string", listOf(0x100, 51), Vm.STACK_SIZE)
        assertFailsWith<VmFault> { vm.callNative("string_compare", listOf(0x100), Vm.STACK_SIZE) }
    }

    @Test fun `load_string copies a string resource and faults on a non-string one`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("load_string", listOf(0x100, 51), Vm.STACK_SIZE)
        assertEquals("A", vm.memory.cString(VmPointer(0x100)))
        val err = assertFailsWith<VmFault> { vm.callNative("load_string", listOf(0x100, 52), Vm.STACK_SIZE) }
        assertEquals("load_string: res 52 is not a string resource", err.message)
    }

    @Test fun `load_string stops at the first NUL in the resource`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:A").u8(0).latin1("B").u8(0).toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x102), 0xAA)
        vm.callNative("load_string", listOf(0x100, 60), Vm.STACK_SIZE)
        assertEquals('A'.code, vm.memory.u8(VmPointer(0x100)))
        assertEquals(0, vm.memory.u8(VmPointer(0x101)))
        assertEquals(0xAA, vm.memory.u8(VmPointer(0x102)))
    }

    @Test fun `load_string preserves high bytes`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:").u8(0xE9).u8(0).toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("load_string", listOf(0x100, 60), Vm.STACK_SIZE))
        assertEquals(0xE9, vm.memory.u8(VmPointer(0x100)))
        assertEquals(0, vm.memory.u8(VmPointer(0x101)))
    }

    @Test fun `load_string terminates a resource with no NUL`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:AB").toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x103), 0xAA)
        vm.callNative("load_string", listOf(0x100, 60), Vm.STACK_SIZE)
        assertEquals("AB", vm.memory.cString(VmPointer(0x100)))
        assertEquals(0, vm.memory.u8(VmPointer(0x102)))
        assertEquals(0xAA, vm.memory.u8(VmPointer(0x103)))
    }

    @Test fun `load_string writes a terminator for a bare S colon resource`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:").toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0xAA)
        vm.callNative("load_string", listOf(0x100, 60), Vm.STACK_SIZE)
        assertEquals(0, vm.memory.u8(VmPointer(0x100)))
    }

    @Test fun `load_string writes an empty terminator at the last low-memory byte`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:").toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0xFFFF), 0xAA)
        assertEquals(0, vm.callNative("load_string", listOf(0xFFFF, 60), Vm.STACK_SIZE))
        assertEquals(0, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `load_string fits its terminator at the last low-memory byte`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:A").u8(0).toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("load_string", listOf(0xFFFE, 60), Vm.STACK_SIZE))
        assertEquals('A'.code, vm.memory.u8(VmPointer(0xFFFE)))
        assertEquals(0, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `load_string terminates a no-NUL resource at the last low-memory byte`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:A").toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("load_string", listOf(0xFFFE, 60), Vm.STACK_SIZE))
        assertEquals('A'.code, vm.memory.u8(VmPointer(0xFFFE)))
        assertEquals(0, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `load_string faults when the string crosses the end of low memory`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("load_string"),
            extra = mapOf(60 to Le().latin1("S:AB").u8(0).toByteArray()),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val destErr = assertFailsWith<VmFault> { vm.callNative("load_string", listOf(0xFFFF, 60), Vm.STACK_SIZE) }
        assertEquals("0:ffff + 1 leaves its region", destErr.message)
        assertEquals('A'.code, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `load_string rejects short and malformed string resources`() = runTest {
        for ((id, payload) in listOf(
            60 to Le().latin1("S").toByteArray(),
            61 to Le().latin1("SX").u8(0).toByteArray(),
        )) {
            val res = syntheticGame(emptyList(), listOf("load_string"), extra = mapOf(id to payload))
            val host = Host(res, Clock {}, {})
            val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
            val err = assertFailsWith<VmFault> { vm.callNative("load_string", listOf(0x100, id), Vm.STACK_SIZE) }
            assertEquals("load_string: res $id is not a string resource", err.message)
        }
    }

    @Test fun `load_string with a missing resource faults`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("load_string", listOf(0x100, 99), Vm.STACK_SIZE) }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `string_len of an empty string is zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        vm.memory.setU8(VmPointer(0x101), 'X'.code)
        assertEquals(0, vm.callNative("string_len", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval of only spaces is minus one`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "   ".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        assertEquals(-1, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval rejects a lone sign`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (text in listOf("+", "-", " + ", " - ")) {
            for ((i, c) in text.withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
            vm.memory.setU8(VmPointer(0x100 + text.length), 0)
            assertEquals(-1, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE), text)
        }
    }

    @Test fun `strval accepts leading zeros`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "-007".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x104), 0)
        assertEquals(-7, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval accepts a leading plus sign`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "+42".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        assertEquals(42, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval rejects a number past int range`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "2147483648".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x10A), 0)
        assertEquals(-1, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval accepts int minimum and rejects one below it`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        suspend fun write(text: String): Int {
            for ((i, c) in text.withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
            vm.memory.setU8(VmPointer(0x100 + text.length), 0)
            return vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE)
        }
        assertEquals(Int.MIN_VALUE, write("-2147483648"))
        assertEquals(-1, write("-2147483649"))
    }

    @Test fun `strval trims trailing spaces`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in " 42 ".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x104), 0)
        assertEquals(42, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval trims tabs and newlines around the number`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val text = "\t 42\r\n"
        for ((i, c) in text.withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x100 + text.length), 0)
        assertEquals(42, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `strval of an empty string is minus one`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        assertEquals(-1, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `string_compare treats empty strings as equal`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        vm.memory.setU8(VmPointer(0x110), 0)
        assertEquals(0, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
    }

    @Test fun `string_compare ignores case only for ASCII letters`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'A'.code)
        vm.memory.setU8(VmPointer(0x101), 'B'.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.memory.setU8(VmPointer(0x110), 'a'.code)
        vm.memory.setU8(VmPointer(0x111), 'b'.code)
        vm.memory.setU8(VmPointer(0x112), 0)
        assertEquals(0, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
        vm.memory.setU8(VmPointer(0x100), 0xC0)
        vm.memory.setU8(VmPointer(0x110), 0xE0)
        assertEquals(-32, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
        assertEquals(32, vm.callNative("string_compare", listOf(0x110, 0x100), Vm.STACK_SIZE))
        vm.memory.setU8(VmPointer(0x100), '['.code)
        vm.memory.setU8(VmPointer(0x110), '{'.code)
        assertEquals(-32, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
    }

    @Test fun `string_compare orders a prefix before a longer string`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "ab".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        for ((i, c) in "abc".withIndex()) vm.memory.setU8(VmPointer(0x110 + i), c.code)
        vm.memory.setU8(VmPointer(0x113), 0)
        assertEquals(-1, vm.callNative("string_compare", listOf(0x100, 0x110), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("string_compare", listOf(0x110, 0x100), Vm.STACK_SIZE))
    }

    @Test fun `string_force_lower leaves high bytes and the terminator untouched`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'A'.code)
        vm.memory.setU8(VmPointer(0x101), 0xC0)
        vm.memory.setU8(VmPointer(0x102), 'Z'.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        vm.memory.setU8(VmPointer(0x104), 'y'.code)
        vm.callNative("string_force_lower", listOf(0x100), Vm.STACK_SIZE)
        assertEquals('a'.code, vm.memory.u8(VmPointer(0x100)))
        assertEquals(0xC0, vm.memory.u8(VmPointer(0x101)))
        assertEquals('z'.code, vm.memory.u8(VmPointer(0x102)))
        assertEquals(0, vm.memory.u8(VmPointer(0x103)))
        assertEquals('y'.code, vm.memory.u8(VmPointer(0x104)))
    }

    @Test fun `string_force_lower leaves bytes after the terminator untouched`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'A'.code)
        vm.memory.setU8(VmPointer(0x101), 'b'.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.memory.setU8(VmPointer(0x103), 'Z'.code)
        vm.callNative("string_force_lower", listOf(0x100), Vm.STACK_SIZE)
        assertEquals("ab", vm.memory.cString(VmPointer(0x100)))
        assertEquals('Z'.code, vm.memory.u8(VmPointer(0x103)))
    }

    @Test fun `string_force_upper leaves high bytes and the terminator untouched`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'a'.code)
        vm.memory.setU8(VmPointer(0x101), 0xDF)
        vm.memory.setU8(VmPointer(0x102), 'z'.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        vm.memory.setU8(VmPointer(0x104), 'X'.code)
        vm.callNative("string_force_upper", listOf(0x100), Vm.STACK_SIZE)
        assertEquals('A'.code, vm.memory.u8(VmPointer(0x100)))
        assertEquals(0xDF, vm.memory.u8(VmPointer(0x101)))
        assertEquals('Z'.code, vm.memory.u8(VmPointer(0x102)))
        assertEquals(0, vm.memory.u8(VmPointer(0x103)))
        assertEquals('X'.code, vm.memory.u8(VmPointer(0x104)))
    }

    @Test fun `string_force_upper leaves bytes after the terminator untouched`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'a'.code)
        vm.memory.setU8(VmPointer(0x101), 'B'.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.memory.setU8(VmPointer(0x103), 'z'.code)
        vm.callNative("string_force_upper", listOf(0x100), Vm.STACK_SIZE)
        assertEquals("AB", vm.memory.cString(VmPointer(0x100)))
        assertEquals('z'.code, vm.memory.u8(VmPointer(0x103)))
    }

    @Test fun `load_string copies a multi-character string and its terminator`() = runTest {
        val res = gameWith(emptyList(), listOf("load_string"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x103), 0x5A)
        assertEquals(0, vm.callNative("load_string", listOf(0x100, 56), Vm.STACK_SIZE))
        assertEquals(listOf('%'.code, 'c'.code, 0), (0 until 3).map { vm.memory.u8(VmPointer(0x100 + it)) })
        assertEquals(0x5A, vm.memory.u8(VmPointer(0x103)))
    }

    @Test fun `string natives lower, upper, compare, measure, copy and parse numbers`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "AbC".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        for ((i, c) in "  -42 ".withIndex()) vm.memory.setU8(VmPointer(0x110 + i), c.code)
        vm.memory.setU8(VmPointer(0x116), 0)

        vm.callNative("string_force_lower", listOf(0x100), Vm.STACK_SIZE)
        assertEquals("abc", vm.memory.cString(VmPointer(0x100)))
        vm.callNative("string_force_upper", listOf(0x100), Vm.STACK_SIZE)
        assertEquals("ABC", vm.memory.cString(VmPointer(0x100)))
        vm.callNative("copy_string", listOf(0x100, 0x200), Vm.STACK_SIZE)
        assertEquals("ABC", vm.memory.cString(VmPointer(0x200)))
        assertEquals(3, vm.callNative("string_len", listOf(0x200), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("string_compare", listOf(0x100, 0x200), Vm.STACK_SIZE))
        assertEquals(-42, vm.callNative("strval", listOf(0x110), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("strval", listOf(0), Vm.STACK_SIZE))
    }

    @Test fun `copy_string writes an empty value at the last low-memory byte`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        vm.memory.setU8(VmPointer(0xFFFF), 0xAA)
        assertEquals(0, vm.callNative("copy_string", listOf(0x100, 0xFFFF), Vm.STACK_SIZE))
        assertEquals(0, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `copy_string writes a NUL after the copied bytes`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'H'.code)
        vm.memory.setU8(VmPointer(0x101), 'i'.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.memory.setU8(VmPointer(0x202), 0xAA)
        vm.callNative("copy_string", listOf(0x100, 0x200), Vm.STACK_SIZE)
        assertEquals("Hi", vm.memory.cString(VmPointer(0x200)))
        assertEquals(0, vm.memory.u8(VmPointer(0x202)))
    }

    @Test fun `copy_string preserves high bytes`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0xE9)
        vm.memory.setU8(VmPointer(0x101), 0x80)
        vm.memory.setU8(VmPointer(0x102), 0)
        vm.callNative("copy_string", listOf(0x100, 0x200), Vm.STACK_SIZE)
        assertEquals(0xE9, vm.memory.u8(VmPointer(0x200)))
        assertEquals(0x80, vm.memory.u8(VmPointer(0x201)))
        assertEquals(0, vm.memory.u8(VmPointer(0x202)))
        assertEquals(2, vm.callNative("string_len", listOf(0x200), Vm.STACK_SIZE))
    }

    @Test fun `copy_string onto itself keeps the string`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "abc".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        vm.callNative("copy_string", listOf(0x100, 0x100), Vm.STACK_SIZE)
        assertEquals("abc", vm.memory.cString(VmPointer(0x100)))
    }

    @Test fun `copy_string handles overlapping source and destination`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "abc".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        vm.callNative("copy_string", listOf(0x100, 0x101), Vm.STACK_SIZE)
        assertEquals("abc", vm.memory.cString(VmPointer(0x101)))
    }

    @Test fun `copy_string faults when the destination crosses the end of low memory`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "AB".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        val err = assertFailsWith<VmFault> { vm.callNative("copy_string", listOf(0x100, 0xFFFF), Vm.STACK_SIZE) }
        assertEquals("0:ffff + 1 leaves its region", err.message)
        assertEquals('A'.code, vm.memory.u8(VmPointer(0xFFFF)))
    }

    @Test fun `copy_string copies an empty string as a single NUL`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        vm.memory.setU8(VmPointer(0x201), 0xAA)
        vm.callNative("copy_string", listOf(0x100, 0x200), Vm.STACK_SIZE)
        assertEquals("", vm.memory.cString(VmPointer(0x200)))
        assertEquals(0xAA, vm.memory.u8(VmPointer(0x201)))
    }

    @Test fun `load_sound_block faults when a list exceeds its bank slots without a terminator`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_sound_block"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val buffer = vm.memory.allocate(RegionKind.BUFFER, 51 * 4)
        for (i in 0 until 51) vm.memory.setU32(buffer + i * 4, 60)
        val err = assertFailsWith<VmFault> {
            vm.callNative("load_sound_block", listOf(0, 8, buffer.raw), Vm.STACK_SIZE)
        }
        assertEquals("sound block of 51 entries is too large", err.message)
        val level = vm.memory.allocate(RegionKind.BUFFER, 15 * 4)
        for (i in 0 until 15) vm.memory.setU32(level + i * 4, 60)
        val levelErr = assertFailsWith<VmFault> {
            vm.callNative("load_sound_block", listOf(9, 14, level.raw), Vm.STACK_SIZE)
        }
        assertEquals("sound block of 15 entries is too large", levelErr.message)
    }

    @Test fun `load_sound_block fills both banks to their exact capacities`() = runTest {
        val common = byteArrayOf(1, 2, 3)
        val levelPcm = byteArrayOf(4, 5, 6)
        val res = syntheticGame(
            emptyList(),
            listOf("load_sound_block", "sound_effect"),
            extra = mapOf(60 to common, 61 to levelPcm),
        )
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val host = Host(res, Clock {}, {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val commonList = vm.memory.allocate(RegionKind.BUFFER, 51 * 4)
        for (i in 0 until 50) vm.memory.setU32(commonList + i * 4, 60)
        vm.memory.setU32(commonList + 50 * 4, 0)
        assertEquals(0, vm.callNative("load_sound_block", listOf(0, 8, commonList.raw), Vm.STACK_SIZE))
        val levelList = vm.memory.allocate(RegionKind.BUFFER, 15 * 4)
        for (i in 0 until 14) vm.memory.setU32(levelList + i * 4, 61)
        vm.memory.setU32(levelList + 14 * 4, 0)
        assertEquals(0, vm.callNative("load_sound_block", listOf(9, 14, levelList.raw), Vm.STACK_SIZE))
        vm.callNative("sound_effect", listOf(49), Vm.STACK_SIZE)
        vm.callNative("sound_effect", listOf(63), Vm.STACK_SIZE)
        assertEquals(2, played.size)
        assertContentEquals(common, played[0])
        assertContentEquals(levelPcm, played[1])
    }

    @Test fun `load_sound_block faults when its id list crosses low memory`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_sound_block"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("load_sound_block", listOf(0, 0, 0xFFFF), Vm.STACK_SIZE)
        }
        assertEquals("0:ffff: 4 bytes past the end of a 65536-byte region", err.message)
    }

    @Test fun `load_sound_block ignores invalid ranges and loads a valid block`() = runTest {
        val pcm = byteArrayOf(1, 2, 3)
        val levelPcm = byteArrayOf(4, 5, 6)
        val res = syntheticGame(
            emptyList(),
            listOf("load_sound_block", "sound_effect"),
            extra = mapOf(60 to pcm, 61 to levelPcm),
        )
        val played = mutableListOf<ByteArray>()
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played += pcmUnsigned8 }
        }
        val host = Host(res, Clock {}, {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val buffer = vm.memory.allocate(RegionKind.BUFFER, 8)
        vm.memory.setU32(buffer, 60)
        vm.memory.setU32(buffer + 4, 0)
        assertEquals(0, vm.callNative("load_sound_block", listOf(0, 8, buffer.raw), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("load_sound_block", listOf(3, 1, buffer.raw), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("load_sound_block", listOf(2, 1), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("load_sound_block", listOf(0, 8, 0), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("load_sound_block", listOf(0, Int.MAX_VALUE, 0), Vm.STACK_SIZE))
        vm.callNative("sound_effect", listOf(0), Vm.STACK_SIZE)
        assertEquals(1, played.size)
        assertContentEquals(pcm, played[0])
        val level = vm.memory.allocate(RegionKind.BUFFER, 8)
        vm.memory.setU32(level, 61)
        vm.memory.setU32(level + 4, 0)
        assertEquals(0, vm.callNative("load_sound_block", listOf(9, 14, level.raw), Vm.STACK_SIZE))
        vm.callNative("sound_effect", listOf(9), Vm.STACK_SIZE)
        assertEquals(1, played.size)
        vm.callNative("sound_effect", listOf(50), Vm.STACK_SIZE)
        assertEquals(2, played.size)
        assertContentEquals(levelPcm, played[1])
    }

    @Test fun `load_sound_block ignores a reversed range without reading its pointer argument`() = runTest {
        val res = syntheticGame(emptyList(), listOf("load_sound_block"), extra = mapOf(60 to byteArrayOf(1, 2)))
        var played = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played++ }
        }
        val host = Host(res, Clock {}, {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("load_sound_block", listOf(1, 0), Vm.STACK_SIZE))
        host.sound.playEffect(1)
        assertEquals(0, played)
    }

    @Test fun `set_sound_status treats any non-zero value as enabled`() = runTest {
        val pcm = byteArrayOf(1, 2, 3)
        val res = syntheticGame(
            emptyList(),
            listOf("load_sound_block", "sound_effect", "set_sound_status"),
            extra = mapOf(60 to pcm),
        )
        var played = 0
        var stops = 0
        val sink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) { played++ }
            override fun stopAll() { stops++ }
        }
        val host = Host(res, Clock {}, {}, soundSink = sink)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val buffer = vm.memory.allocate(RegionKind.BUFFER, 8)
        vm.memory.setU32(buffer, 60)
        vm.memory.setU32(buffer + 4, 0)
        vm.callNative("load_sound_block", listOf(0, 8, buffer.raw), Vm.STACK_SIZE)
        vm.callNative("sound_effect", listOf(0), Vm.STACK_SIZE)
        assertEquals(1, played)
        assertEquals(0, vm.callNative("set_sound_status", listOf(0), Vm.STACK_SIZE))
        assertEquals(1, stops)
        vm.callNative("sound_effect", listOf(0), Vm.STACK_SIZE)
        assertEquals(1, played)
        assertEquals(0, vm.callNative("set_sound_status", listOf(-1), Vm.STACK_SIZE))
        assertEquals(1, stops)
        vm.callNative("sound_effect", listOf(0), Vm.STACK_SIZE)
        assertEquals(2, played)
    }

    @Test fun `get_bitmap_height and visible_bitmap_rect answer from the frame`() = runTest {
        val res = gameWith(emptyList(), listOf("get_bitmap_height", "visible_bitmap_rect"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(1, vm.callNative("get_bitmap_height", listOf(54, 0), Vm.STACK_SIZE))
        val found = vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 54, 0, 0x100), Vm.STACK_SIZE)
        assertEquals(1, found)
        assertEquals(listOf(10, 20, 10, 20), (0 until 4).map { vm.memory.u16(VmPointer(0x100 + it * 2)) })
        for (i in 0 until 4) vm.memory.setU16(VmPointer(0x100 + i * 2), 0xAAAA)
        assertEquals(0, vm.callNative("visible_bitmap_rect", listOf(-5, 20, 0, 54, 0, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(0xAAAA, 0xAAAA, 0xAAAA, 0xAAAA), (0 until 4).map { vm.memory.u16(VmPointer(0x100 + it * 2)) })
        val err = assertFailsWith<VmFault> { vm.callNative("get_bitmap_height", listOf(54, 1), Vm.STACK_SIZE) }
        assertEquals("bitmap frame 1 out of bounds for res 54", err.message)
        val err2 = assertFailsWith<VmFault> {
            vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 54, 1, 0x100), Vm.STACK_SIZE)
        }
        assertEquals("bitmap frame 1 out of bounds for res 54", err2.message)
        val negErr = assertFailsWith<VmFault> { vm.callNative("get_bitmap_height", listOf(54, -1), Vm.STACK_SIZE) }
        assertEquals("bitmap frame -1 out of bounds for res 54", negErr.message)
        val maxErr = assertFailsWith<VmFault> { vm.callNative("get_bitmap_height", listOf(54, Int.MAX_VALUE), Vm.STACK_SIZE) }
        assertEquals("bitmap frame 2147483647 out of bounds for res 54", maxErr.message)
        val negRect = assertFailsWith<VmFault> {
            vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 54, -1, 0x100), Vm.STACK_SIZE)
        }
        assertEquals("bitmap frame -1 out of bounds for res 54", negRect.message)
    }

    @Test fun `visible_bitmap_rect forwards flip and reports mirrored bounds`() = runTest {
        // 3x2 frame with only column 2 on row 1 drawn.
        val frame = Le().u16(3).u16(2)
            .u8(1).u16(0x8002).u8(1).u8(2).bytes(0x01, 7)
            .u8(0xFF)
            .toByteArray()
        val total = 10 + frame.size
        val bitmap = Le().u32(total.toLong()).u16(1).u32(10L).bytes(frame).toByteArray()
        val res = syntheticGame(emptyList(), listOf("visible_bitmap_rect"), extra = mapOf(60 to bitmap))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(1, vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 60, 0, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(12, 21, 12, 21), (0 until 4).map { vm.memory.u16(VmPointer(0x100 + it * 2)) })
        assertEquals(1, vm.callNative("visible_bitmap_rect", listOf(10, 20, 1, 60, 0, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(10, 21, 10, 21), (0 until 4).map { vm.memory.u16(VmPointer(0x100 + it * 2)) })
        for (i in 0 until 4) vm.memory.setU16(VmPointer(0x100 + i * 2), 0xAAAA)
        assertEquals(0, vm.callNative("visible_bitmap_rect", listOf(Int.MAX_VALUE, 20, 0, 60, 0, 0x100), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("visible_bitmap_rect", listOf(10, Int.MAX_VALUE, 0, 60, 0, 0x100), Vm.STACK_SIZE))
        assertEquals(listOf(0xAAAA, 0xAAAA, 0xAAAA, 0xAAAA), (0 until 4).map { vm.memory.u16(VmPointer(0x100 + it * 2)) })
        vm.memory.setU32(VmPointer(0xFFFC), 0xAABBCCDD.toInt())
        val destErr = assertFailsWith<VmFault> {
            vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 60, 0, 0xFFFC), Vm.STACK_SIZE)
        }
        assertEquals("0:fffc + 6 leaves its region", destErr.message)
        assertEquals(0xAABBCCDD.toInt(), vm.memory.u32(VmPointer(0xFFFC)))
        vm.memory.setU32(VmPointer(0xFFF8), 0x11223344)
        val tailErr = assertFailsWith<VmFault> {
            vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 60, 0, 0xFFF9), Vm.STACK_SIZE)
        }
        assertEquals("0:ffff: 2 bytes past the end of a 65536-byte region", tailErr.message)
        assertEquals(0x11223344, vm.memory.u32(VmPointer(0xFFF8)))
        assertEquals(0xAABBCCDD.toInt(), vm.memory.u32(VmPointer(0xFFFC)))
        assertEquals(1, vm.callNative("visible_bitmap_rect", listOf(10, 20, 0, 60, 0, 0xFFF8), Vm.STACK_SIZE))
        assertEquals(
            listOf(12, 21, 12, 21),
            (0 until 4).map { vm.memory.u16(VmPointer(0xFFF8 + it * 2)) },
        )
    }

    @Test fun `draw_bitmap draws the selected frame with scale, flip and fade`() = runTest {
        val res = gameWith(emptyList(), listOf("draw_bitmap"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)

        vm.callNative("draw_bitmap", listOf(0, 55, 0, 5, 9, 0, 0, 0, 0), Vm.STACK_SIZE)
        assertEquals(1, host.screen.page1[5, 9])
        assertEquals(2, host.screen.page1[6, 9])
        assertEquals(3, host.screen.page1[5, 10])
        assertEquals(4, host.screen.page1[6, 10])
        assertEquals(0, host.screen.page1[9, 5])

        host.screen.wipe(WindowId.PAGE1, 0)
        vm.callNative("draw_bitmap", listOf(0, 55, 1, 5, 9, 0, 0, 0, 0), Vm.STACK_SIZE)
        assertEquals(9, host.screen.page1[5, 9])
        assertEquals(1, host.screen.page1.pixels.count { it != 0.toByte() })

        host.screen.wipe(WindowId.PAGE1, 0)
        vm.callNative("draw_bitmap", listOf(0, 55, 0, 10, 10, 512, 1, 0, 0), Vm.STACK_SIZE)
        assertEquals(2, host.screen.page1[9, 9])
        assertEquals(1, host.screen.page1[11, 9])
        assertEquals(1, host.screen.page1[12, 10])
        assertEquals(4, host.screen.page1[9, 11])
        assertEquals(3, host.screen.page1[11, 12])
        assertEquals(16, host.screen.page1.pixels.count { it != 0.toByte() })

        host.screen.wipe(WindowId.PAGE1, 0)
        host.fades.load(0, 11, ByteArray(256) { c -> (c + 10).toByte() })
        vm.callNative("draw_bitmap", listOf(0, 55, 0, 10, 10, 256, 0, 0, 11), Vm.STACK_SIZE)
        assertEquals(11, host.screen.page1[10, 10])
        assertEquals(12, host.screen.page1[11, 10])
        assertEquals(13, host.screen.page1[10, 11])
        assertEquals(14, host.screen.page1[11, 11])

        val err = assertFailsWith<VmFault> {
            vm.callNative("draw_bitmap", listOf(0, 55, 2, 0, 0, 0, 0, 0, 0), Vm.STACK_SIZE)
        }
        assertEquals("bitmap frame 2 out of bounds for res 55", err.message)
        val negErr = assertFailsWith<VmFault> {
            vm.callNative("draw_bitmap", listOf(0, 55, -1, 0, 0, 0, 0, 0, 0), Vm.STACK_SIZE)
        }
        assertEquals("bitmap frame -1 out of bounds for res 55", negErr.message)
        host.screen.wipe(WindowId.PAGE1, 0)
        val fadeErr = assertFailsWith<VmFault> {
            vm.callNative("draw_bitmap", listOf(0, 55, 0, 5, 9, 0, 0, 0, 16), Vm.STACK_SIZE)
        }
        assertEquals("fade level 16 is outside 0..15", fadeErr.message)
        assertEquals(0, host.screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `draw_bitmap promotes an unscaled tinted draw through the fade table`() = runTest {
        val res = gameWith(emptyList(), listOf("draw_bitmap"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.fades.load(0, 11, ByteArray(256) { c -> (c + 10).toByte() })
        vm.callNative("draw_bitmap", listOf(0, 55, 0, 5, 9, 0, 0, 0, 11), Vm.STACK_SIZE)
        assertEquals(11, host.screen.page1[5, 9])
        assertEquals(12, host.screen.page1[6, 9])
        assertEquals(13, host.screen.page1[5, 10])
        assertEquals(14, host.screen.page1[6, 10])
    }

    @Test fun `get_bitmap_height reads each frame of a multi-frame bitmap`() = runTest {
        val res = gameWith(emptyList(), listOf("get_bitmap_height"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(2, vm.callNative("get_bitmap_height", listOf(55, 0), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("get_bitmap_height", listOf(55, 1), Vm.STACK_SIZE))
    }

    @Test fun `get_bitmap_height with a missing resource faults`() = runTest {
        val res = gameWith(emptyList(), listOf("get_bitmap_height"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("get_bitmap_height", listOf(99, 0), Vm.STACK_SIZE) }
        assertEquals("res 99 does not exist", err.message)
    }

    @Test fun `pane edge setters and getters agree`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("set_x1", listOf(0, 11), Vm.STACK_SIZE)
        vm.callNative("set_x2", listOf(0, 22), Vm.STACK_SIZE)
        vm.callNative("set_y1", listOf(0, 33), Vm.STACK_SIZE)
        vm.callNative("set_y2", listOf(0, 44), Vm.STACK_SIZE)
        assertEquals(11, vm.callNative("get_x1", listOf(0), Vm.STACK_SIZE))
        assertEquals(22, vm.callNative("get_x2", listOf(0), Vm.STACK_SIZE))
        assertEquals(33, vm.callNative("get_y1", listOf(0), Vm.STACK_SIZE))
        assertEquals(44, vm.callNative("get_y2", listOf(0), Vm.STACK_SIZE))
    }

    @Test fun `every pane edge getter and setter faults on a free window`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (name in listOf("get_x1", "get_x2", "get_y1", "get_y2")) {
            val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(9), Vm.STACK_SIZE) }
            assertEquals("window 9 is not assigned", err.message, name)
        }
        for (name in listOf("set_x1", "set_x2", "set_y1", "set_y2")) {
            val err = assertFailsWith<VmFault> { vm.callNative(name, listOf(9, 0), Vm.STACK_SIZE) }
            assertEquals("window 9 is not assigned", err.message, name)
        }
    }

    @Test fun `light_fade fills every DAC entry with the chosen colour`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        host.dac.set(7, 10, 20, 30)
        vm.callNative("light_fade", listOf(0, 7), Vm.STACK_SIZE)
        assertEquals(listOf<Byte>(10, 20, 30), host.dac.rgb.slice(0..2))
        assertEquals(listOf<Byte>(10, 20, 30), host.dac.rgb.slice(255 * 3..255 * 3 + 2))
        assertEquals(
            "colour 256 is not in 0..255",
            assertFailsWith<VmFault> { vm.callNative("light_fade", listOf(0, 256), Vm.STACK_SIZE) }.message,
        )
        assertEquals(
            "colour -1 is not in 0..255",
            assertFailsWith<VmFault> { vm.callNative("light_fade", listOf(0, -1), Vm.STACK_SIZE) }.message,
        )
    }

    @Test fun `write_palette and read_palette round-trip six-bit channels`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val packed = (16 shl 12) or (32 shl 6) or 5
        vm.callNative("write_palette", listOf(5, packed), Vm.STACK_SIZE)
        assertEquals(packed, vm.callNative("read_palette", listOf(5), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(16, 32, 5), host.dac.rgb.slice(15..17))
    }

    @Test fun `read_palette masks a negative colour index to eight bits`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val packed = (1 shl 12) or (2 shl 6) or 3
        vm.callNative("write_palette", listOf(-1, packed), Vm.STACK_SIZE)
        assertEquals(packed, vm.callNative("read_palette", listOf(255), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(1, 2, 3), host.dac.rgb.slice(765..767))
        val other = (4 shl 12) or (5 shl 6) or 6
        vm.callNative("write_palette", listOf(255, other), Vm.STACK_SIZE)
        assertEquals(other, vm.callNative("read_palette", listOf(-1), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(4, 5, 6), host.dac.rgb.slice(765..767))
    }

    @Test fun `write_palette ignores bits above the six-bit channels`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val packed = (16 shl 12) or (32 shl 6) or 5
        vm.callNative("write_palette", listOf(5, packed or (0x3F shl 18)), Vm.STACK_SIZE)
        assertEquals(packed, vm.callNative("read_palette", listOf(5), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(16, 32, 5), host.dac.rgb.slice(15..17))
    }

    @Test fun `write_palette and read_palette mask the colour index to eight bits`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val packed = (16 shl 12) or (32 shl 6) or 5
        vm.callNative("write_palette", listOf(261, packed), Vm.STACK_SIZE)
        assertEquals(packed, vm.callNative("read_palette", listOf(261), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(16, 32, 5), host.dac.rgb.slice(15..17))
        val zero = (1 shl 12) or (2 shl 6) or 3
        vm.callNative("write_palette", listOf(256, zero), Vm.STACK_SIZE)
        assertEquals(zero, vm.callNative("read_palette", listOf(0), Vm.STACK_SIZE))
        assertEquals(zero, vm.callNative("read_palette", listOf(256), Vm.STACK_SIZE))
        assertEquals(listOf<Byte>(1, 2, 3), host.dac.rgb.slice(0..2))
    }

    @Test fun `read_palette masks indexes past 255 to their low byte`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val first = (1 shl 12) or (2 shl 6) or 3
        val last = (63 shl 12) or (0 shl 6) or 21
        vm.callNative("write_palette", listOf(0, first), Vm.STACK_SIZE)
        vm.callNative("write_palette", listOf(255, last), Vm.STACK_SIZE)
        assertEquals(first, vm.callNative("read_palette", listOf(256), Vm.STACK_SIZE))
        assertEquals(last, vm.callNative("read_palette", listOf(511), Vm.STACK_SIZE))
    }

    @Test fun `color_fade and pixel_fade fault on a free window without waiting`() = runTest {
        val waits = mutableListOf<Int>()
        val res = syntheticGame(emptyList(), listOf("color_fade", "pixel_fade"))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val color = assertFailsWith<VmFault> { vm.callNative("color_fade", listOf(9, 0), Vm.STACK_SIZE) }
        assertEquals("window 9 is not assigned", color.message)
        val pixel = assertFailsWith<VmFault> { vm.callNative("pixel_fade", listOf(1, 9, 5), Vm.STACK_SIZE) }
        assertEquals("window 9 is not assigned", pixel.message)
        assertEquals(emptyList(), waits)
    }

    @Test fun `pixel_fade copies the source page and waits the requested vblanks`() = runTest {
        val res = syntheticGame(emptyList())
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        host.screen.pane(WindowId.PAGE2).put(0, 0, 8)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("pixel_fade", listOf(1, 0, 5), Vm.STACK_SIZE)
        assertEquals(8, host.screen.page1[0, 0])
        assertEquals(listOf(5), waits)
    }

    @Test fun `pixel_fade clamps a negative wait to zero`() = runTest {
        val res = syntheticGame(emptyList())
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        host.screen.pane(WindowId.PAGE2).put(0, 0, 8)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("pixel_fade", listOf(1, 0, -5), Vm.STACK_SIZE)
        assertEquals(8, host.screen.page1[0, 0])
        assertEquals(listOf(0), waits)
    }

    @Test fun `set_palette of 256 colours waits 16 vblanks, of 32 waits 2`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().shtc(0).push().shtc(52).op(CALL).u8(2)
            op(RCRS).u16(0).push().shtc(2).push().shtc(53).op(CALL).u8(2)
            end()
            ObjectSpec(10, "pal", exports = listOf("M:0" to "$create"), imports = listOf("C:set_palette" to "0"), body = build())
        }
        val waits = mutableListOf<Int>()
        val res = gameWith(listOf(script), listOf("set_palette"))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(listOf(16, 2), waits)
        assertEquals(6, host.fades.lookaside(0, 1)!![7].toInt() and 0xFF)
        assertEquals(0xC1, host.fades.lookaside(2, 1)!![0xC0].toInt() and 0xFF)
        assertEquals(0x10, host.fades.lookaside(2, 1)!![0x10].toInt() and 0xFF)
    }

    @Test fun `set_palette rounds small palettes up to one vblank per started sixteen colours`() = runTest {
        val waits = mutableListOf<Int>()
        val res = syntheticGame(
            emptyList(),
            listOf("set_palette"),
            extra = mapOf(60 to palette(1, 11), 61 to palette(17, 11)),
        )
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_palette", listOf(0, 60), Vm.STACK_SIZE))
        assertEquals(1, host.fades.lookaside(0, 0)!![0].toInt())
        assertEquals(1, host.fades.lookaside(0, 0)!![1].toInt())
        assertEquals(0, vm.callNative("set_palette", listOf(0, 61), Vm.STACK_SIZE))
        assertEquals(listOf(16, 16, 16), host.dac.rgb.slice(16 * 3..16 * 3 + 2).map { it.toInt() })
        assertEquals(listOf(1, 2), waits)
    }

    @Test fun `set_palette with a missing resource faults without waiting`() = runTest {
        val waits = mutableListOf<Int>()
        val res = gameWith(emptyList(), listOf("set_palette"))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("set_palette", listOf(0, 99), Vm.STACK_SIZE) }
        assertEquals("res 99 does not exist", err.message)
        assertEquals(emptyList(), waits)
    }

    @Test fun `set_palette with a palette too large for its region faults without waiting`() = runTest {
        val waits = mutableListOf<Int>()
        val res = syntheticGame(emptyList(), listOf("set_palette"), extra = mapOf(60 to palette(17, 11)))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("set_palette", listOf(1, 60), Vm.STACK_SIZE) }
        assertEquals("a palette of 17 colours does not fit region 1", err.message)
        assertEquals(emptyList(), waits)
        for (i in 0 until 16) {
            val at = (0xB0 + i) * 3
            assertEquals(listOf<Byte>(0, 0, 0), host.dac.rgb.slice(at..at + 2), "colour ${0xB0 + i}")
        }
    }

    @Test fun `set_palette with zero colours faults without waiting`() = runTest {
        val waits = mutableListOf<Int>()
        val res = syntheticGame(
            emptyList(),
            listOf("set_palette"),
            extra = mapOf(60 to Le().u16(0).toByteArray()),
        )
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("set_palette", listOf(0, 60), Vm.STACK_SIZE) }
        assertEquals("set_palette: palette: has 0 colours", err.message)
        assertEquals(emptyList(), waits)
    }

    @Test fun `set_palette with a channel past six bits faults without waiting`() = runTest {
        val bad = palette(1, 11).also { it[26] = 64 }
        val waits = mutableListOf<Int>()
        val res = syntheticGame(emptyList(), listOf("set_palette"), extra = mapOf(60 to bad))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("set_palette", listOf(0, 60), Vm.STACK_SIZE) }
        assertEquals("set_palette: palette: colour 0 is (64,0,0), past 6 bits", err.message)
        assertTrue(err.cause is ResFormatException)
        assertEquals("palette: colour 0 is (64,0,0), past 6 bits", err.cause?.message)
        assertEquals(emptyList(), waits)
        assertContentEquals(ByteArray(Dac.COLOURS * 3), host.dac.rgb)
    }

    @Test fun `set_palette with an out-of-range region faults`() = runTest {
        val res = gameWith(emptyList(), listOf("set_palette"))
        val waits = mutableListOf<Int>()
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (region in listOf(-1, 5)) {
            val err = assertFailsWith<VmFault> { vm.callNative("set_palette", listOf(region, 52), Vm.STACK_SIZE) }
            assertEquals("palette region $region is outside 0..4", err.message)
        }
        assertEquals(emptyList(), waits)
        assertContentEquals(ByteArray(Dac.COLOURS * 3), host.dac.rgb)
        assertEquals(0L, host.dac.version)
    }

    @Test fun `set_palette region 1 and 3 write from their first colours`() = runTest {
        val waits = mutableListOf<Int>()
        val res = syntheticGame(
            emptyList(),
            listOf("set_palette"),
            extra = mapOf(60 to palette(16, 11), 61 to palette(32, 11)),
        )
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_palette", listOf(1, 60), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("set_palette", listOf(3, 61), Vm.STACK_SIZE))
        assertEquals(listOf(1, 2), waits)
        assertEquals(listOf<Byte>(15, 15, 15), host.dac.rgb.slice((0xB0 + 15) * 3..(0xB0 + 15) * 3 + 2))
        assertEquals(listOf<Byte>(31, 31, 31), host.dac.rgb.slice((0xE0 + 31) * 3..(0xE0 + 31) * 3 + 2))
        assertEquals(0xB1, host.fades.lookaside(1, 0)!![0xB0].toInt() and 0xFF)
        assertEquals(0xE1, host.fades.lookaside(3, 0)!![0xE0].toInt() and 0xFF)
    }

    @Test fun `set_palette region 4 writes 80 colours and waits five vblanks`() = runTest {
        val waits = mutableListOf<Int>()
        val res = gameWith(emptyList(), listOf("set_palette"))
        val host = Host(res, Clock { waits.add(it) }, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("set_palette", listOf(4, 57), Vm.STACK_SIZE))
        assertEquals(listOf(5), waits)
        assertEquals(listOf<Byte>(15, 15, 15), host.dac.rgb.slice((0xB0 + 15) * 3..(0xB0 + 15) * 3 + 2))
        assertEquals(listOf<Byte>(15, 15, 15), host.dac.rgb.slice((0xB0 + 79) * 3..(0xB0 + 79) * 3 + 2))
        for (region in 0 until FadeTables.REGIONS) {
            assertEquals(List<ByteArray?>(FadeTables.LEVELS) { null }, host.fades[region], "region $region")
        }
    }

    @Test fun `init_interface after a hide shows the pointer on the next show`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // hide_mouse
            op(RCRS).u16(1).op(CALL).u8(0) // init_interface
            op(RCRS).u16(2).push().shtc(54).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(7) // set_mouse_pointer
            op(RCRS).u16(3).op(CALL).u8(0) // show_mouse
            end()
            ObjectSpec(
                10,
                "ptr",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:hide_mouse" to "0",
                    "C:init_interface" to "1",
                    "C:set_mouse_pointer" to "2",
                    "C:show_mouse" to "3",
                ),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("hide_mouse", "init_interface", "set_mouse_pointer", "show_mouse"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertTrue(host.pointer.visible)
    }

    @Test fun `an unknown native is UnimplementedNative with its name`() = runTest {
        val res = gameWith(listOf(callScript(10, "load_level", emptyList())), listOf("load_level"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        val ex = assertFailsWith<UnimplementedNative> {
            vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
        }
        assertEquals("load_level", ex.name)
    }

    @Test fun `init_graphics clears windows, pages and text state`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().shtc(1).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(10).push().shtc(10).op(CALL).u8(6) // assign_subwindow(1, 0, 0, 0, 10, 10)
            op(RCRS).u16(1).push().shtc(0).push().shtc(7).op(CALL).u8(2) // wipe_window(0, 7)
            op(RCRS).u16(2).push().shtc(0).push().shtc(0).op(CALL).u8(2) // text_window(0, 0)
            op(RCRS).u16(3).push().shtc(0).push().shtc(50).push().shtc(0).op(CALL).u8(3) // text_style(0, 50, 0)
            op(RCRS).u16(4).push().shtc(0).push().shtc(5).push().shtc(6).op(CALL).u8(3) // text_xy(0, 5, 6)
            op(RCRS).u16(5).op(CALL).u8(0) // init_graphics()
            end()
            ObjectSpec(
                10,
                "reset",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:assign_subwindow" to "0",
                    "C:wipe_window" to "1",
                    "C:text_window" to "2",
                    "C:text_style" to "3",
                    "C:text_xy" to "4",
                    "C:init_graphics" to "5",
                ),
                body = build(),
            )
        }
        val res = gameWith(
            listOf(script),
            listOf("assign_subwindow", "wipe_window", "text_window", "text_style", "text_xy", "init_graphics"),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(null, host.screen.paneOrNull(WindowId(4)))
        assertEquals(0, host.screen.page1[0, 0])
        assertEquals(0, host.text.textX(TextWindowId(0)))
        assertEquals(0, host.text.textY(TextWindowId(0)))
    }

    @Test fun `shutdown_interface disables input and hides the pointer`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // init_interface()
            op(RCRS).u16(1).push().shtc(54).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(0).op(CALL).u8(7) // set_mouse_pointer(54,0,0,0,0,0,0)
            op(RCRS).u16(2).op(CALL).u8(0) // show_mouse()
            op(RCRS).u16(3).op(CALL).u8(0) // shutdown_interface()
            end()
            ObjectSpec(
                10,
                "iface",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:init_interface" to "0",
                    "C:set_mouse_pointer" to "1",
                    "C:show_mouse" to "2",
                    "C:shutdown_interface" to "3",
                ),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("init_interface", "set_mouse_pointer", "show_mouse", "shutdown_interface"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertFalse(host.input.enabled)
        assertFalse(host.pointer.visible)
    }

    @Test fun `destroy_object cancels the object's requests and releases its windows`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().shtc(1).push().shtc(0).push().shtc(0).push().shtc(0).push().shtc(10).push().shtc(10).op(CALL).u8(6)
            op(RCRS).u16(1).push().shtc(1).push().shtc(5).push().shtc(17).push().shtc(65).op(CALL).u8(4)
            end()
            ObjectSpec(
                10,
                "owned",
                exports = listOf("M:0" to "$create"),
                imports = listOf("C:assign_subwindow" to "0", "C:notify" to "1"),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("assign_subwindow", "notify"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createProgram(ObjectIndex(1), ResourceId(10))

        val pane = assertNotNull(host.screen.paneOrNull(WindowId(4)))
        assertEquals(0, pane.x0)
        assertEquals(0, pane.y0)
        assertEquals(10, pane.x1)
        assertEquals(10, pane.y1)
        assertEquals(1, host.notifications.requests(EventType.KEYDOWN).size)

        vm.destroyObject(ObjectIndex(1))

        assertNull(host.screen.paneOrNull(WindowId(4)))
        assertEquals(0, host.notifications.requests(EventType.KEYDOWN).size)
    }

    @Test fun `set_x2 updates the window right edge and color_fade copies src to dst`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().shtc(1).push().shtc(0).push().shtc(10).push().shtc(20).push().shtc(30).push().shtc(40).op(CALL).u8(6) // assign_subwindow -> 4
            op(RCRS).u16(1).push().shtc(4).push().shtc(55).op(CALL).u8(2) // set_x2(4, 55)
            op(RCRS).u16(2).push().shtc(1).push().shtc(9).op(CALL).u8(2) // wipe_window(PAGE2, 9)
            op(RCRS).u16(3).push().shtc(1).push().shtc(0).op(CALL).u8(2) // color_fade(PAGE2, PAGE1)
            end()
            ObjectSpec(
                10,
                "gfx",
                exports = listOf("M:0" to "$create"),
                imports = listOf(
                    "C:assign_subwindow" to "0",
                    "C:set_x2" to "1",
                    "C:wipe_window" to "2",
                    "C:color_fade" to "3",
                ),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("assign_subwindow", "set_x2", "wipe_window", "color_fade"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals(55, host.screen.pane(WindowId(4)).x1)
        assertEquals(9, host.screen.page1[0, 0])
    }

    @Test fun `savegame_title writes high title bytes as single bytes`() = runTest {
        val res = syntheticGame(emptyList(), listOf("savegame_title"))
        val raw = byteArrayOf('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to raw)).also { it.readDirectory() }
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val ptr = vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals(
            listOf<Byte>('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), 0),
            (0 until 5).map { vm.memory.u8(VmPointer(ptr + it)).toByte() },
        )
    }

    @Test fun `savegame_title reuses each VM memory buffer and isolates VMs`() = runTest {
        val saves = SaveStore()
        saves.setTitle(SaveSlot(0), "First")
        val res = syntheticGame(emptyList(), listOf("savegame_title"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm1 = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val p1 = vm1.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals("First", vm1.memory.cString(VmPointer(p1)))

        saves.setTitle(SaveSlot(0), "Second")
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val p2 = vm2.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals("Second", vm2.memory.cString(VmPointer(p2)))
        assertEquals("First", vm1.memory.cString(VmPointer(p1)))

        val p1Again = vm1.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals(p1, p1Again)
        assertEquals("First", vm1.memory.cString(VmPointer(p1Again)))
    }

    @Test fun `save title edits in the returned buffer are kept and written by write_save_directory`() = runTest {
        val dir = (0 until SaveSlot.NUM_SAVEGAMES).joinToString("\r\n", postfix = "\r\n") { "____________" }
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to dir.encodeToByteArray())).also { it.readDirectory() }
        val res = syntheticGame(emptyList(), listOf("read_save_directory", "savegame_title", "write_save_directory"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        val ptr = vm.callNative("savegame_title", listOf(2), Vm.STACK_SIZE)
        assertEquals("____________", vm.memory.cString(VmPointer(ptr)))
        for ((i, c) in "test save".withIndex()) vm.memory.setU8(VmPointer(ptr + i), c.code)
        vm.memory.setU8(VmPointer(ptr + 9), 0)
        assertEquals(ptr, vm.callNative("savegame_title", listOf(2), Vm.STACK_SIZE))
        assertEquals("test save", vm.memory.cString(VmPointer(ptr)))
        vm.callNative("write_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals("test save", host.saves.title(SaveSlot(2)))
        assertEquals("test save", host.saves.read(SaveStore.SAVEDIR_NAME)!!.decodeToString().split("\r\n")[2])

        host.saves.setTitle(SaveSlot(2), "disk title")
        host.saves.writeDirectory()
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals(ptr, vm.callNative("savegame_title", listOf(2), Vm.STACK_SIZE))
        assertEquals("disk title", vm.memory.cString(VmPointer(ptr)))
    }

    @Test fun `savegame_title writes a 26 character title and its terminator`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        host.saves.setTitle(SaveSlot(0), "X".repeat(40))
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val ptr = vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals("X".repeat(26), vm.memory.cString(VmPointer(ptr)))
        assertEquals('X'.code, vm.memory.u8(VmPointer(ptr + 25)))
        assertEquals(0, vm.memory.u8(VmPointer(ptr + 26)))
    }

    @Test fun `set_savegame_title preserves high bytes in the directory file`() = runTest {
        val res = syntheticGame(emptyList(), listOf("set_savegame_title", "write_save_directory"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, byte) in byteArrayOf('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte()).withIndex()) {
            vm.memory.setU8(VmPointer(0x100 + i), byte.toInt() and 0xFF)
        }
        vm.memory.setU8(VmPointer(0x104), 0)
        vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE)
        vm.callNative("write_save_directory", emptyList(), Vm.STACK_SIZE)
        val raw = host.saves.read(SaveStore.SAVEDIR_NAME)!!
        assertEquals(
            listOf<Byte>(
                'C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(),
                '\r'.code.toByte(), '\n'.code.toByte(),
            ),
            raw.take(6),
        )
    }

    @Test fun `set_savegame_title accepts the last slot 11`() = runTest {
        val res = syntheticGame(emptyList(), listOf("set_savegame_title"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'X'.code)
        vm.memory.setU8(VmPointer(0x101), 0)
        val slot = SaveSlot.NUM_SAVEGAMES - 1
        assertEquals(0, vm.callNative("set_savegame_title", listOf(0x100, slot), Vm.STACK_SIZE))
        assertEquals("X", host.saves.title(SaveSlot(slot)))
    }

    @Test fun `set_savegame_title keeps the old title when the new one has a line break`() = runTest {
        val res = syntheticGame(emptyList(), listOf("set_savegame_title"))
        val host = Host(res, Clock {}, {}, saves = SaveStore(mapOf(
            "SAVEGAME.DIR" to "Keep\r\n".encodeToByteArray() + "\r\n".repeat(11).encodeToByteArray(),
        )).also { it.readDirectory() })
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "Bad\nName".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x108), 0)
        val err = assertFailsWith<VmFault> {
            vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE)
        }
        assertEquals("save title contains a line break", err.message)
        assertEquals("Keep", host.saves.title(SaveSlot(0)))
    }

    @Test fun `set_savegame_title with an empty string clears the title`() = runTest {
        val res = syntheticGame(emptyList())
        val saves = SaveStore()
        saves.setTitle(SaveSlot(0), "Old")
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 0)
        vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE)
        assertEquals("", host.saves.title(SaveSlot(0)))
    }

    @Test fun `set_savegame_title truncates a long title`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        repeat(40) { vm.memory.setU8(VmPointer(0x100 + it), 'X'.code) }
        vm.memory.setU8(VmPointer(0x128), 0)
        vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE)
        val ptr = vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals("X".repeat(SaveSlot.MAX_TITLE_LEN), vm.memory.cString(VmPointer(ptr)))
        assertEquals(0, vm.memory.u8(VmPointer(ptr + SaveSlot.MAX_TITLE_LEN)))
    }

    @Test fun `set_savegame_title stops at the first NUL in the title pointer`() = runTest {
        val res = syntheticGame(emptyList(), listOf("set_savegame_title"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "Hi".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x102), 0)
        for ((i, c) in "IGNORED".withIndex()) vm.memory.setU8(VmPointer(0x103 + i), c.code)
        assertEquals(0, vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE))
        assertEquals("Hi", host.saves.title(SaveSlot(0)))
    }

    @Test fun `set_savegame_title rejects line breaks`() = runTest {
        val res = syntheticGame(emptyList(), listOf("set_savegame_title"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in "A\nB".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        vm.memory.setU8(VmPointer(0x103), 0)
        val err = assertFailsWith<VmFault> {
            vm.callNative("set_savegame_title", listOf(0x100, 0), Vm.STACK_SIZE)
        }
        assertEquals("save title contains a line break", err.message)
        assertEquals("", host.saves.title(SaveSlot(0)))
    }

    @Test fun `set_savegame_title rejects an out-of-range slot`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), 'H'.code)
        vm.memory.setU8(VmPointer(0x101), 0)
        val high = assertFailsWith<VmFault> { vm.callNative("set_savegame_title", listOf(0x100, 12), Vm.STACK_SIZE) }
        assertEquals("save slot 12 is out of range", high.message)
        val low = assertFailsWith<VmFault> { vm.callNative("set_savegame_title", listOf(0x100, -1), Vm.STACK_SIZE) }
        assertEquals("save slot -1 is out of range", low.message)
    }

    @Test fun `savegame_title lays out all twelve slots without overlap`() = runTest {
        val lines = (0 until SaveSlot.NUM_SAVEGAMES).joinToString("\r\n", postfix = "\r\n") { "Slot$it" }
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to lines.encodeToByteArray())).also { it.readDirectory() }
        val res = syntheticGame(emptyList(), listOf("savegame_title"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val ptrs = (0 until SaveSlot.NUM_SAVEGAMES).map {
            vm.callNative("savegame_title", listOf(it), Vm.STACK_SIZE)
        }
        assertEquals(SaveSlot.NUM_SAVEGAMES, ptrs.toSet().size)
        for (i in 0 until SaveSlot.NUM_SAVEGAMES) {
            assertEquals("Slot$i", vm.memory.cString(VmPointer(ptrs[i])), "slot $i")
        }
    }

    @Test fun `savegame_title writes high title bytes for every slot`() = runTest {
        val dir = Le()
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            dir.latin1("Slot$slot\u00E9").u8(13).u8(10)
        }
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to dir.toByteArray())).also { it.readDirectory() }
        val res = syntheticGame(emptyList(), listOf("savegame_title"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
            val ptr = vm.callNative("savegame_title", listOf(slot), Vm.STACK_SIZE)
            assertEquals("Slot$slot\u00E9", vm.memory.cString(VmPointer(ptr)), "slot $slot")
        }
    }

    @Test fun `savegame_title reads the last slot 11`() = runTest {
        val lines = (0 until SaveSlot.NUM_SAVEGAMES).joinToString("\r\n", postfix = "\r\n") { "Slot $it" }
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to lines.encodeToByteArray())).also { it.readDirectory() }
        val res = syntheticGame(emptyList(), listOf("savegame_title"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val ptr = vm.callNative("savegame_title", listOf(SaveSlot.NUM_SAVEGAMES - 1), Vm.STACK_SIZE)
        assertEquals("Slot 11", vm.memory.cString(VmPointer(ptr)))
    }

    @Test fun `savegame_title writes an empty string for a blank title`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val ptr = vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals(0x10010000, ptr)
        assertEquals("", vm.memory.cString(VmPointer(ptr)))
    }

    @Test fun `savegame_title rejects an out-of-range slot`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val high = assertFailsWith<VmFault> { vm.callNative("savegame_title", listOf(12), Vm.STACK_SIZE) }
        assertEquals("save slot 12 is out of range", high.message)
        val low = assertFailsWith<VmFault> { vm.callNative("savegame_title", listOf(-1), Vm.STACK_SIZE) }
        assertEquals("save slot -1 is out of range", low.message)
    }

    @Test fun `read_save_directory preserves high byte titles`() = runTest {
        val raw = byteArrayOf('C'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        val res = syntheticGame(emptyList(), listOf("read_save_directory"))
        val host = Host(res, Clock {}, {}, saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to raw)))
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals("Caf\u00E9", host.saves.title(SaveSlot(0)))
    }

    @Test fun `read_save_directory faults on a NUL title`() = runTest {
        val bytes = "A\u0000B".encodeToByteArray()
        val saves = SaveStore(mapOf("SAVEGAME.DIR" to bytes))
        saves.setTitle(SaveSlot(0), "Old")
        val res = syntheticGame(emptyList(), listOf("read_save_directory"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE) }
        assertEquals("save title contains a NUL", err.message)
        assertEquals("Old", host.saves.title(SaveSlot(0)))
    }

    @Test fun `read_save_directory faults on a bare carriage return`() = runTest {
        val raw = byteArrayOf('A'.code.toByte(), '\r'.code.toByte(), 'B'.code.toByte())
        val saves = SaveStore(mapOf(SaveStore.SAVEDIR_NAME to raw))
        saves.setTitle(SaveSlot(0), "Old")
        val res = syntheticGame(emptyList(), listOf("read_save_directory"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE) }
        assertEquals("save title contains a line break", err.message)
        assertEquals("Old", host.saves.title(SaveSlot(0)))
    }

    @Test fun `read_save_directory truncates long titles to 26 characters`() = runTest {
        val raw = ("A".repeat(30) + "\r\n").encodeToByteArray()
        val res = syntheticGame(emptyList(), listOf("read_save_directory"))
        val host = Host(res, Clock {}, {}, saves = SaveStore(mapOf("SAVEGAME.DIR" to raw)))
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals("A".repeat(26), host.saves.title(SaveSlot(0)))
    }

    @Test fun `read_save_directory ignores invalid extra lines beyond twelve slots`() = runTest {
        val text = (0 until 12).joinToString("\r\n") { "Slot$it" } + "\r\nBad\u0000Line\r\n"
        val saves = SaveStore(mapOf("SAVEGAME.DIR" to text.encodeToByteArray()))
        val res = syntheticGame(emptyList(), listOf("read_save_directory"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals("Slot0", host.saves.title(SaveSlot(0)))
        assertEquals("Slot11", host.saves.title(SaveSlot(11)))
    }

    @Test fun `read_save_directory clears titles from an empty directory file`() = runTest {
        val saves = SaveStore(mapOf("SAVEGAME.DIR" to ByteArray(0)))
        saves.setTitle(SaveSlot(0), "Old")
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        assertEquals("", host.saves.title(SaveSlot(0)))
    }

    @Test fun `read_save_directory faults when the directory file is missing`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE) }
        assertEquals("SAVEGAME.DIR is missing", err.message)
    }

    @Test fun `read_save_directory and savegame_title return a readable VM pointer`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).op(CALL).u8(0) // read_save_directory()
            op(RCRS).u16(1).push().shtc(0).op(CALL).u8(1) // savegame_title(0)
            end()
            ObjectSpec(
                10,
                "saves",
                exports = listOf("M:0" to "$create"),
                imports = listOf("C:read_save_directory" to "0", "C:savegame_title" to "1"),
                body = build(),
            )
        }
        val dir = ("Quick Start Party\r\n" + "Empty\r\n".repeat(11)).encodeToByteArray()
        val saves = dev.pelotasplus.eob3.engine.save.SaveStore(mapOf("SAVEGAME.DIR" to dir))
        val res = gameWith(listOf(script), listOf("read_save_directory", "savegame_title"))
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        val ptr = vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())
        assertEquals("Quick Start Party", vm.memory.cString(dev.pelotasplus.eob3.engine.vm.VmPointer(ptr)))
    }

    @Test fun `missing native arguments are wrapped in VmFault`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (name in listOf(
            "draw_dot", "get_text_x", "savegame_title", "solid_bar_graph",
            "sprint", "visible_bitmap_rect", "draw_bitmap", "write_palette", "set_palette",
            "do_dots", "do_ice", "flush_event_queue", "light_fade",
            "post_event", "send_event",
        )) {
            val err = assertFailsWith<VmFault> { vm.callNative(name, emptyList(), Vm.STACK_SIZE) }
            assertEquals("$name: missing argument 0", err.message, name)
            assertTrue(err.cause is IndexOutOfBoundsException, name)
        }
        val partial = assertFailsWith<VmFault> { vm.callNative("draw_dot", listOf(0), Vm.STACK_SIZE) }
        assertEquals("draw_dot: missing argument 1", partial.message)
        assertTrue(partial.cause is IndexOutOfBoundsException)
    }

    @Test fun `sound natives report missing arguments at the first one used`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cases = listOf(
            "load_sound_block" to listOf(emptyList(), listOf(0), listOf(0, 1)),
            "sound_effect" to listOf(emptyList()),
            "play_sequence" to listOf(emptyList(), listOf(0), listOf(0, 1)),
            "set_sound_status" to listOf(emptyList()),
        )
        for ((name, argsList) in cases) {
            for (args in argsList) {
                val err = assertFailsWith<VmFault> { vm.callNative(name, args, Vm.STACK_SIZE) }
                assertEquals("$name: missing argument ${args.size}", err.message)
                assertTrue(err.cause is IndexOutOfBoundsException)
            }
        }
    }

    @Test fun `short native argument lists report the first missing index`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cases = listOf(
            "sprint" to listOf(0),
            "visible_bitmap_rect" to listOf(10, 20),
            "draw_bitmap" to listOf(0, 54),
            "set_palette" to listOf(0),
            "write_palette" to listOf(0),
            "do_dots" to listOf(0, 1, 2, 3, 4),
            "do_ice" to listOf(0, 1, 2, 3),
            "flush_event_queue" to listOf(0),
            "draw_line" to listOf(0),
        )
        for ((name, args) in cases) {
            val err = assertFailsWith<VmFault> { vm.callNative(name, args, Vm.STACK_SIZE) }
            assertEquals("$name: missing argument ${args.size}", err.message, name)
            assertTrue(err.cause is IndexOutOfBoundsException, name)
        }
    }

    @Test fun `more native calls report missing arguments`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val names = listOf(
            "assign_window", "assign_subwindow", "release_window", "refresh_window", "mouse_in_window",
            "set_mouse_pointer", "set_wait_pointer", "text_window", "text_style", "text_xy", "text_color",
            "print", "home", "char_width", "font_height", "crout", "text_refresh_window",
            "get_x1", "get_x2", "get_y1", "get_y2", "set_x1", "set_x2", "set_y1", "set_y2",
            "notify", "cancel", "step_X", "step_Y", "step_FDIR", "step_square_X", "step_square_Y",
            "step_region", "distance", "seek_direction", "spell_request", "spell_list",
            "load_string", "load_resource", "string_len", "string_compare", "string_force_lower",
            "string_force_upper", "copy_string", "strval", "savegame_title", "set_savegame_title",
            "restore_items", "restore_level_objects", "resume_items", "resume_level", "save_game",
            "suspend_game", "change_level", "wipe_window", "draw_rectangle", "fill_rectangle",
            "hash_rectangle", "color_fade", "pixel_fade", "read_palette", "magic_field", "dice",
            "rnd", "absv", "minv", "maxv", "dprint",
        )
        val firstMissing = mapOf("rnd" to 1)
        for (name in names) {
            val index = firstMissing[name] ?: 0
            val err = assertFailsWith<VmFault> { vm.callNative(name, emptyList(), Vm.STACK_SIZE) }
            assertEquals("$name: missing argument $index", err.message, name)
            assertTrue(err.cause is IndexOutOfBoundsException, name)
        }
    }

    @Test fun `malformed resource data is wrapped in VmFault at the native boundary`() = runTest {
        val res = syntheticGame(
            emptyList(),
            listOf("set_palette", "set_mouse_pointer", "get_bitmap_height", "text_style"),
            extra = mapOf(60 to ByteArray(0)),
        )
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val cases = listOf(
            Triple("set_palette", listOf(0, 60), "set_palette: palette: needs 2 bytes at 0, has 0") to
                "palette: needs 2 bytes at 0, has 0",
            Triple("set_mouse_pointer", listOf(60, 0, 0, 0), "set_mouse_pointer: bitmap: needs 4 bytes at 0, has 0") to
                "bitmap: needs 4 bytes at 0, has 0",
            Triple("get_bitmap_height", listOf(60, 0), "get_bitmap_height: bitmap: needs 4 bytes at 0, has 0") to
                "bitmap: needs 4 bytes at 0, has 0",
            Triple("text_style", listOf(0, 60, 0), "text_style: font: needs 2 bytes at 0, has 0") to
                "font: needs 2 bytes at 0, has 0",
        )
        for ((case, cause) in cases) {
            val (name, args, message) = case
            val err = assertFailsWith<VmFault> { vm.callNative(name, args, Vm.STACK_SIZE) }
            assertEquals(message, err.message, name)
            assertTrue(err.cause is ResFormatException, name)
            assertEquals(cause, err.cause?.message, name)
        }
    }

    @Test fun `missing resources are VM faults, not illegal arguments`() = runTest {
        val paletteRes = gameWith(listOf(callScript(10, "set_palette", listOf(0, 99))), listOf("set_palette"))
        val host = Host(paletteRes, Clock {}, {})
        val vm = Vm(paletteRes, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
        assertEquals("res 99 does not exist", err.message)

        val bitmapRes = gameWith(listOf(callScript(10, "draw_bitmap", listOf(0, 99, 0, 0, 0, 0, 0, 0, 0))), listOf("draw_bitmap"))
        val host2 = Host(bitmapRes, Clock {}, {})
        val vm2 = Vm(bitmapRes, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        vm2.createInstance(ObjectIndex(1), ResourceId(10))
        val err2 = assertFailsWith<VmFault> { vm2.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
        assertEquals("res 99 does not exist", err2.message)

        val loadRes = gameWith(listOf(callScript(10, "load_resource", listOf(0x100, 99))), listOf("load_resource"))
        val host3 = Host(loadRes, Clock {}, {})
        val vm3 = Vm(loadRes, RuntimeNatives(HostNatives(host3)), onDestroyed = host3::objectDestroyed)
        vm3.createInstance(ObjectIndex(1), ResourceId(10))
        val err3 = assertFailsWith<VmFault> { vm3.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
        assertEquals("res 99 does not exist", err3.message)
    }

    @Test fun `restore_items and restore_level_objects reject invalid save slots`() = runTest {
        val res = syntheticGame(emptyList(), listOf("restore_items", "restore_level_objects"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for (name in listOf("restore_items", "restore_level_objects")) {
            for (slot in listOf(-1, SaveSlot.NUM_SAVEGAMES + 1)) {
                val args = if (name == "restore_items") listOf(slot) else listOf(slot, 1)
                val err = assertFailsWith<VmFault> { vm.callNative(name, args, Vm.STACK_SIZE) }
                assertEquals("save slot $slot is out of range", err.message, "$name $slot")
            }
        }
    }

    @Test fun `resume_items rejects an object range outside the list`() = runTest {
        val res = syntheticGame(emptyList(), listOf("resume_items"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((first, last) in listOf(-1 to 0, 0 to ObjectIndex.NUM_OBJECTS)) {
            val err = assertFailsWith<VmFault> { vm.callNative("resume_items", listOf(first, last, 0), Vm.STACK_SIZE) }
            assertEquals("object range $first..$last is outside the object list", err.message)
        }
    }

    @Test fun `restore and resume natives fault when their files are missing`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(
            "context file ITEMS_00.BIN is missing",
            assertFailsWith<VmFault> { vm.callNative("restore_items", listOf(0), Vm.STACK_SIZE) }.message,
        )
        assertEquals(
            "context file ITEMS.TMP is missing",
            assertFailsWith<VmFault> { vm.callNative("resume_items", listOf(0, 1, 0), Vm.STACK_SIZE) }.message,
        )
        assertEquals(
            "context file LVL01.TMP is missing",
            assertFailsWith<VmFault> { vm.callNative("resume_level", listOf(1), Vm.STACK_SIZE) }.message,
        )
    }

    @Test fun `restore_items accepts the last slot 12`() = runTest {
        val res = syntheticGame(emptyList())
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        saveRange(setup, store, "ITEMS_${SaveSlot.NUM_SAVEGAMES}.BIN", FIRST_ITEM, LAST_ITEM)
        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("restore_items", listOf(SaveSlot.NUM_SAVEGAMES), Vm.STACK_SIZE))
    }

    @Test fun `restore_level_objects accepts the last slot 12`() = runTest {
        val res = syntheticGame(emptyList())
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        for (lvl in 1..NUM_LEVELS) {
            saveRange(setup, store, lvlBinName(lvl, SaveSlot.NUM_SAVEGAMES), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        }
        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(
            0,
            vm.callNative("restore_level_objects", listOf(SaveSlot.NUM_SAVEGAMES, 1), Vm.STACK_SIZE),
        )
        assertNotNull(host.saves.read(lvlTmpName(2)))
        assertNull(host.saves.read(lvlTmpName(1)))
    }

    @Test fun `restore_items and resume_items load item ranges from their files`() = runTest {
        val item = ObjectSpec(10, "item", staticSize = 4)
        val res = syntheticGame(listOf(item))
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val saved = setup.createInstance(ObjectIndex(5), ResourceId(10))
        setup.memory.setU16(saved.memory + 4, 0x1234)
        val slotStore = SaveStore()
        saveRange(setup, slotStore, "ITEMS_00.BIN", FIRST_ITEM, LAST_ITEM)
        val tmpStore = SaveStore()
        saveRange(setup, tmpStore, ITM_TMP_NAME, FIRST_ITEM, LAST_ITEM)

        val host = Host(res, Clock {}, {}, saves = slotStore)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("restore_items", listOf(0), Vm.STACK_SIZE)
        assertEquals(0x1234, vm.memory.u16(vm.objects[5]!!.memory + 4))

        val host2 = Host(res, Clock {}, {}, saves = tmpStore)
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        vm2.callNative("resume_items", listOf(FIRST_ITEM, LAST_ITEM, 0), Vm.STACK_SIZE)
        assertEquals(0x1234, vm2.memory.u16(vm2.objects[5]!!.memory + 4))
    }

    @Test fun `restore_items releases entity windows and notifications but keeps program ones`() = runTest {
        val res = syntheticGame(listOf(ObjectSpec(10, "item", staticSize = 4)))
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        saveRange(setup, store, "ITEMS_00.BIN", FIRST_ITEM, LAST_ITEM)
        val host = Host(res, Clock {}, {}, saves = store)
        val entityWindow = host.screen.assignSubwindow(ObjectIndex(5), WindowId.PAGE1, 0, 0, 1, 1)
        val programWindow = host.screen.assignSubwindow(ObjectIndex(2001), WindowId.PAGE1, 0, 0, 1, 1)
        host.notifications.add(ObjectIndex(5), MessageNumber(5), EventType.KEYDOWN, -1)
        host.notifications.add(ObjectIndex(2001), MessageNumber(5), EventType.KEYDOWN, -1)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)

        assertEquals(
            "save slot -1 is out of range",
            assertFailsWith<VmFault> { vm.callNative("restore_items", listOf(-1), Vm.STACK_SIZE) }.message,
        )
        assertNotNull(host.screen.paneOrNull(entityWindow))
        assertEquals(listOf(ObjectIndex(5), ObjectIndex(2001)), host.notifications.requests(EventType.KEYDOWN).map { it.client })

        vm.callNative("restore_items", listOf(0), Vm.STACK_SIZE)
        assertNull(host.screen.paneOrNull(entityWindow))
        assertNotNull(host.screen.paneOrNull(programWindow))
        assertEquals(listOf(ObjectIndex(2001)), host.notifications.requests(EventType.KEYDOWN).map { it.client })
    }

    @Test fun `resume_items sends RESTORE only when restoring`() = runTest {
        val item = Asm().run {
            val restore = handler(2)
            op(RCRS).u16(0).push().shtc(7).op(CALL).u8(1).end()
            ObjectSpec(
                10,
                "item",
                staticSize = 4,
                exports = listOf("M:2" to "$restore"),
                imports = listOf("C:beep" to "0"),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(item), listOf("beep"))
        val store = SaveStore()
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val saved = setup.createInstance(ObjectIndex(5), ResourceId(10))
        setup.memory.setU16(saved.memory + 4, 0x1234)
        saveRange(setup, store, ITM_TMP_NAME, FIRST_ITEM, LAST_ITEM)
        val host = Host(res, Clock {}, {}, saves = store)
        val restores = mutableListOf<Int>()
        val hostNatives = HostNatives(host)
        val natives = RuntimeNatives(Natives { call, name, args ->
            if (name == "beep") {
                restores += args[0]
                0
            } else {
                hostNatives.call(call, name, args)
            }
        })
        val vm = Vm(res, natives, onDestroyed = host::objectDestroyed)

        vm.callNative("resume_items", listOf(FIRST_ITEM, LAST_ITEM, 0), Vm.STACK_SIZE)
        assertEquals(emptyList(), restores)
        assertEquals(0x1234, vm.memory.u16(vm.objects[5]!!.memory + 4))
        vm.callNative("resume_items", listOf(FIRST_ITEM, LAST_ITEM, 1), Vm.STACK_SIZE)
        assertEquals(listOf(7), restores)
    }

    @Test fun `read_initial_items loads slot zero items without sending RESTORE`() = runTest {
        val item = Asm().run {
            val restore = handler(2)
            op(RCRS).u16(0).push().shtc(9).op(CALL).u8(1).end()
            ObjectSpec(
                10,
                "item",
                staticSize = 4,
                exports = listOf("M:2" to "$restore"),
                imports = listOf("C:beep" to "0"),
                body = build(),
            )
        }
        val res = syntheticGame(listOf(item), listOf("beep"))
        val store = SaveStore()
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val saved = setup.createInstance(ObjectIndex(5), ResourceId(10))
        setup.memory.setU16(saved.memory + 4, 0x5678)
        saveRange(setup, store, itemsBinName(0), FIRST_ITEM, LAST_ITEM)
        val host = Host(res, Clock {}, {}, saves = store)
        val received = mutableListOf<Int>()
        val hostNatives = HostNatives(host)
        val natives = RuntimeNatives(Natives { call, name, args ->
            if (name == "beep") {
                received += args[0]
                0
            } else {
                hostNatives.call(call, name, args)
            }
        })
        val vm = Vm(res, natives, onDestroyed = host::objectDestroyed)
        vm.callNative("read_initial_items", emptyList(), Vm.STACK_SIZE)
        // resume_items sends RESTORE only when restoring proves this handler fires when asked.
        assertEquals(emptyList(), received)
        assertEquals(0x5678, vm.memory.u16(vm.objects[5]!!.memory + 4))
    }

    @Test fun `restore_level_objects faults when another level cannot be copied`() = runTest {
        val res = syntheticGame(listOf(ObjectSpec(10, "levelObj", staticSize = 4)))
        val empty = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        saveRange(empty, store, lvlBinName(1, 0), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("restore_level_objects", listOf(0, 1), Vm.STACK_SIZE) }
        assertEquals("cannot copy LVL02_00.BIN to LVL02.TMP", err.message)
    }

    @Test fun `restore_level_objects loads the current level and copies the others to temp files`() = runTest {
        val levelObj = ObjectSpec(10, "levelObj", staticSize = 4)
        val res = syntheticGame(listOf(levelObj))
        val empty = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        for (lvl in 1..NUM_LEVELS) saveRange(empty, store, lvlBinName(lvl, 0), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val saved = setup.createInstance(ObjectIndex(1005), ResourceId(10))
        setup.memory.setU16(saved.memory + 4, 0x2222)
        saveRange(setup, store, lvlBinName(3, 0), FIRST_LVL_OBJ, LAST_LVL_OBJ)

        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("restore_level_objects", listOf(0, 3), Vm.STACK_SIZE)

        assertEquals(0x2222, vm.memory.u16(vm.objects[1005]!!.memory + 4))
        for (lvl in 1..NUM_LEVELS) {
            if (lvl == 3) continue
            assertContentEquals(
                host.saves.read(lvlBinName(lvl, 0)),
                host.saves.read(lvlTmpName(lvl)),
                "level $lvl temp copy",
            )
        }
        assertEquals(null, host.saves.read(lvlTmpName(3)))
    }

    @Test fun `restore_level_objects faults when the slot level file is missing`() = runTest {
        val res = syntheticGame(listOf(ObjectSpec(10, "levelObj", staticSize = 4)))
        val host = Host(res, Clock {}, {}, saves = SaveStore())
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("restore_level_objects", listOf(0, 1), Vm.STACK_SIZE) }
        assertEquals("context file LVL01_00.BIN is missing", err.message)
    }

    @Test fun `change_level faults when the destination temp file is missing`() = runTest {
        val res = syntheticGame(emptyList(), listOf("change_level"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("change_level", listOf(1, 2), Vm.STACK_SIZE)
        }
        assertEquals("context file LVL02.TMP is missing", err.message)
        // The source temp is written before the destination restore faults; the fault is fatal.
        assertTrue(host.saves.exists("LVL01.TMP"))
    }

    @Test fun `resume_level faults when its temp file is missing`() = runTest {
        val res = syntheticGame(emptyList(), listOf("resume_level"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> {
            vm.callNative("resume_level", listOf(3), Vm.STACK_SIZE)
        }
        assertEquals("context file LVL03.TMP is missing", err.message)
        assertFalse(host.saves.exists("LVL03.TMP"))
    }

    @Test fun `change_level saves the current level and resumes the destination, and resume_level loads its temp file`() = runTest {
        val levelObj = ObjectSpec(10, "levelObj", staticSize = 4)
        val res = syntheticGame(listOf(levelObj))
        val store = SaveStore()
        for ((lvl, value) in listOf(3 to 0x3333, 4 to 0x4444)) {
            val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
            val saved = setup.createInstance(ObjectIndex(1005), ResourceId(10))
            setup.memory.setU16(saved.memory + 4, value)
            saveRange(setup, store, lvlTmpName(lvl), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        }

        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("resume_level", listOf(3), Vm.STACK_SIZE)
        assertEquals(0x3333, vm.memory.u16(vm.objects[1005]!!.memory + 4))

        val host2 = Host(res, Clock {}, {}, saves = store)
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        val current = vm2.createInstance(ObjectIndex(1005), ResourceId(10))
        vm2.memory.setU16(current.memory + 4, 0x5555)
        vm2.callNative("change_level", listOf(3, 4), Vm.STACK_SIZE)
        assertEquals(0x4444, vm2.memory.u16(vm2.objects[1005]!!.memory + 4))

        val host3 = Host(res, Clock {}, {}, saves = store)
        val vm3 = Vm(res, RuntimeNatives(HostNatives(host3)), onDestroyed = host3::objectDestroyed)
        vm3.callNative("resume_level", listOf(3), Vm.STACK_SIZE)
        assertEquals(0x5555, vm3.memory.u16(vm3.objects[1005]!!.memory + 4))
    }

    @Test fun `suspend_game writes item and current level temp files`() = runTest {
        val obj = ObjectSpec(10, "obj", staticSize = 4)
        val res = syntheticGame(listOf(obj))
        val store = SaveStore()
        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val item = vm.createInstance(ObjectIndex(5), ResourceId(10))
        vm.memory.setU16(item.memory + 4, 0x1111)
        val level = vm.createInstance(ObjectIndex(1005), ResourceId(10))
        vm.memory.setU16(level.memory + 4, 0x2222)
        vm.callNative("suspend_game", listOf(3), Vm.STACK_SIZE)

        assertTrue(host.saves.exists(ITM_TMP_NAME))
        assertTrue(host.saves.exists(lvlTmpName(3)))

        val host2 = Host(res, Clock {}, {}, saves = store)
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        vm2.callNative("resume_items", listOf(FIRST_ITEM, LAST_ITEM, 0), Vm.STACK_SIZE)
        vm2.callNative("resume_level", listOf(3), Vm.STACK_SIZE)
        assertEquals(0x1111, vm2.memory.u16(vm2.objects[5]!!.memory + 4))
        assertEquals(0x2222, vm2.memory.u16(vm2.objects[1005]!!.memory + 4))
    }

    @Test fun `save_game writes items and the current level and copies other temp levels to the slot`() = runTest {
        val obj = ObjectSpec(10, "obj", staticSize = 4)
        val res = syntheticGame(listOf(obj))
        val store = SaveStore()
        val empty = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        for (lvl in 1..NUM_LEVELS) saveRange(empty, store, lvlTmpName(lvl), FIRST_LVL_OBJ, LAST_LVL_OBJ)

        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val item = vm.createInstance(ObjectIndex(5), ResourceId(10))
        vm.memory.setU16(item.memory + 4, 0x1111)
        val level = vm.createInstance(ObjectIndex(1005), ResourceId(10))
        vm.memory.setU16(level.memory + 4, 0x2222)
        assertEquals(1, vm.callNative("save_game", listOf(1, 3), Vm.STACK_SIZE))

        assertTrue(host.saves.exists("ITEMS_01.BIN"))
        assertTrue(host.saves.exists("LVL03_01.BIN"))
        for (lvl in 1..NUM_LEVELS) {
            if (lvl == 3) continue
            assertContentEquals(host.saves.read(lvlTmpName(lvl)), host.saves.read(lvlBinName(lvl, 1)))
        }

        val host2 = Host(res, Clock {}, {}, saves = store)
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        vm2.callNative("restore_items", listOf(1), Vm.STACK_SIZE)
        vm2.callNative("restore_level_objects", listOf(1, 3), Vm.STACK_SIZE)
        assertEquals(0x1111, vm2.memory.u16(vm2.objects[5]!!.memory + 4))
        assertEquals(0x2222, vm2.memory.u16(vm2.objects[1005]!!.memory + 4))
    }

    @Test fun `save_game keeps the map walked with the slot, and restore_items brings it back`() = runTest {
        val res = syntheticGame(emptyList())
        val store = SaveStore()
        val empty = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        for (lvl in 1..NUM_LEVELS) saveRange(empty, store, lvlTmpName(lvl), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        val walked = Cartographer().apply { readBack(mapFile(mapOf(3 to setOf(Square(1, 2), Square(2, 2))))) }
        val host = Host(res, Clock {}, {}, saves = store, cartographer = walked)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)))
        assertEquals(1, vm.callNative("save_game", listOf(2, 3), Vm.STACK_SIZE))
        assertContentEquals(walked.written(), store.read(mapBinName(2)))

        val host2 = Host(res, Clock {}, {}, saves = store)
        Vm(res, RuntimeNatives(HostNatives(host2))).callNative("restore_items", listOf(2), Vm.STACK_SIZE)
        assertEquals(setOf(Square(1, 2), Square(2, 2)), host2.cartographer.visited(3))
    }

    @Test fun `restore_items of a slot saved without a map starts the map blank`() = runTest {
        val res = syntheticGame(emptyList())
        val store = SaveStore()
        saveRange(Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {})))), store, itemsBinName(2), FIRST_ITEM, LAST_ITEM)
        val host = Host(res, Clock {}, {}, saves = store)
        host.cartographer.readBack(mapFile(mapOf(1 to setOf(Square(4, 6)))))
        Vm(res, RuntimeNatives(HostNatives(host))).callNative("restore_items", listOf(2), Vm.STACK_SIZE)
        assertEquals(emptySet(), host.cartographer.visited(1))
    }

    @Test fun `write_initial_tempfiles copies slot 0 levels and read_initial_items loads slot 0 items`() = runTest {
        val obj = ObjectSpec(10, "obj", staticSize = 4)
        val res = syntheticGame(listOf(obj))
        val empty = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val store = SaveStore()
        saveRange(empty, store, "ITEMS_00.BIN", FIRST_ITEM, LAST_ITEM)
        for (lvl in 1..NUM_LEVELS) saveRange(empty, store, lvlBinName(lvl, 0), FIRST_LVL_OBJ, LAST_LVL_OBJ)
        val setup = Vm(res, RuntimeNatives(HostNatives(Host(res, Clock {}, {}))))
        val saved = setup.createInstance(ObjectIndex(5), ResourceId(10))
        setup.memory.setU16(saved.memory + 4, 0x7777)
        saveRange(setup, store, "ITEMS_00.BIN", FIRST_ITEM, LAST_ITEM)

        val host = Host(res, Clock {}, {}, saves = store)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("write_initial_tempfiles", emptyList(), Vm.STACK_SIZE)
        for (lvl in 1..NUM_LEVELS) {
            assertContentEquals(host.saves.read(lvlBinName(lvl, 0)), host.saves.read(lvlTmpName(lvl)))
        }

        val host2 = Host(res, Clock {}, {}, saves = store)
        val vm2 = Vm(res, RuntimeNatives(HostNatives(host2)), onDestroyed = host2::objectDestroyed)
        vm2.callNative("read_initial_items", emptyList(), Vm.STACK_SIZE)
        assertEquals(0x7777, vm2.memory.u16(vm2.objects[5]!!.memory + 4))
    }

    @Test fun `savegame_title reuses one buffer per slot and reflects a changed title`() = runTest {
        val dir = ("First\r\nSecond\r\n" + "\r\n".repeat(10)).encodeToByteArray()
        val saves = SaveStore(mapOf("SAVEGAME.DIR" to dir))
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, saves = saves)
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        val ptr0 = vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE)
        assertEquals("First", vm.memory.cString(VmPointer(ptr0)))
        assertEquals(ptr0, vm.callNative("savegame_title", listOf(0), Vm.STACK_SIZE))
        host.saves.setTitle(SaveSlot(1), "Third")
        host.saves.writeDirectory()
        vm.callNative("read_save_directory", emptyList(), Vm.STACK_SIZE)
        val ptr1 = vm.callNative("savegame_title", listOf(1), Vm.STACK_SIZE)
        assertEquals("Third", vm.memory.cString(VmPointer(ptr1)))
        assertEquals(27, ptr1 - ptr0)
        assertEquals("First", vm.memory.cString(VmPointer(ptr0)))
    }

    @Test fun `set_savegame_title and write_save_directory persist a title`() = runTest {
        val script = Asm().run {
            val create = handler(2)
            op(RCRS).u16(0).push().op(LNGC).u32(0x100).push().shtc(1).op(CALL).u8(2) // set_savegame_title(0x100, 1)
            op(RCRS).u16(1).op(CALL).u8(0) // write_save_directory()
            end()
            ObjectSpec(
                10,
                "titles",
                exports = listOf("M:0" to "$create"),
                imports = listOf("C:set_savegame_title" to "0", "C:write_save_directory" to "1"),
                body = build(),
            )
        }
        val res = gameWith(listOf(script), listOf("set_savegame_title", "write_save_directory"))
        val host = Host(res, Clock {}, {})
        val low = ByteArray(65536).also { "My Save".forEachIndexed { i, c -> it[0x100 + i] = c.code.toByte() } }
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), lowMemory = low, onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList())

        assertEquals("My Save", host.saves.title(SaveSlot(1)))
        val dir = host.saves.read("SAVEGAME.DIR")!!.decodeToString()
        assertEquals("My Save", dir.lines().getOrNull(1), dir)
    }

    @Test fun `save_game refuses slot 0`() = runTest {
        val res = gameWith(listOf(callScript(10, "save_game", listOf(0, 1))), listOf("save_game"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
        assertEquals("illegal attempt to save slot 0", err.message)
    }

    @Test fun `save_game rejects slots outside 1 to 12`() = runTest {
        for (slot in listOf(-1, SaveSlot.NUM_SAVEGAMES + 1)) {
            val res = gameWith(listOf(callScript(10, "save_game", listOf(slot, 1))), listOf("save_game"))
            val host = Host(res, Clock {}, {})
            val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
            vm.createInstance(ObjectIndex(1), ResourceId(10))
            val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
            assertEquals("illegal attempt to save slot $slot", err.message)
        }
    }

    @Test fun `save_game accepts the last slot 12`() = runTest {
        val res = gameWith(listOf(callScript(10, "save_game", listOf(SaveSlot.NUM_SAVEGAMES, 1))), listOf("save_game"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))
        assertEquals(0, vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()))
        assertTrue(host.saves.exists("ITEMS_${SaveSlot.NUM_SAVEGAMES}.BIN"))
        assertTrue(host.saves.exists("LVL01_${SaveSlot.NUM_SAVEGAMES}.BIN"))
    }

    @Test fun `save_game returns 0 when another level's temp file is missing`() = runTest {
        val res = gameWith(listOf(callScript(10, "save_game", listOf(1, 1))), listOf("save_game"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        assertEquals(0, vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()))
        assertTrue(host.saves.exists("ITEMS_01.BIN"))
        assertTrue(host.saves.exists("LVL01_01.BIN"))
    }

    @Test fun `write_initial_tempfiles faults when a slot-0 level file is missing`() = runTest {
        val res = gameWith(listOf(callScript(10, "write_initial_tempfiles", emptyList())), listOf("write_initial_tempfiles"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.createInstance(ObjectIndex(1), ResourceId(10))

        val err = assertFailsWith<VmFault> { vm.send(ObjectIndex(1), MessageNumber.CREATE, emptyList()) }
        assertEquals("cannot copy LVL01_00.BIN to LVL01.TMP", err.message)
    }

    @Test fun `line_to clips to the window selected by draw_line`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val sub = host.screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 19, 19)
        vm.callNative("draw_line", listOf(sub.value, 5, 12, 5, 12, 7), Vm.STACK_SIZE)
        vm.callNative("line_to", listOf(25, 12, 8), Vm.STACK_SIZE)
        val page = host.screen.page1
        for (x in 10..19) assertEquals(8, page[x, 12], "x=$x")
        assertEquals(0, page[9, 12])
        assertEquals(0, page[20, 12])
        assertEquals(25, host.lastGfxX)
        assertEquals(12, host.lastGfxY)
        assertEquals(10, page.pixels.count { it != 0.toByte() })
    }

    @Test fun `rectangle natives clip to the assigned subwindow`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val sub = host.screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 19, 19)
        val page = host.screen.page1
        vm.callNative("fill_rectangle", listOf(sub.value, 8, 8, 15, 15, 3), Vm.STACK_SIZE)
        assertEquals(3, page[10, 10])
        assertEquals(3, page[15, 15])
        assertEquals(0, page[9, 10])
        assertEquals(0, page[16, 10])
        vm.callNative("draw_rectangle", listOf(sub.value, 5, 5, 25, 25, 4), Vm.STACK_SIZE)
        assertEquals(0, page[5, 5])
        assertEquals(0, page[25, 25])
        assertEquals(0, page[9, 10])
        assertEquals(3, page[10, 10])
        assertEquals(0, page[19, 19])
        vm.callNative("draw_rectangle", listOf(sub.value, 10, 5, 19, 25, 4), Vm.STACK_SIZE)
        assertEquals(4, page[10, 10])
        assertEquals(4, page[19, 19])
        assertEquals(3, page[11, 11])
        assertEquals(0, page[10, 9])
        assertEquals(0, page[10, 20])
        host.screen.wipe(WindowId.PAGE1, 0)
        vm.callNative("hash_rectangle", listOf(sub.value, 5, 5, 25, 25, 6), Vm.STACK_SIZE)
        assertEquals(6, page[10, 10])
        assertEquals(0, page[11, 10])
        assertEquals(6, page[19, 19])
        assertEquals(0, page[18, 19])
        assertEquals(0, page[5, 5])
        assertEquals(0, page[25, 25])
        assertEquals(0, page[9, 10])
    }

    @Test fun `faulting draw_dot or draw_line leaves the last gfx point unchanged`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_dot", listOf(1, 5, 6, 7), Vm.STACK_SIZE)
        assertEquals(WindowId.PAGE2, host.lastGfxPage)
        assertEquals(5, host.lastGfxX)
        assertEquals(6, host.lastGfxY)
        val dotErr = assertFailsWith<VmFault> { vm.callNative("draw_dot", listOf(99, 1, 2, 3), Vm.STACK_SIZE) }
        assertEquals("window 99 is not assigned", dotErr.message)
        assertEquals(WindowId.PAGE2, host.lastGfxPage)
        assertEquals(5, host.lastGfxX)
        assertEquals(6, host.lastGfxY)
        val lineErr = assertFailsWith<VmFault> { vm.callNative("draw_line", listOf(99, 1, 2, 3, 4, 5), Vm.STACK_SIZE) }
        assertEquals("window 99 is not assigned", lineErr.message)
        assertEquals(WindowId.PAGE2, host.lastGfxPage)
        assertEquals(5, host.lastGfxX)
        assertEquals(6, host.lastGfxY)
    }

    @Test fun `line_to starts from the page origin before any draw`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("line_to", listOf(3, 0, 9), Vm.STACK_SIZE)
        for (x in 0..3) assertEquals(9, host.screen.page1[x, 0], "x=$x")
        assertEquals(0, host.screen.page1[4, 0])
        assertEquals(3, host.lastGfxX)
        assertEquals(0, host.lastGfxY)
    }

    @Test fun `line_to continues from draw_dot and chains multiple segments`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_dot", listOf(0, 1, 1, 7), Vm.STACK_SIZE)
        vm.callNative("line_to", listOf(3, 1, 8, 3, 3, 9), Vm.STACK_SIZE)
        assertEquals(8, host.screen.page1[2, 1])
        assertEquals(9, host.screen.page1[3, 2])
        assertEquals(9, host.screen.page1[3, 3])
        vm.callNative("line_to", listOf(5, 3, 6), Vm.STACK_SIZE)
        assertEquals(6, host.screen.page1[4, 3])
        assertEquals(6, host.screen.page1[5, 3])
    }

    @Test fun `line_to on a released selected window faults and keeps the last gfx point`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val sub = host.screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 19, 19)
        vm.callNative("draw_line", listOf(sub.value, 5, 12, 5, 12, 7), Vm.STACK_SIZE)
        vm.callNative("release_window", listOf(sub.value), Vm.STACK_SIZE)
        val err = assertFailsWith<VmFault> { vm.callNative("line_to", listOf(25, 12, 8), Vm.STACK_SIZE) }
        assertEquals("window ${sub.value} is not assigned", err.message)
        assertEquals(sub, host.lastGfxPage)
        assertEquals(5, host.lastGfxX)
        assertEquals(12, host.lastGfxY)
    }

    @Test fun `line_to ignores incomplete trailing arguments`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_dot", listOf(0, 7, 8, 0), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("line_to", listOf(5, 5), Vm.STACK_SIZE))
        assertEquals(7, host.lastGfxX)
        assertEquals(8, host.lastGfxY)
        assertEquals(0, host.screen.page1.pixels.count { it != 0.toByte() })

        assertEquals(0, vm.callNative("line_to", listOf(1, 2, 3, 9), Vm.STACK_SIZE))
        assertEquals(1, host.lastGfxX)
        assertEquals(2, host.lastGfxY)
    }

    @Test fun `draw_line updates the last gfx point used by line_to`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_line", listOf(1, 5, 5, 3, 5, 8), Vm.STACK_SIZE)
        vm.callNative("line_to", listOf(3, 7, 9), Vm.STACK_SIZE)
        val page2 = host.screen.pane(WindowId.PAGE2).buffer
        assertEquals(8, page2[4, 5])
        assertEquals(9, page2[3, 6])
        assertEquals(9, page2[3, 7])
        assertEquals(0, host.screen.page1[4, 5])
    }

    @Test fun `strval accepts zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.memory.setU8(VmPointer(0x100), '0'.code)
        vm.memory.setU8(VmPointer(0x101), 0)
        assertEquals(0, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `rnd with equal extreme bounds returns the bound`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(Int.MIN_VALUE, vm.callNative("rnd", listOf(Int.MIN_VALUE, Int.MIN_VALUE), Vm.STACK_SIZE))
        assertEquals(Int.MAX_VALUE, vm.callNative("rnd", listOf(Int.MAX_VALUE, Int.MAX_VALUE), Vm.STACK_SIZE))
    }

    @Test fun `strval rejects trailing junk after zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        for ((i, c) in " 0x".withIndex()) vm.memory.setU8(VmPointer(0x100 + i), c.code)
        assertEquals(-1, vm.callNative("strval", listOf(0x100), Vm.STACK_SIZE))
    }

    @Test fun `absv of zero is zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("absv", listOf(0), Vm.STACK_SIZE))
    }

    @Test fun `line_to ignores empty and short argument lists`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        vm.callNative("draw_dot", listOf(0, 4, 5, 1), Vm.STACK_SIZE)
        assertEquals(0, vm.callNative("line_to", emptyList(), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("line_to", listOf(9, 9), Vm.STACK_SIZE))
        assertEquals(4, host.lastGfxX)
        assertEquals(5, host.lastGfxY)
        assertEquals(1, host.screen.page1.pixels.count { it != 0.toByte() })
    }

    @Test fun `set_savegame_title with a missing title pointer faults`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val err = assertFailsWith<VmFault> { vm.callNative("set_savegame_title", listOf(0x7FFF0000, 0), Vm.STACK_SIZE) }
        assertEquals("7fff:0: region 32767 is not allocated", err.message)
        assertEquals("", host.saves.title(SaveSlot(0)))
    }

    @Test fun `notify accepts the last event type 255`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("notify", listOf(2, 5, 255, -1), Vm.STACK_SIZE))
        assertEquals(1, host.notifications.requests(EventType(255)).size)
    }

    @Test fun `minv and maxv handle int extremes`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(Int.MIN_VALUE, vm.callNative("minv", listOf(Int.MIN_VALUE, Int.MAX_VALUE), Vm.STACK_SIZE))
        assertEquals(Int.MIN_VALUE, vm.callNative("minv", listOf(Int.MAX_VALUE, Int.MIN_VALUE), Vm.STACK_SIZE))
        assertEquals(Int.MAX_VALUE, vm.callNative("maxv", listOf(Int.MIN_VALUE, Int.MAX_VALUE), Vm.STACK_SIZE))
        assertEquals(Int.MAX_VALUE, vm.callNative("maxv", listOf(Int.MAX_VALUE, Int.MIN_VALUE), Vm.STACK_SIZE))
    }

    @Test fun `flush_event_queue with an empty queue returns zero`() = runTest {
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        assertEquals(0, vm.callNative("flush_event_queue", listOf(-1, -1, -1), Vm.STACK_SIZE))
        assertFalse(host.queue.hasPending())
    }

    @Test fun `transfer natives read an opened file and close resets it`() = runTest {
        val record = 0x886 + 434 * 14
        val bytes = ByteArray(record + 14)
        bytes[0x16] = 'A'.code.toByte()
        bytes[0x16 + 1] = 'd'.code.toByte()
        bytes[0x16 + 2] = 'a'.code.toByte()
        bytes[0x22] = 11
        bytes[0xF5] = (434 and 0xFF).toByte() // game slot 0 maps to CS slot 2
        bytes[0xF6] = (434 ushr 8).toByte()
        bytes[record + 2] = 3
        bytes[record + 4] = 22
        bytes[record + 13] = (-2).toByte()
        bytes[0x111] = (434 and 0xFF).toByte()
        bytes[0x112] = (434 ushr 8).toByte()
        bytes[record + 10] = (434 and 0xFF).toByte()
        bytes[record + 11] = (434 ushr 8).toByte()
        val res = syntheticGame(emptyList())
        val host = Host(res, Clock {}, {}, transferFiles = mapOf("CHARGEN\\CREATE.SAV" to bytes))
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val path = "CHARGEN\\CREATE.SAV"
        path.forEachIndexed { i, c -> vm.memory.setU8(VmPointer(0x200 + i), c.code) }
        vm.memory.setU8(VmPointer(0x200 + path.length), 0)
        assertEquals(bytes.size, vm.callNative("open_transfer_file", listOf(0x200), Vm.STACK_SIZE))
        assertEquals('A'.code, vm.callNative("player_attrib", listOf(0, 2, 1), Vm.STACK_SIZE))
        assertEquals(11, vm.callNative("player_attrib", listOf(0, 14, 1), Vm.STACK_SIZE))
        assertEquals(3, vm.callNative("item_attrib", listOf(0, 0, 0), Vm.STACK_SIZE))
        assertEquals(22, vm.callNative("item_attrib", listOf(0, 0, 1), Vm.STACK_SIZE))
        assertEquals(-2, vm.callNative("item_attrib", listOf(0, 0, 2), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("item_attrib", listOf(0, 1, 0), Vm.STACK_SIZE))
        assertEquals(1, vm.callNative("arrow_count", listOf(0), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("close_transfer_file", emptyList(), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("arrow_count", listOf(0), Vm.STACK_SIZE))
        assertEquals(0, vm.callNative("player_attrib", listOf(0, 2, 1), Vm.STACK_SIZE))
        assertEquals(-1, vm.callNative("item_attrib", listOf(0, 0, 1), Vm.STACK_SIZE))
    }
}
