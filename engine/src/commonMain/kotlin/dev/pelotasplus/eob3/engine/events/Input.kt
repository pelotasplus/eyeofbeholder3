package dev.pelotasplus.eob3.engine.events

import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.gfx.WindowId

class Input(
    private val queue: EventQueue,
    private val notifications: Notifications,
    private val screen: Screen,
) {
    var enabled: Boolean = false
    var x: Int = 160
        private set
    var y: Int = 99
        private set

    private var left = false
    private var right = false
    private var heartbeat = 0
    private var locks = 0
    private var pendingX = x
    private var pendingY = y
    private var pendingLeft = false
    private var pendingRight = false

    fun reset() {
        heartbeat = 0
        left = false
        right = false
        locks = 0
        pendingX = x
        pendingY = y
        pendingLeft = false
        pendingRight = false
    }

    fun lockMouse() {
        locks++
    }

    fun unlockMouse() {
        if (locks == 0) return
        locks--
        if (locks > 0) return
        if (!enabled) {
            pendingX = x
            pendingY = y
            pendingLeft = left
            pendingRight = right
            return
        }
        applyButtons(pendingLeft, pendingRight)
        applyMove(pendingX, pendingY)
    }

    fun move(x: Int, y: Int) {
        if (!enabled) return
        val cx = x.coerceIn(0, Screen.WIDTH - 1)
        val cy = y.coerceIn(0, Screen.HEIGHT - 1)
        pendingX = cx
        pendingY = cy
        if (locks > 0) return
        applyMove(cx, cy)
    }

    private fun applyMove(cx: Int, cy: Int) {
        if (cx == this.x && cy == this.y) return
        this.x = cx
        this.y = cy

        val packed = (cy shl 16) or (cx and 0xFFFF)
        val existing = queue.find(EventType.MOUSEMOVE, -1)
        if (existing == null) queue.add(EventType.MOUSEMOVE, packed, -1) else existing.parameter = packed

        for (req in notifications.requests(EventType.ENTER_REGION)) {
            if (mouseInWindow(WindowId(req.parameter))) {
                if ((req.status and Request.NSX_IN_REGION) == 0) {
                    req.status = req.status or Request.NSX_IN_REGION
                    queue.add(EventType.ENTER_REGION, req.parameter, -1)
                }
            } else {
                req.status = req.status and Request.NSX_IN_REGION.inv()
            }
        }

        for (req in notifications.requests(EventType.LEAVE_REGION)) {
            if (!mouseInWindow(WindowId(req.parameter))) {
                if ((req.status and Request.NSX_OUT_REGION) != 0) {
                    req.status = req.status and Request.NSX_OUT_REGION.inv()
                    queue.add(EventType.LEAVE_REGION, req.parameter, -1)
                }
            } else {
                req.status = req.status or Request.NSX_OUT_REGION
            }
        }
    }

    fun button(left: Boolean, right: Boolean) {
        if (!enabled) return
        pendingLeft = left
        pendingRight = right
        if (locks > 0) return
        applyButtons(left, right)
    }

    private fun applyButtons(left: Boolean, right: Boolean) {
        if (left != this.left) {
            this.left = left
            queue.add(if (left) EventType.CLICK else EventType.RELEASE, 0, -1)
            queue.add(if (left) EventType.LEFT_CLICK else EventType.LEFT_RELEASE, 0, -1)
            addRegionEvent(if (left) EventType.LEFT_CLICK_REGION else EventType.LEFT_RELEASE_REGION)
            addRegionEvent(if (left) EventType.CLICK_REGION else EventType.RELEASE_REGION)
        }
        if (right != this.right) {
            this.right = right
            queue.add(if (right) EventType.CLICK else EventType.RELEASE, 0, -1)
            queue.add(if (right) EventType.RIGHT_CLICK else EventType.RIGHT_RELEASE, 0, -1)
            addRegionEvent(if (right) EventType.RIGHT_CLICK_REGION else EventType.RIGHT_RELEASE_REGION)
            addRegionEvent(if (right) EventType.CLICK_REGION else EventType.RELEASE_REGION)
        }
    }

    fun key(biosKey: Int) {
        if (!enabled) return
        val ascii = biosKey and 0xFF
        val param = if (biosKey == KP_5 || ascii == 0 || ascii == 0xE0) biosKey else ascii
        queue.add(EventType.KEYDOWN, walkingKey(param) ?: param, -1)
    }

    /**
     * Q W E A S D as the keypad's turn and step keys, where the game listens for those and neither for
     * any key nor the letter itself, so typing still gets letters.
     */
    private fun walkingKey(param: Int): Int? {
        val walk = WALKING_KEYS[param.toChar().lowercaseChar()] ?: return null
        val wanted = notifications.requests(EventType.KEYDOWN).map { it.parameter }
        if (-1 in wanted || param in wanted || walk !in wanted) return null
        return walk
    }

    fun tick() {
        if (!enabled) return
        heartbeat++
        if ((heartbeat and 1) == 0) {
            val half = heartbeat ushr 1
            val existing = queue.find(EventType.TIMER, -1)
            if (existing == null) queue.add(EventType.TIMER, half, -1) else existing.parameter = half
        }
    }

    fun mouseInWindow(id: WindowId): Boolean {
        val pane = screen.paneOrNull(id) ?: return false
        return x in pane.x0..pane.x1 && y in pane.y0..pane.y1
    }

    private fun addRegionEvent(type: EventType) {
        for (req in notifications.requests(type)) {
            if (mouseInWindow(WindowId(req.parameter))) {
                queue.add(type, req.parameter, -1)
            }
        }
    }

    companion object {
        const val KP_5 = 0x4CF0

        private val WALKING_KEYS = mapOf(
            'q' to 0x4700, 'w' to 0x4800, 'e' to 0x4900,
            'a' to 0x4B00, 's' to 0x5000, 'd' to 0x4D00,
        )
    }
}
