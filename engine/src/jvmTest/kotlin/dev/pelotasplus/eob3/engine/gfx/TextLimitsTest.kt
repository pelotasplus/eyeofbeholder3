package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class TextLimitsTest {
    private fun font(): ByteArray {
        val le = Le().u16(128).u16(1).u32(0)
        repeat(256) { le.u8(it) }
        var at = 8 + 256 + 128 * 2
        repeat(128) {
            le.u16(at)
            at += 3
        }
        repeat(128) { le.u16(1).u8(15) }
        return le.toByteArray()
    }

    @Test fun `a scroll clips to the visible pane when its edge grew past the buffer`() {
        val screen = Screen()
        val window = screen.assignWindow(ObjectIndex(0), 0, 0, 9, 4)
        val pane = screen.pane(window)
        pane.x1 = 50_000_000
        val res = ResFile(SyntheticRes.build(mapOf(10 to font())))
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
        try {
            val future = executor.submit {
                val text = TextWindows(screen, res) { "" }
                text.window(TextWindowId(0), window)
                text.style(TextWindowId(0), ResourceId(10), J_LEFT)
                text.xy(TextWindowId(0), 0, 0)
                text.sprint(TextWindowId(0), "A\nA\nA\nA\nA", emptyList())
            }
            future.get(10, TimeUnit.SECONDS)
            assertEquals(15, pane.buffer[0, 0])
            assertEquals(15, pane.buffer[0, 3])
            assertEquals(0, pane.buffer[0, 4])
        } finally {
            executor.shutdownNow()
        }
    }
}
