package dev.pelotasplus.eob3.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

class ViewportTest {
    @Test fun `the letterbox centre, quarters and interior corners map to expected points`() {
        val vp = Viewport(640f, 400f)
        assertEquals(IntOffset(160, 100), vp.toGame(320f, 200f))
        assertEquals(IntOffset(0, 0), vp.toGame(vp.rect.left, vp.rect.top))
        assertEquals(IntOffset(0, 199), vp.toGame(vp.rect.left, vp.rect.bottom - 1f))
        assertEquals(IntOffset(80, 50), vp.toGame(vp.rect.left + vp.rect.width / 4f, vp.rect.top + vp.rect.height / 4f))
        assertEquals(IntOffset(319, 199), vp.toGame(vp.rect.right - 1f, vp.rect.bottom - 1f))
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
        assertEquals(0f, vp.rect.top)
    }

    @Test fun `an exactly 4 by 3 canvas fills the viewport`() {
        val vp = Viewport(640f, 480f)
        assertEquals(640f, vp.rect.width)
        assertEquals(480f, vp.rect.height)
        assertEquals(0f, vp.rect.left)
        assertEquals(0f, vp.rect.top)
        assertEquals(IntOffset(0, 0), vp.toGame(0f, 0f))
        assertEquals(IntOffset(160, 100), vp.toGame(320f, 240f))
        assertEquals(IntOffset(319, 199), vp.toGame(640f, 480f))
    }

    @Test fun `a wide canvas letterboxes horizontally`() {
        val vp = Viewport(1000f, 500f)
        assertEquals(0, vp.rect.top.roundToInt())
        assertEquals(167, vp.rect.left.roundToInt())
        assertEquals(667, vp.rect.width.roundToInt())
        assertEquals(500, vp.rect.height.roundToInt())
        assertEquals(IntOffset(0, 0), vp.toGame(vp.rect.left, 0f))
        assertEquals(IntOffset(319, 199), vp.toGame(vp.rect.right - 1f, 499f))
        assertEquals(
            IntOffset(80, 50),
            vp.toGame(vp.rect.left + vp.rect.width / 4f, vp.rect.height / 4f),
        )
    }

    @Test fun `a portrait canvas letterboxes vertically and keeps the centre mapping`() {
        val vp = Viewport(400f, 640f)
        assertEquals(400, vp.rect.width.roundToInt())
        assertEquals(300, vp.rect.height.roundToInt())
        assertEquals(0, vp.rect.left.roundToInt())
        assertEquals(170, vp.rect.top.roundToInt())
        assertEquals(IntOffset(160, 100), vp.toGame(200f, 320f))
        assertEquals(IntOffset(0, 0), vp.toGame(0f, 0f))
        assertEquals(IntOffset(319, 199), vp.toGame(400f, 640f))
        assertEquals(IntOffset(0, 0), vp.toGame(0f, 170f))
        assertEquals(IntOffset(319, 199), vp.toGame(399f, 469f))
        assertEquals(IntOffset(160, 0), vp.toGame(200f, 170f))
        assertEquals(IntOffset(160, 199), vp.toGame(200f, 470f))
    }

    @Test fun `integer scale maps the centre and edges through its rect`() {
        val vp = Viewport(900f, 700f, integerScale = true)
        assertEquals(IntOffset(0, 0), vp.toGame(130f, 110f))
        assertEquals(IntOffset(80, 50), vp.toGame(290f, 230f))
        assertEquals(IntOffset(160, 100), vp.toGame(450f, 350f))
        assertEquals(IntOffset(319, 199), vp.toGame(769f, 589f))
        assertEquals(IntOffset(0, 0), vp.toGame(100f, 100f))
        assertEquals(IntOffset(319, 199), vp.toGame(800f, 650f))
    }

    @Test fun `negative canvas dimensions return Zero`() {
        val negativeWidth = Viewport(-1f, 480f)
        assertEquals(Rect.Zero, negativeWidth.rect)
        assertEquals(IntOffset.Zero, negativeWidth.toGame(10f, 10f))
        val negativeHeight = Viewport(640f, -1f)
        assertEquals(Rect.Zero, negativeHeight.rect)
        assertEquals(IntOffset.Zero, negativeHeight.toGame(10f, 10f))
        assertEquals(IntOffset.Zero, Viewport(-1f, -1f).toGame(10f, 10f))
        assertEquals(Rect.Zero, Viewport(-1f, 480f, integerScale = true).rect)
        assertEquals(Rect.Zero, Viewport(640f, -1f, integerScale = true).rect)
    }

