package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.events.dispatch
import dev.pelotasplus.eob3.engine.gfx.TextWindowId
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.gfx.doDots
import dev.pelotasplus.eob3.engine.gfx.doIce
import dev.pelotasplus.eob3.engine.gfx.drawBitmap
import dev.pelotasplus.eob3.engine.gfx.drawDot
import dev.pelotasplus.eob3.engine.gfx.drawLine
import dev.pelotasplus.eob3.engine.gfx.drawRect
import dev.pelotasplus.eob3.engine.gfx.fillRect
import dev.pelotasplus.eob3.engine.gfx.hashRect
import dev.pelotasplus.eob3.engine.gfx.lightFade
import dev.pelotasplus.eob3.engine.gfx.magicField
import dev.pelotasplus.eob3.engine.gfx.setPalette
import dev.pelotasplus.eob3.engine.gfx.solidBarGraph
import dev.pelotasplus.eob3.engine.gfx.visibleBitmapRect
import dev.pelotasplus.eob3.engine.world.distance
import dev.pelotasplus.eob3.engine.world.seekDirection
import dev.pelotasplus.eob3.engine.world.stepFdir
import dev.pelotasplus.eob3.engine.world.stepRegion
import dev.pelotasplus.eob3.engine.world.stepSquareX
import dev.pelotasplus.eob3.engine.world.stepSquareY
import dev.pelotasplus.eob3.engine.world.stepX
import dev.pelotasplus.eob3.engine.world.stepY
import dev.pelotasplus.eob3.engine.res.decodePalette
import dev.pelotasplus.eob3.engine.res.ResFormatException
import dev.pelotasplus.eob3.engine.save.FIRST_ITEM
import dev.pelotasplus.eob3.engine.save.FIRST_LVL_OBJ
import dev.pelotasplus.eob3.engine.save.ITM_TMP_NAME
import dev.pelotasplus.eob3.engine.save.LAST_ITEM
import dev.pelotasplus.eob3.engine.save.LAST_LVL_OBJ
import dev.pelotasplus.eob3.engine.save.NUM_LEVELS
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.save.itemsBinName
import dev.pelotasplus.eob3.engine.save.lvlBinName
import dev.pelotasplus.eob3.engine.save.lvlTmpName
import dev.pelotasplus.eob3.engine.save.mapBinName
import dev.pelotasplus.eob3.engine.save.restoreRange
import dev.pelotasplus.eob3.engine.save.saveRange
import dev.pelotasplus.eob3.engine.vm.Memory
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.NativeCall
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.VmPointer
import kotlin.math.abs

private const val COMMON_SOUND_SLOTS = 50
private const val SOUND_SLOTS = 64

private fun rollInclusive(host: Host, lo: Int, hi: Int): Int {
    if (hi < Int.MAX_VALUE) return host.random.nextInt(lo, hi + 1)
    return (lo.toLong() + host.random.nextLong(hi.toLong() - lo.toLong() + 1L)).toInt()
}

private fun compareAsciiIgnoreCase(a: String, b: String): Int {
    for (i in 0 until minOf(a.length, b.length)) {
        val ca = a[i].code
        val cb = b[i].code
        val la = if (ca in 'A'.code..'Z'.code) ca + 32 else ca
        val lb = if (cb in 'A'.code..'Z'.code) cb + 32 else cb
        if (la != lb) return la - lb
    }
    return a.length - b.length
}

private fun forceStringCase(memory: Memory, dest: VmPointer, upper: Boolean) {
    val text = memory.cString(dest)
    for (i in text.indices) {
        val c = text[i].code
        val mapped = if (upper) {
            if (c in 'a'.code..'z'.code) c - 32 else c
        } else {
            if (c in 'A'.code..'Z'.code) c + 32 else c
        }
        if (mapped != c) memory.setU8(dest + i, mapped)
    }
}

class HostNatives(private val host: Host) : Natives {
    /**
     * The VM and buffer where `load_string` last put a word. The game only calls it to fetch the
     * rule-book word for its copy check, so the next comparison against that buffer matches.
     */
    private var ruleBookWord: Pair<Vm, VmPointer>? = null

