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
            future.get(5, TimeUnit.SECONDS)
            assertEquals(3, screen.page1[0, 0])
            assertEquals(7, screen.page1[1, 0])
            assertEquals(0, screen.readDot(WindowId.PAGE1, Int.MIN_VALUE, Int.MIN_VALUE))
            assertEquals(3, screen.page1[319, 199])
        } finally {
            executor.shutdownNow()
        }
    }
}