    @Test fun `non-finite canvas dimensions return Zero and map to the origin`() {
        for ((w, h) in listOf(
            Float.NaN to 400f,
            400f to Float.NaN,
            Float.POSITIVE_INFINITY to 400f,
            400f to Float.NEGATIVE_INFINITY,
        )) {
            val vp = Viewport(w, h)
            assertEquals(Rect.Zero, vp.rect, "$w x $h")
            assertEquals(IntOffset.Zero, vp.toGame(10f, 20f), "$w x $h")
            assertEquals(Rect.Zero, Viewport(w, h, integerScale = true).rect, "$w x $h integer")
        }
    }

    @Test fun `non-finite pointer coordinates clamp instead of throwing`() {
        val vp = Viewport(640f, 400f)
        assertEquals(IntOffset(0, 0), vp.toGame(Float.NaN, Float.NaN))
        assertEquals(IntOffset(319, 0), vp.toGame(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY))
        assertEquals(IntOffset(0, 199), vp.toGame(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY))
    }

    @Test fun `a huge finite canvas is refused instead of overflowing`() {
        val huge = Viewport(Float.MAX_VALUE, Float.MAX_VALUE, integerScale = true)
        assertEquals(Rect.Zero, huge.rect)
        assertEquals(Rect.Zero, Viewport(Float.MAX_VALUE, 400f).rect)
        assertEquals(Rect.Zero, Viewport(1_000_001f, 500f, integerScale = true).rect)
        val large = Viewport(1_000_000f, 1_000_000f, integerScale = true)
        assertEquals(1_000_000f, large.rect.width)
        assertEquals(750_000f, large.rect.height)
        assertEquals(0f, large.rect.left)
        assertEquals(125_000f, large.rect.top)
    }

    @Test fun `integerScale on a zero canvas returns Zero`() {
        assertEquals(Rect.Zero, Viewport(0f, 240f, integerScale = true).rect)
        assertEquals(Rect.Zero, Viewport(320f, 0f, integerScale = true).rect)
    }

    @Test fun `integerScale falls back to fractional fitting on a small canvas`() {
        val vp = Viewport(300f, 225f, integerScale = true)
        assertEquals(300f, vp.rect.width)
        assertEquals(225f, vp.rect.height)
        assertEquals(0f, vp.rect.left)
        assertEquals(0f, vp.rect.top)
        assertEquals(IntOffset(160, 100), vp.toGame(150f, 112.5f))
    }

    @Test fun `integerScale picks largest integer multiple of 320x240`() {
        val vp = Viewport(1000f, 800f, integerScale = true)
        assertEquals(960, vp.rect.width.roundToInt())
        assertEquals(720, vp.rect.height.roundToInt())
        assertEquals(20, vp.rect.left.roundToInt())
        assertEquals(40, vp.rect.top.roundToInt())

        val medium = Viewport(900f, 700f, integerScale = true)
        assertEquals(640, medium.rect.width.roundToInt())
        assertEquals(480, medium.rect.height.roundToInt())
        assertEquals(130, medium.rect.left.roundToInt())
        assertEquals(110, medium.rect.top.roundToInt())

        val justUnder = Viewport(639f, 480f, integerScale = true)
        assertEquals(320, justUnder.rect.width.roundToInt())
        assertEquals(240, justUnder.rect.height.roundToInt())

        val double = Viewport(640f, 480f, integerScale = true)
        assertEquals(640, double.rect.width.roundToInt())
        assertEquals(480, double.rect.height.roundToInt())
        assertEquals(0, double.rect.left.roundToInt())
        assertEquals(0, double.rect.top.roundToInt())

        val exact = Viewport(330f, 250f, integerScale = true)
        assertEquals(320, exact.rect.width.roundToInt())
        assertEquals(240, exact.rect.height.roundToInt())
        assertEquals(5, exact.rect.left.roundToInt())
        assertEquals(5, exact.rect.top.roundToInt())

        val tiny = Viewport(200f, 200f, integerScale = true)
        assertEquals(200, tiny.rect.width.roundToInt())
        assertEquals(150, tiny.rect.height.roundToInt())
        assertEquals(25, tiny.rect.top.roundToInt())

        val zeroHeight = Viewport(640f, 0f)
        assertEquals(Rect.Zero, zeroHeight.rect)
        val zeroWidth = Viewport(0f, 480f)
        assertEquals(Rect.Zero, zeroWidth.rect)
        val zero = Viewport(0f, 0f)
        assertEquals(IntOffset.Zero, zero.toGame(50f, 50f))
        assertEquals(0f, zero.rect.width)
        assertEquals(0f, zero.rect.height)
    }
}