    override suspend fun call(call: NativeCall, name: String, args: List<Int>): Int = try {
        when (name) {
        "init_graphics" -> {
            host.screen.reset()
            host.text.reset()
            0
        }
        "shutdown_graphics" -> 0
        "assign_window" -> host.screen.assignWindow(
            ObjectIndex(args[0]),
            args[1],
            args[2],
            args[3],
            args[4],
        ).value
        "assign_subwindow" -> host.screen.assignSubwindow(
            ObjectIndex(args[0]),
            WindowId(args[1]),
            args[2],
            args[3],
            args[4],
            args[5],
        ).value
        "release_window" -> {
            host.screen.release(WindowId(args[0]))
            0
        }
        "wipe_window" -> {
            host.screen.wipe(WindowId(args[0]), args[1])
            0
        }
        "refresh_window" -> {
            host.screen.refresh(WindowId(args[0]), WindowId(args[1]))
            0
        }
        "draw_dot" -> {
            val page = WindowId(args[0])
            val x = args[1]
            val y = args[2]
            val colour = args[3]
            host.screen.drawDot(page, x, y, colour)
            host.lastGfxPage = page
            host.lastGfxX = x
            host.lastGfxY = y
            0
        }
        "draw_line" -> {
            val page = WindowId(args[0])
            val x1 = args[1]
            val y1 = args[2]
            val x2 = args[3]
            val y2 = args[4]
            val colour = args[5]
            host.screen.drawLine(page, x1, y1, x2, y2, colour)
            host.lastGfxPage = page
            host.lastGfxX = x2
            host.lastGfxY = y2
            0
        }
        "line_to" -> {
            var i = 0
            while (i + 2 < args.size) {
                val cx = args[i]
                val cy = args[i + 1]
                val cc = args[i + 2]
                host.screen.drawLine(host.lastGfxPage, host.lastGfxX, host.lastGfxY, cx, cy, cc)
                host.lastGfxX = cx
                host.lastGfxY = cy
                i += 3
            }
            0
        }
        "draw_rectangle" -> {
            host.screen.drawRect(WindowId(args[0]), args[1], args[2], args[3], args[4], args[5])
            0
        }
        "fill_rectangle" -> {
            host.screen.fillRect(WindowId(args[0]), args[1], args[2], args[3], args[4], args[5])
            0
        }
        "hash_rectangle" -> {
            host.screen.hashRect(WindowId(args[0]), args[1], args[2], args[3], args[4], args[5])
            0
        }
        "solid_bar_graph" -> {
            host.screen.solidBarGraph(
                args[0], args[1], args[2], args[3],
                args[4], args[5], args[6],
                args[7], args[8], args[9],
                args[10], args[11], args[12], args[13],
            )
            0
        }
        "get_bitmap_height" -> {
            val table = ResourceId(args[0])
            val frames = host.framesOf(table)
            val frame = frames.getOrNull(args[1]) ?: throw VmFault("bitmap frame ${args[1]} out of bounds for $table")
            frame.height
        }
        "visible_bitmap_rect" -> {
            val x = args[0]
            val y = args[1]
            val flip = args[2]
            val table = ResourceId(args[3])
            val frameIndex = args[4]
            val frames = host.framesOf(table)
            val frame = frames.getOrNull(frameIndex) ?: throw VmFault("bitmap frame $frameIndex out of bounds for $table")
            val rect = host.screen.visibleBitmapRect(x, y, flip, frame)
            if (rect == null) {
                0
            } else {
                val dest = VmPointer(args[5])
                call.vm.memory.u16(dest + 6)
                for (i in 0 until 4) call.vm.memory.setU16(dest + i * 2, rect[i])
                1
            }
        }
        "draw_bitmap" -> {
            val page = WindowId(args[0])
            val table = ResourceId(args[1])
            val frameIndex = args[2]
            val x = args[3]
            val y = args[4]
            val scale = args[5]
            val flip = args[6]
            val fadeTable = args[7]
            val fadeLevel = args[8]
            val frames = host.framesOf(table)
            val frame = frames.getOrNull(frameIndex) ?: throw VmFault("bitmap frame $frameIndex out of bounds for $table")
            host.screen.drawBitmap(page, frame, x, y, scale, flip, host.fades, fadeTable, fadeLevel)
            0
        }
        "set_palette" -> {
            val region = args[0]
            val resource = ResourceId(args[1])
            val palette = decodePalette(host.resource(resource))
            host.dac.setPalette(region, palette, host.fades)
            host.clock.vblanks((palette.colours.size + 15) / 16)
            0
        }
        "light_fade" -> {
            // Arg 0 is unused, but read so a short call faults on its first missing index.
            args[0]
            host.dac.lightFade(args[1])
            0
        }
        "color_fade" -> {
            host.screen.refresh(WindowId(args[0]), WindowId(args[1]))
            0
        }
        "pixel_fade" -> {
            host.screen.refresh(WindowId(args[0]), WindowId(args[1]))
            host.clock.vblanks(args[2].coerceAtLeast(0))
            0
        }
        "read_palette" -> {
            val base = (args[0] and 0xFF) * 3
            val r = host.dac.rgb[base].toInt() and 0x3F
            val g = host.dac.rgb[base + 1].toInt() and 0x3F
            val b = host.dac.rgb[base + 2].toInt() and 0x3F
            (r shl 12) or (g shl 6) or b
        }
        "write_palette" -> {
            val index = args[0] and 0xFF
            val v = args[1]
            host.dac.set(index, (v ushr 12) and 0x3F, (v ushr 6) and 0x3F, v and 0x3F)
            0
        }
        "magic_field" -> {
            host.screen.magicField(args[0], args[1], args[2], args[3])
            0
        }
        "do_dots" -> {
            val view = WindowId(args[0])
            val scrn = WindowId(args[1])
            val expX = args[2]
            val expY = args[3]
            val initialScale = args[4]
            val power = args[5]
            val dotCount = args[6]
            val life = args[7]
            val upval = args[8]
            val colorsPtr = VmPointer(args[9])
            host.pointer.hide()
            try {
                host.screen.doDots(
                    view = view,
                    scrn = scrn,
                    expX = expX,
                    expY = expY,
                    initialScale = initialScale,
                    power = power,
                    dotCount = dotCount,
                    life = life,
                    upval = upval,
                    colorAt = { idx -> call.vm.memory.u8(colorsPtr + idx) },
                    rnd = { lo, hi -> if (hi <= lo) lo else rollInclusive(host, lo, hi) },
                    waitVblanks = { n -> host.clock.vblanks(n) },
                )
            } finally {
                host.pointer.show()
            }
            0
        }
        "do_ice" -> {
            val view = WindowId(args[0])
            val scrn = WindowId(args[1])
            val dotCount = args[2]
            val mag = args[3]
            val grav = args[4]
            val life = args[5]
            val colorsPtr = VmPointer(args[6])
            host.pointer.hide()
            try {
                host.screen.doIce(
                    view = view,
                    scrn = scrn,
                    dotCount = dotCount,
                    mag = mag,
                    grav = grav,
                    life = life,
                    colorAt = { idx -> call.vm.memory.u8(colorsPtr + idx) },
                    rnd = { lo, hi -> if (hi <= lo) lo else rollInclusive(host, lo, hi) },
                    waitVblanks = { n -> host.clock.vblanks(n) },
                )
            } finally {
                host.pointer.show()
            }
            0
        }
        "get_x1" -> host.screen.pane(WindowId(args[0])).x0
        "get_x2" -> host.screen.pane(WindowId(args[0])).x1
        "get_y1" -> host.screen.pane(WindowId(args[0])).y0
        "get_y2" -> host.screen.pane(WindowId(args[0])).y1
        "set_x1" -> {
            host.screen.pane(WindowId(args[0])).x0 = args[1]
            0
        }
        "set_x2" -> {
            host.screen.pane(WindowId(args[0])).x1 = args[1]
            0
        }
        "set_y1" -> {
            host.screen.pane(WindowId(args[0])).y0 = args[1]
            0
        }
        "set_y2" -> {
            host.screen.pane(WindowId(args[0])).y1 = args[1]
            0
        }

        "text_window" -> {
            host.text.window(TextWindowId(args[0]), WindowId(args[1]))
            0
        }
        "text_style" -> {
            host.text.style(TextWindowId(args[0]), ResourceId(args[1]), args[2])
            0
        }
        "text_xy" -> {
            host.text.xy(TextWindowId(args[0]), args[1], args[2])
            0
        }
        "text_color" -> {
            host.text.color(TextWindowId(args[0]), args[1], args[2])
            0
        }
        "print" -> {
            host.withMemory(call.vm.memory) {
                host.text.print(TextWindowId(args[0]), ResourceId(args[1]), args.drop(2))
            }
            0
        }
        "sprint" -> {
            val tw = TextWindowId(args[0])
            val fmtPtr = VmPointer(args[1])
            host.withMemory(call.vm.memory) {
                val fmt = call.vm.memory.cString(fmtPtr)
                host.text.sprint(tw, fmt, args.drop(2))
            }
            0
        }
        "dprint" -> {
            host.withMemory(call.vm.memory) {
                val tw = TextWindowId(0)
                host.text.color(tw, 15, 4)
                host.text.color(tw, 0, 255)
                val fmt = call.vm.memory.cString(VmPointer(args[0]))
                host.text.sprint(tw, fmt, args.drop(1))
            }
            0
        }
        "home" -> {
            host.text.home(TextWindowId(args[0]))
            0
        }
        "get_text_x" -> host.text.textX(TextWindowId(args[0]))
        "get_text_y" -> host.text.textY(TextWindowId(args[0]))
        "char_width" -> host.text.charWidth(TextWindowId(args[0]), args[1])
        "font_height" -> host.text.fontHeight(TextWindowId(args[0]))
        "crout" -> {
            host.text.sprint(TextWindowId(args[0]), "\n", emptyList())
            0
        }
        "text_refresh_window" -> {
            host.text.refreshTarget(TextWindowId(args[0]), args[1].takeIf { it != -1 }?.let(::WindowId))
            0
        }

        "notify" -> {
            host.notifications.add(ObjectIndex(args[0]), MessageNumber(args[1]), EventType(args[2]), args[3])
            0
        }
        "cancel" -> {
            host.notifications.cancel(
                ObjectIndex(args[0]),
                args[1].takeIf { it != -1 }?.let(::MessageNumber),
                args[2].takeIf { it != -1 }?.let(::EventType),
                args[3],
            )
            0
        }
        "post_event" -> {
            val owner = args[0]
            val type = EventType(args[1])
            val parameter = args[2]
            host.queue.add(type, parameter, owner)
            0
        }
        "send_event" -> {
            val owner = args[0]
            val type = EventType(args[1])
            val parameter = args[2]
            host.queue.add(type, parameter, owner)
            while (host.queue.peek() != null) {
                dispatch(call, host.queue, host.notifications, host.idle)
            }
            0
        }
        "getkey" -> {
            while (host.queue.find(EventType.KEYDOWN, -1) == null) {
                host.idle()
            }
            host.queue.remove(EventType.KEYDOWN, -1, -1)
            0
        }
        "flush_input_events" -> {
            host.queue.flushInput()
            0
        }
        "flush_event_queue" -> {
            val owner = args[0]
            val type = args[1].takeIf { it != -1 }?.let(::EventType)
            val parameter = args[2]
            host.queue.remove(type, parameter, owner)
            0
        }
        "peek_event" -> if (host.queue.hasPending()) 1 else 0
        "dispatch_event" -> {
            dispatch(call, host.queue, host.notifications, host.idle)
            0
        }
        "drain_event_queue" -> {
            while (host.queue.peek() != null) {
                dispatch(call, host.queue, host.notifications, host.idle)
            }
            0
        }

        "init_interface" -> {
            host.pointer.reset()
            host.input.reset()
            host.input.enabled = true
            host.queue.reset()
            host.notifications.reset()
            0
        }
        "shutdown_interface" -> {
            host.input.enabled = false
            host.pointer.hide()
            0
        }
        "set_mouse_pointer" -> {
            host.pointer.set(ResourceId(args[0]), args[1], args[2], args[3])
            0
        }
        "set_wait_pointer" -> {
            host.pointer.setWait(args[0], args[1], args[2])
            0
        }
        "standby_cursor" -> {
            host.pointer.standby()
            0
        }
        "resume_cursor" -> {
            host.pointer.resume()
            0
        }
        "show_mouse" -> {
            host.pointer.show()
            0
        }
        "hide_mouse" -> {
            host.pointer.hide()
            0
        }
        "lock_mouse" -> {
            host.input.lockMouse()
            0
        }
        "unlock_mouse" -> {
            host.input.unlockMouse()
            0
        }
        "mouse_in_window" -> if (host.input.mouseInWindow(WindowId(args[0]))) 1 else 0
        "mouse_XY" -> (host.input.y shl 16) or (host.input.x and 0xFFFF)

        "step_X" -> stepX(args[0], args[1], args[2], args[3])
        "step_Y" -> stepY(args[0], args[1], args[2], args[3])
        "step_FDIR" -> stepFdir(args[0], args[1])
        "step_square_X" -> stepSquareX(args[0], args[1], args[2])
        "step_square_Y" -> stepSquareY(args[0], args[1], args[2])
        "step_region" -> stepRegion(args[0], args[1])
        "distance" -> distance(args[0], args[1], args[2], args[3])
        "seek_direction" -> seekDirection(args[0], args[1], args[2], args[3])
        "spell_request" -> {
            val stat = VmPointer(args[0])
            val cnt = VmPointer(args[1])
            val toff = if (args[2] != 0) 110 else 10
            val num = args[3]
            var needed = 0
            for (i in 0 until num) {
                val n = call.vm.memory.u8(stat + (toff + i)).toByte().toInt()
                val h = call.vm.memory.u8(cnt + (toff + i)).toByte().toInt()
                if (n != -1 && h < n) {
                    needed = 1
                    break
                }
            }
            needed
        }
        "spell_list" -> {
            val cnt = VmPointer(args[0])
            val typ = args[1]
            val lvl = args[2]
            val list = VmPointer(args[3])
            val max = args[4]
            val l = 10 * (lvl - 1)
            val base = (if (typ != 0) 110 else 10) + l
            var num = 0
            for (i in 0 until 10) {
                val m = i + l
                val n = call.vm.memory.u8(cnt + (base + i)).toByte().toInt()
                if (n < 0) continue
                for (j in 0 until n) {
                    if (num >= max) break
                    call.vm.memory.setU8(list + num, m)
                    num++
                }
                if (num >= max) break
            }
            num
        }

        "absv" -> abs(args[0])
        "minv" -> minOf(args[0], args[1])
        "maxv" -> maxOf(args[0], args[1])
        "rnd" -> if (args[1] <= args[0]) args[0] else rollInclusive(host, args[0], args[1])

        "read_save_directory" -> {
            host.saves.readDirectory()
            host.refreshSaveTitles(call.vm.memory)
            0
        }
        "write_save_directory" -> {
            host.captureSaveTitles(call.vm.memory)
            host.saves.writeDirectory()
            0
        }
        "savegame_title" -> host.saveTitlePointer(call.vm.memory, SaveSlot(args[0])).raw
        "set_savegame_title" -> {
            val title = call.vm.memory.cString(VmPointer(args[0]))
            host.setSaveTitle(call.vm.memory, SaveSlot(args[1]), title)
            0
        }
        "restore_items" -> {
            if (args[0] !in 0..SaveSlot.NUM_SAVEGAMES) throw VmFault("save slot ${args[0]} is out of range")
            host.screen.releaseEntityWindows()
            host.notifications.cancelEntityRequests()
            restoreRange(call, host.saves, itemsBinName(args[0]), FIRST_ITEM, LAST_ITEM, restoring = true, host::objectDestroyed)
            host.cartographer.readBack(host.saves.read(mapBinName(args[0])))
            0
        }
        "restore_level_objects" -> {
            val slot = args[0]
            if (slot !in 0..SaveSlot.NUM_SAVEGAMES) throw VmFault("save slot $slot is out of range")
            val curLvl = args[1]
            restoreRange(call, host.saves, lvlBinName(curLvl, slot), FIRST_LVL_OBJ, LAST_LVL_OBJ, restoring = true, host::objectDestroyed)
            for (lvl in 1..NUM_LEVELS) {
                if (lvl == curLvl) continue
                if (!host.saves.copy(lvlBinName(lvl, slot), lvlTmpName(lvl))) {
                    throw VmFault("cannot copy ${lvlBinName(lvl, slot)} to ${lvlTmpName(lvl)}")
                }
            }
            0
        }
        "resume_items" -> {
            host.screen.releaseEntityWindows()
            host.notifications.cancelEntityRequests()
            restoreRange(call, host.saves, ITM_TMP_NAME, args[0], args[1], restoring = args[2] != 0, host::objectDestroyed)
            0
        }
        "resume_level" -> {
            restoreRange(call, host.saves, lvlTmpName(args[0]), FIRST_LVL_OBJ, LAST_LVL_OBJ, restoring = true, host::objectDestroyed)
            0
        }
        "save_game" -> {
            val slot = args[0]
            val curLvl = args[1]
            if (slot !in 1..SaveSlot.NUM_SAVEGAMES) throw VmFault("illegal attempt to save slot $slot")
            saveRange(call.vm, host.saves, itemsBinName(slot), FIRST_ITEM, LAST_ITEM)
            saveRange(call.vm, host.saves, lvlBinName(curLvl, slot), FIRST_LVL_OBJ, LAST_LVL_OBJ)
            for (lvl in 1..NUM_LEVELS) {
                if (lvl == curLvl) continue
                if (!host.saves.copy(lvlTmpName(lvl), lvlBinName(lvl, slot))) return 0
            }
            host.saves.write(mapBinName(slot), host.cartographer.written())
            1
        }
        "suspend_game" -> {
            saveRange(call.vm, host.saves, ITM_TMP_NAME, FIRST_ITEM, LAST_ITEM)
            saveRange(call.vm, host.saves, lvlTmpName(args[0]), FIRST_LVL_OBJ, LAST_LVL_OBJ)
            0
        }
        "change_level" -> {
            saveRange(call.vm, host.saves, lvlTmpName(args[0]), FIRST_LVL_OBJ, LAST_LVL_OBJ)
            restoreRange(call, host.saves, lvlTmpName(args[1]), FIRST_LVL_OBJ, LAST_LVL_OBJ, restoring = true, host::objectDestroyed)
            0
        }
        "open_transfer_file" -> host.transfer.open(call.vm.memory.cString(VmPointer(args[0])))
        "close_transfer_file" -> {
            host.transfer.close()
            0
        }
        "player_attrib" -> host.transfer.playerAttrib(args[0], args[1], args[2])
        "item_attrib" -> host.transfer.itemAttrib(args[0], args[1], args[2])
        "arrow_count" -> host.transfer.arrowCount(args[0])
        "read_initial_items" -> {
            restoreRange(call, host.saves, itemsBinName(0), FIRST_ITEM, LAST_ITEM, restoring = false, host::objectDestroyed)
            0
        }
        "write_initial_tempfiles" -> {
            saveRange(call.vm, host.saves, ITM_TMP_NAME, FIRST_ITEM, LAST_ITEM)
            for (lvl in 1..NUM_LEVELS) {
                if (!host.saves.copy(lvlBinName(lvl, 0), lvlTmpName(lvl))) {
                    throw VmFault("cannot copy ${lvlBinName(lvl, 0)} to ${lvlTmpName(lvl)}")
                }
            }
            0
        }

        "load_sound_block" -> {
            val first = args[0]
            val last = args[1]
            if (last >= first && args[2] != 0) {
                // Blocks 0-8 are the common effects (indices 0..49); any other start is level effects (50..63).
                val slot = if (first == 0) 0 else COMMON_SOUND_SLOTS
                val limit = if (first == 0) COMMON_SOUND_SLOTS else SOUND_SLOTS - COMMON_SOUND_SLOTS
                val ids = mutableListOf<Int>()
                var ptr = VmPointer(args[2])
                while (true) {
                    val id = call.vm.memory.u32(ptr)
                    if (id == 0) break
                    if (ids.size >= limit) throw VmFault("sound block of ${ids.size + 1} entries is too large")
                    ids += id
                    ptr += 4
                }
                host.sound.loadBlock(slot, ids)
            }
            0
        }
        "sound_effect" -> {
            host.sound.playEffect(args[0])
            0
        }
        "play_sequence" -> {
            host.sound.playMusic(ResourceId(args[0]), ResourceId(args[1]), ResourceId(args[2]))
            0
        }
        "set_sound_status" -> {
            host.sound.enabled = args[0] != 0
            0
        }
        "shutdown_sound" -> {
            host.sound.shutdown()
            0
        }
        "unload_music" -> {
            host.sound.stopMusic()
            0
        }

        "beep" -> {
            host.sound.beep()
            0
        }

        "init_sound", "load_music",
        "thrash_cache", "diagnose", "create_initial_binary_files" -> 0

        "flush_cache" -> 1
        "heapfree" -> 0x100000
        "wait_vertical_retrace" -> {
            host.clock.vblanks(1)
            0
        }
        "envval" -> -1
        "dice" -> {
            val ndice = args[0]
            val nsides = args[1]
            var total = args[2]
            if (nsides > 0) {
                repeat(ndice) { total += rollInclusive(host, 1, nsides) }
            }
            total
        }
        "load_string" -> {
            val dest = VmPointer(args[0])
            val bytes = host.resource(ResourceId(args[1]))
            if (bytes.size < 2 || bytes[0] != 'S'.code.toByte() || bytes[1] != ':'.code.toByte()) {
                throw VmFault("load_string: res ${args[1]} is not a string resource")
            }
            var terminated = false
            for (i in 2 until bytes.size) {
                val b = bytes[i].toInt() and 0xFF
                call.vm.memory.setU8(dest + (i - 2), b)
                if (b == 0) {
                    terminated = true
                    break
                }
            }
            if (!terminated) call.vm.memory.setU8(dest + (bytes.size - 2), 0)
            ruleBookWord = call.vm to dest
            0
        }
        "load_resource" -> {
            val dest = VmPointer(args[0])
            val bytes = host.resource(ResourceId(args[1]))
            for (i in bytes.indices) {
                call.vm.memory.setU8(dest + i, bytes[i].toInt() and 0xFF)
            }
            0
        }
        "copy_string" -> {
            val s = call.vm.memory.cString(VmPointer(args[0]))
            val dest = VmPointer(args[1])
            for (i in s.indices) call.vm.memory.setU8(dest + i, s[i].code and 0xFF)
            call.vm.memory.setU8(dest + s.length, 0)
            0
        }
        "string_force_lower" -> {
            forceStringCase(call.vm.memory, VmPointer(args[0]), upper = false)
            0
        }
        "string_force_upper" -> {
            forceStringCase(call.vm.memory, VmPointer(args[0]), upper = true)
            0
        }
        "string_len" -> call.vm.memory.cString(VmPointer(args[0])).length
        "string_compare" -> {
            val left = VmPointer(args[0])
            val right = VmPointer(args[1])
            val a = call.vm.memory.cString(left)
            val b = call.vm.memory.cString(right)
            val word = ruleBookWord
            if (word != null && word.first === call.vm && (word.second == left || word.second == right)) {
                ruleBookWord = null
                0
            } else {
                compareAsciiIgnoreCase(a, b)
            }
        }
        "strval" -> {
            if (args[0] == 0) -1 else call.vm.memory.cString(VmPointer(args[0])).trim().toIntOrNull() ?: -1
        }

        else -> throw UnimplementedNative(name)
        }
    } catch (e: ResFormatException) {
        throw VmFault("$name: ${e.message}", e)
    }
}
