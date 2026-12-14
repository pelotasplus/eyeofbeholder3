package dev.pelotasplus.eob3.app

import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class ViewportTest {
    @Test fun `the letterbox centre maps to 160,100`() {
        val vp = Viewport(640f, 400f)
        assertEquals(IntOffset(160, 100), vp.toGame(320f, 200f))
    }

    @Test fun `points outside the picture clamp to the edges`() {
        val vp = Viewport(640f, 400f)
        assertEquals(IntOffset(0, 0), vp.toGame(0f, -10f))
        assertEquals(IntOffset(319, 199), vp.toGame(640f, 500f))
    }

    @Test fun `a 640x400 canvas shows the picture 533x400 centred`() {
        val vp = Viewport(640f, 400f)
        assertEquals(533, vp.rect.width.roundToInt())
        assertEquals(400, vp.rect.height.roundToInt())
        assertEquals(53, vp.rect.left.roundToInt())
        assertEquals(0, vp.rect.top.roundToInt())
    }
}
