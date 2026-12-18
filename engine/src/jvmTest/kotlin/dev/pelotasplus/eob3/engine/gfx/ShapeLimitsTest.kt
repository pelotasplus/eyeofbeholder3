package dev.pelotasplus.eob3.engine.gfx

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class ShapeLimitsTest {
    @Test fun `extreme rectangle coordinates clip without walking the full range`() {
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
        try {
            val screen = Screen()
            val future = executor.submit {
                screen.fillRect(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 7)
                screen.hashRect(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 3)
                screen.drawDot(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE, 9)
            }
            future.get(10, TimeUnit.SECONDS)
            assertEquals(3, screen.page1[0, 0])
            assertEquals(7, screen.page1[1, 0])
            assertEquals(0, screen.readDot(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE))
            assertEquals(3, screen.page1[319, 199])
            screen.wipe(WindowId.PAGE1, 0)
            screen.drawLine(WindowId.PAGE1, Int.MIN_VALUE, 0, Int.MAX_VALUE, 0, 5)
            assertEquals(5, screen.page1[0, 0])
            assertEquals(5, screen.page1[160, 0])
            assertEquals(5, screen.page1[319, 0])
            assertEquals(320, screen.page1.pixels.count { it != 0.toByte() })
            screen.drawLine(WindowId.PAGE1, Int.MIN_VALUE, -1000, Int.MAX_VALUE, -1000, 8)
            assertEquals(320, screen.page1.pixels.count { it != 0.toByte() })
            screen.wipe(WindowId.PAGE1, 0)
            screen.drawLine(WindowId.PAGE1, 0, Int.MIN_VALUE, 0, Int.MAX_VALUE, 6)
            assertEquals(6, screen.page1[0, 0])
            assertEquals(6, screen.page1[0, 199])
            assertEquals(200, screen.page1.pixels.count { it != 0.toByte() })
            screen.wipe(WindowId.PAGE1, 0)
            screen.drawLine(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, 4)
            assertEquals(4, screen.page1[0, 0])
            assertEquals(4, screen.page1[199, 199])
            assertEquals(200, screen.page1.pixels.count { it != 0.toByte() })
            screen.wipe(WindowId.PAGE1, 0)
            screen.drawLine(WindowId.PAGE1, 0, 0, 1280, 0, 5)
            assertEquals(5, screen.page1[319, 0])
            assertEquals(320, screen.page1.pixels.count { it != 0.toByte() })
        } finally {
            executor.shutdownNow()
        }
    }
}
