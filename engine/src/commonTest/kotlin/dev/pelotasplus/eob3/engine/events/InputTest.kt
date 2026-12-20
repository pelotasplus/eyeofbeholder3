package dev.pelotasplus.eob3.engine.events

import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.WindowId
import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputTest {
    private fun drain(queue: EventQueue): List<Pair<EventType, Int>> {
        val out = mutableListOf<Pair<EventType, Int>>()
        while (true) {
            val ev = queue.fetch() ?: break
            out.add(ev.type to ev.parameter)
        }
        return out
    }

    @Test fun `a move into a region window posts enter once, and leaving posts leave once`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.ENTER_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.LEAVE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }

        input.move(5, 5)
        assertEquals(listOf(EventType.MOUSEMOVE to ((5 shl 16) or 5)), drain(queue))

        input.move(12, 12)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((12 shl 16) or 12),
                EventType.ENTER_REGION to wnd.value,
            ),
            drain(queue),
        )

        input.move(15, 15)
        assertEquals(listOf(EventType.MOUSEMOVE to ((15 shl 16) or 15)), drain(queue))

        input.move(25, 25)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((25 shl 16) or 25),
                EventType.LEAVE_REGION to wnd.value,
            ),
            drain(queue),
        )

        input.move(30, 30)
        assertEquals(listOf(EventType.MOUSEMOVE to ((30 shl 16) or 30)), drain(queue))
    }

    @Test fun `two enter-region requests for one window both fire on entering`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.ENTER_REGION, wnd.value)
        notes.add(ObjectIndex(2), MessageNumber(6), EventType.ENTER_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }

        input.move(5, 5)
        drain(queue)
        input.move(12, 12)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((12 shl 16) or 12),
                EventType.ENTER_REGION to wnd.value,
                EventType.ENTER_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `two leave-region requests for one window both fire on leaving`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.LEAVE_REGION, wnd.value)
        notes.add(ObjectIndex(2), MessageNumber(6), EventType.LEAVE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }

        input.move(12, 12)
        drain(queue)
        input.move(25, 25)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((25 shl 16) or 25),
                EventType.LEAVE_REGION to wnd.value,
                EventType.LEAVE_REGION to wnd.value,
            ),
            drain(queue),
        )
        input.move(26, 26)
        assertEquals(listOf(EventType.MOUSEMOVE to ((26 shl 16) or 26)), drain(queue))
    }

    @Test fun `a region request added while inside fires enter on the next move`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        drain(queue)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.ENTER_REGION, wnd.value)
        input.move(16, 16)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((16 shl 16) or 16),
                EventType.ENTER_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `a leave request added while inside fires once on leaving`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        drain(queue)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.LEAVE_REGION, wnd.value)
        input.move(16, 16)
        assertEquals(listOf(EventType.MOUSEMOVE to ((16 shl 16) or 16)), drain(queue))
        input.move(25, 25)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((25 shl 16) or 25),
                EventType.LEAVE_REGION to wnd.value,
            ),
            drain(queue),
        )
        input.move(26, 26)
        assertEquals(listOf(EventType.MOUSEMOVE to ((26 shl 16) or 26)), drain(queue))
    }

    @Test fun `re-entering a region window posts enter again`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.ENTER_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.LEAVE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(12, 12)
        input.move(25, 25)
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((25 shl 16) or 25),
                EventType.ENTER_REGION to wnd.value,
                EventType.LEAVE_REGION to wnd.value,
            ),
            drain(queue),
        )
        input.move(12, 12)
        assertEquals(
            listOf(EventType.MOUSEMOVE to ((12 shl 16) or 12), EventType.ENTER_REGION to wnd.value),
            drain(queue),
        )
    }

    @Test fun `two moves leave one mouse-move event with the last position`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 20)
        input.move(30, 40)

        assertEquals(listOf(EventType.MOUSEMOVE to ((40 shl 16) or 30)), drain(queue))
    }

    @Test fun `a click posts region events for every matching notification in order`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val w1 = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        val w2 = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 0, 0, 319, 199)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.CLICK_REGION, w2.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.CLICK_REGION, w1.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        drain(queue)
        input.button(left = true, right = false)
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.LEFT_CLICK to 0,
                EventType.CLICK_REGION to w2.value,
                EventType.CLICK_REGION to w1.value,
            ),
            drain(queue),
        )
    }

    @Test fun `a click without a prior move uses the initial pointer for region events`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 150, 90, 170, 110)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.LEFT_CLICK_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.CLICK_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.button(left = true, right = false)
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.LEFT_CLICK to 0,
                EventType.LEFT_CLICK_REGION to wnd.value,
                EventType.CLICK_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `a left press inside a click-region window posts click, left click and the region events for that window only`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val w1 = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        val w2 = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 50, 50, 60, 60)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.LEFT_CLICK_REGION, w1.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.LEFT_CLICK_REGION, w2.value)
        notes.add(ObjectIndex(1), MessageNumber(7), EventType.CLICK_REGION, w1.value)
        notes.add(ObjectIndex(1), MessageNumber(8), EventType.CLICK_REGION, w2.value)

        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        drain(queue)

        input.button(left = true, right = false)
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.LEFT_CLICK to 0,
                EventType.LEFT_CLICK_REGION to w1.value,
                EventType.CLICK_REGION to w1.value,
            ),
            drain(queue),
        )
    }

    @Test fun `reset clears held buttons and the timer heartbeat`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        input.button(left = true, right = false)
        input.tick()
        input.tick()
        drain(queue)

        input.reset()
        input.button(left = false, right = false)
        assertNull(queue.peek())
        input.tick()
        input.tick()
        assertEquals(listOf(EventType.TIMER to 1), drain(queue))
    }

    @Test fun `a right press and release post click and right-click in order`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        drain(queue)

        input.button(left = false, right = true)
        assertEquals(
            listOf(EventType.CLICK to 0, EventType.RIGHT_CLICK to 0),
            drain(queue),
        )
        input.button(left = false, right = false)
        assertEquals(
            listOf(EventType.RELEASE to 0, EventType.RIGHT_RELEASE to 0),
            drain(queue),
        )
    }

    @Test fun `an ASCII key posts its low byte and an arrow posts the whole code`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.key(0x1E61) // 'a'
        input.key(0x5000) // Down
        input.key(0x4CF0) // KP_5

        assertEquals(
            listOf(
                EventType.KEYDOWN to 0x61,
                EventType.KEYDOWN to 0x5000,
                EventType.KEYDOWN to 0x4CF0,
            ),
            drain(queue),
        )
    }

    private fun walking(vararg alsoWanted: Int) = Notifications().apply {
        for (key in listOf(0x4700, 0x4800, 0x4900, 0x4B00, 0x5000, 0x4D00) + alsoWanted.toList()) {
            add(ObjectIndex(1), MessageNumber(1), EventType.KEYDOWN, key)
        }
    }

    private fun keysPosted(notifications: Notifications, vararg bios: Int): List<Int> {
        val queue = EventQueue()
        val input = Input(queue, notifications, Screen()).apply { enabled = true }
        bios.forEach(input::key)
        return drain(queue).map { it.second }
    }

    @Test fun `QWEASD walk and turn where only the walking keys are listened for`() {
        assertEquals(
            listOf(0x4700, 0x4800, 0x4900, 0x4B00, 0x5000, 0x4D00, 0x4800),
            keysPosted(walking(0x63), 0x1071, 0x1177, 0x1265, 0x1E61, 0x1F73, 0x2064, 0x1157),
        )
    }

    @Test fun `a letter stays a letter where any key, or that letter, is listened for`() {
        assertEquals(listOf(0x77), keysPosted(walking(-1), 0x1177))
        assertEquals(listOf(0x77), keysPosted(walking(0x77), 0x1177))
    }

    @Test fun `a letter stays a letter where nobody walks`() {
        assertEquals(listOf(0x77), keysPosted(Notifications(), 0x1177))
    }

    @Test fun `a key with a zero or E0 low byte posts the whole BIOS code`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.key(0x1E00)
        input.key(0x1EE0)
        input.key(0x1E41)
        assertEquals(
            listOf(
                EventType.KEYDOWN to 0x1E00,
                EventType.KEYDOWN to 0x1EE0,
                EventType.KEYDOWN to 0x41,
            ),
            drain(queue),
        )
    }

    @Test fun `the timer posts every second tick and updates a queued one`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }

        input.tick()
        assertNull(queue.peek())

        input.tick()
        val first = queue.peek()
        assertNotNull(first)
        assertEquals(EventType.TIMER, first.type)
        assertEquals(1, first.parameter)

        input.tick()
        input.tick()
        assertEquals(listOf(EventType.TIMER to 2), drain(queue))
    }

    @Test fun `input before init_interface adds nothing`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen())

        input.move(10, 10)
        input.button(left = true, right = false)
        input.key(0x1E61)
        input.tick()
        input.tick()

        assertNull(queue.peek())
        assertEquals(160, input.x)
        assertEquals(99, input.y)
    }

    @Test fun `a move outside the screen clamps to its edges`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }

        input.move(-10, 250)
        assertEquals(0, input.x)
        assertEquals(199, input.y)
        assertEquals(listOf(EventType.MOUSEMOVE to ((199 shl 16) or 0)), drain(queue))

        input.move(400, -5)
        assertEquals(319, input.x)
        assertEquals(0, input.y)
        assertEquals(listOf(EventType.MOUSEMOVE to 319), drain(queue))
    }

    @Test fun `a move to the same point adds nothing`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(40, 50)
        drain(queue)

        input.move(40, 50)
        assertNull(queue.peek())
    }

    @Test fun `right press and release inside a window post click and region events`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.RIGHT_CLICK_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.CLICK_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(7), EventType.RIGHT_RELEASE_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(8), EventType.RELEASE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        drain(queue)

        input.button(left = false, right = true)
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.RIGHT_CLICK to 0,
                EventType.RIGHT_CLICK_REGION to wnd.value,
                EventType.CLICK_REGION to wnd.value,
            ),
            drain(queue),
        )
        input.button(left = false, right = false)
        assertEquals(
            listOf(
                EventType.RELEASE to 0,
                EventType.RIGHT_RELEASE to 0,
                EventType.RIGHT_RELEASE_REGION to wnd.value,
                EventType.RELEASE_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `a left release inside a window posts release, left release and region releases`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.LEFT_RELEASE_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.RELEASE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(15, 15)
        input.button(left = true, right = false)
        drain(queue)

        input.button(left = false, right = false)
        assertEquals(
            listOf(
                EventType.RELEASE to 0,
                EventType.LEFT_RELEASE to 0,
                EventType.LEFT_RELEASE_REGION to wnd.value,
                EventType.RELEASE_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `window bounds include both edges and exclude just outside`() {
        val screen = Screen()
        val input = Input(EventQueue(), Notifications(), screen).apply { enabled = true }
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)

        input.move(10, 10)
        assertTrue(input.mouseInWindow(wnd))
        input.move(20, 20)
        assertTrue(input.mouseInWindow(wnd))
        input.move(9, 10)
        assertFalse(input.mouseInWindow(wnd))
        input.move(10, 9)
        assertFalse(input.mouseInWindow(wnd))
        input.move(21, 20)
        assertFalse(input.mouseInWindow(wnd))
        input.move(20, 21)
        assertFalse(input.mouseInWindow(wnd))
    }

    @Test fun `pressing the same button state twice posts only once`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.button(left = true, right = true)
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.LEFT_CLICK to 0,
                EventType.CLICK to 0,
                EventType.RIGHT_CLICK to 0,
            ),
            drain(queue),
        )

        input.button(left = true, right = true)
        assertNull(queue.peek())
    }

    @Test fun `a move that clamps to the current point adds nothing`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(-5, 10)
        drain(queue)

        input.move(-20, 10)
        assertEquals(0, input.x)
        assertNull(queue.peek())
    }

    @Test fun `pressing both buttons posts both click channels`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.button(left = true, right = true)
        assertEquals(
            listOf(EventType.CLICK, EventType.LEFT_CLICK, EventType.CLICK, EventType.RIGHT_CLICK),
            drain(queue).map { it.first },
        )
        input.button(left = false, right = false)
        assertEquals(
            listOf(EventType.RELEASE, EventType.LEFT_RELEASE, EventType.RELEASE, EventType.RIGHT_RELEASE),
            drain(queue).map { it.first },
        )
    }

    @Test fun `releasing one button while the other stays held posts only its release`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.button(left = true, right = true)
        drain(queue)
        input.button(left = false, right = true)
        assertEquals(
            listOf(EventType.RELEASE, EventType.LEFT_RELEASE),
            drain(queue).map { it.first },
        )
        input.button(left = true, right = true)
        assertEquals(
            listOf(EventType.CLICK, EventType.LEFT_CLICK),
            drain(queue).map { it.first },
        )
    }

    @Test fun `reset keeps the cursor position and clears held buttons`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 20)
        input.button(left = true, right = false)
        drain(queue)
        input.reset()
        assertEquals(10, input.x)
        assertEquals(20, input.y)
        input.button(left = false, right = false)
        input.move(10, 20)
        assertNull(queue.peek())
    }

    @Test fun `mouse lock blocks delivery until the final unlock reconciles latest state`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        drain(queue)

        input.lockMouse()
        input.lockMouse()
        input.move(20, 30)
        input.button(left = true, right = false)
        assertNull(queue.peek())
        assertEquals(10, input.x)
        assertEquals(10, input.y)

        input.unlockMouse()
        input.move(40, 50)
        assertNull(queue.peek())
        input.unlockMouse()
        assertEquals(
            listOf(
                EventType.CLICK to 0,
                EventType.LEFT_CLICK to 0,
                EventType.MOUSEMOVE to ((50 shl 16) or 40),
            ),
            drain(queue),
        )
        input.button(left = true, right = false)
        assertNull(queue.peek())
    }

    @Test fun `releasing a button while locked posts the release on unlock`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        drain(queue)
        input.button(left = true, right = false)
        assertEquals(listOf(EventType.CLICK, EventType.LEFT_CLICK), drain(queue).map { it.first })

        input.lockMouse()
        input.button(left = false, right = false)
        assertNull(queue.peek())
        input.unlockMouse()
        assertEquals(listOf(EventType.RELEASE, EventType.LEFT_RELEASE), drain(queue).map { it.first })

        input.button(left = true, right = false)
        assertEquals(listOf(EventType.CLICK, EventType.LEFT_CLICK), drain(queue).map { it.first })
    }

    @Test fun `a press and release fully inside a lock emit nothing on unlock`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        drain(queue)

        input.lockMouse()
        input.button(left = true, right = false)
        input.button(left = false, right = false)
        input.unlockMouse()
        assertNull(queue.peek())
        input.button(left = true, right = false)
        assertEquals(listOf(EventType.CLICK, EventType.LEFT_CLICK), drain(queue).map { it.first })
    }

    @Test fun `region notifications fire on the move reconciled by unlock`() {
        val queue = EventQueue()
        val notes = Notifications()
        val screen = Screen()
        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        notes.add(ObjectIndex(1), MessageNumber(5), EventType.ENTER_REGION, wnd.value)
        notes.add(ObjectIndex(1), MessageNumber(6), EventType.LEAVE_REGION, wnd.value)
        val input = Input(queue, notes, screen).apply { enabled = true }
        input.move(5, 5)
        drain(queue)

        input.lockMouse()
        input.move(15, 15)
        assertNull(queue.peek())
        input.unlockMouse()
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((15 shl 16) or 15),
                EventType.ENTER_REGION to wnd.value,
            ),
            drain(queue),
        )

        input.lockMouse()
        input.move(25, 25)
        input.unlockMouse()
        assertEquals(
            listOf(
                EventType.MOUSEMOVE to ((25 shl 16) or 25),
                EventType.LEAVE_REGION to wnd.value,
            ),
            drain(queue),
        )
    }

    @Test fun `unlocking while disabled discards pending state`() {
        val queue = EventQueue()
        val input = Input(queue, Notifications(), Screen()).apply { enabled = true }
        input.move(10, 10)
        drain(queue)
        input.lockMouse()
        input.move(20, 30)
        input.button(left = true, right = false)
        input.enabled = false
        input.unlockMouse()
        assertNull(queue.peek())
        assertEquals(10, input.x)
        assertEquals(10, input.y)

        input.enabled = true
        input.lockMouse()
        input.unlockMouse()
        assertNull(queue.peek())
        assertEquals(10, input.x)
    }

    @Test fun `mouseInWindow accepts points on page 2`() {
        val screen = Screen()
        val input = Input(EventQueue(), Notifications(), screen).apply { enabled = true }
        input.move(0, 0)
        assertTrue(input.mouseInWindow(WindowId.PAGE2))
        input.move(319, 199)
        assertTrue(input.mouseInWindow(WindowId.PAGE2))
        assertFalse(input.mouseInWindow(WindowId(-1)))
        assertFalse(input.mouseInWindow(WindowId(256)))
    }

    @Test fun `a free window never holds the pointer`() {
        val screen = Screen()
        val input = Input(EventQueue(), Notifications(), screen).apply { enabled = true }
        input.move(15, 15)

        val wnd = screen.assignSubwindow(ObjectIndex(1), WindowId.PAGE1, 10, 10, 20, 20)
        assertTrue(input.mouseInWindow(wnd))

        screen.release(wnd)
        assertFalse(input.mouseInWindow(wnd))
        assertFalse(input.mouseInWindow(WindowId(99)))
    }
}
