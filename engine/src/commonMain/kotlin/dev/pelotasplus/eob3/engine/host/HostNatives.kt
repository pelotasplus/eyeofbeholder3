package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.events.dispatch
import dev.pelotasplus.eob3.engine.gfx.TextWindowId
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.gfx.drawBitmap
import dev.pelotasplus.eob3.engine.gfx.lightFade
import dev.pelotasplus.eob3.engine.gfx.setPalette
import dev.pelotasplus.eob3.engine.res.decodePalette
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.NativeCall
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.VmPointer
import kotlin.math.abs

class HostNatives(private val host: Host) : Natives {
    override suspend fun call(call: NativeCall, name: String, args: List<Int>): Int = when (name) {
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
        "draw_bitmap" -> {
            val table = ResourceId(args[1])
            val frames = host.framesOf(table)
            val frame = frames.getOrNull(args[2]) ?: throw VmFault("bitmap frame ${args[2]} out of bounds for $table")
            host.screen.drawBitmap(
                WindowId(args[0]),
                frame,
                args[3],
                args[4],
                args[5],
                args[6],
                host.fades,
                args[7],
                args[8],
            )
            0
        }
        "set_palette" -> {
            val palette = decodePalette(host.res.bytesOf(args[1]))
            host.dac.setPalette(args[0], palette, host.fades)
            host.clock.vblanks((palette.colours.size + 15) / 16)
            0
        }
        "light_fade" -> {
            host.dac.lightFade(args[1])
            0
        }
        "color_fade" -> {
            host.screen.refresh(WindowId(args[0]), WindowId(args[1]))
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
            host.withMemory(call.vm.memory) {
                val fmt = call.vm.memory.cString(VmPointer(args[1]))
                host.text.sprint(TextWindowId(args[0]), fmt, args.drop(2))
            }
            0
        }
        "home" -> {
            host.text.home(TextWindowId(args[0]))
            0
        }
        "get_text_x" -> host.text.textX(TextWindowId(args[0]))
        "get_text_y" -> host.text.textY(TextWindowId(args[0]))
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
            host.queue.add(EventType(args[1]), args[2], args[0])
            0
        }
        "flush_input_events" -> {
            host.queue.flushInput()
            0
        }
        "flush_event_queue" -> {
            host.queue.remove(args[1].takeIf { it != -1 }?.let(::EventType), args[2], args[0])
            0
        }
        "peek_event" -> if (host.queue.peek() != null) 1 else 0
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
        "show_mouse" -> {
            host.pointer.show()
            0
        }
        "hide_mouse" -> {
            host.pointer.hide()
            0
        }
        "mouse_in_window" -> if (host.input.mouseInWindow(WindowId(args[0]))) 1 else 0
        "mouse_XY" -> (host.input.y shl 16) or (host.input.x and 0xFFFF)

        "absv" -> abs(args[0])
        "minv" -> minOf(args[0], args[1])
        "maxv" -> maxOf(args[0], args[1])
        "rnd" -> if (args[1] <= args[0]) args[0] else host.random.nextInt(args[0], args[1] + 1)

        "read_save_directory" -> {
            host.saves.readDirectory()
            0
        }
        "write_save_directory" -> {
            host.saves.writeDirectory()
            0
        }
        "savegame_title" -> host.saveTitlePointer(call.vm.memory, SaveSlot(args[0])).raw
        "set_savegame_title" -> {
            val title = call.vm.memory.cString(VmPointer(args[0]))
            host.saves.setTitle(SaveSlot(args[1]), title)
            0
        }

        "init_sound", "shutdown_sound", "sound_effect", "load_sound_block", "create_initial_binary_files" -> 0

        else -> throw UnimplementedNative(name)
    }
}
