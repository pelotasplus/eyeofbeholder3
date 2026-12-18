package dev.pelotasplus.eob3.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import dev.pelotasplus.eob3.engine.gfx.Screen

class Viewport(
    val canvasW: Float,
    val canvasH: Float,
    val integerScale: Boolean = false,
) {
    val rect: Rect = run {
        if (
            !canvasW.isFinite() || !canvasH.isFinite() || canvasW <= 0f || canvasH <= 0f ||
            canvasW > MAX_CANVAS || canvasH > MAX_CANVAS
        ) {
            Rect.Zero
        } else if (integerScale) {
            val k = minOf((canvasW / Screen.WIDTH).toInt(), (canvasH / CRT_HEIGHT).toInt())
            if (k >= 1) {
                val w = (Screen.WIDTH * k).toFloat()
                val h = (CRT_HEIGHT * k).toFloat()
                Rect(Offset((canvasW - w) / 2f, (canvasH - h) / 2f), Size(w, h))
            } else {
                aspectFit(canvasW, canvasH)
            }
        } else {
            aspectFit(canvasW, canvasH)
        }
    }

    fun toGame(x: Float, y: Float): IntOffset {
        if (rect.width <= 0f || rect.height <= 0f) return IntOffset.Zero
        val gx = (((x - rect.left) / rect.width) * Screen.WIDTH).toInt().coerceIn(0, Screen.WIDTH - 1)
        val gy = (((y - rect.top) / rect.height) * Screen.HEIGHT).toInt().coerceIn(0, Screen.HEIGHT - 1)
        return IntOffset(gx, gy)
    }

    companion object {
        private const val ASPECT = 4f / 3f
        private const val CRT_HEIGHT = 240
        private const val MAX_CANVAS = 1_000_000f

        private fun aspectFit(canvasW: Float, canvasH: Float): Rect =
            if (canvasW / canvasH > ASPECT) {
                val h = canvasH
                val w = h * ASPECT
                Rect(Offset((canvasW - w) / 2f, 0f), Size(w, h))
            } else {
                val w = canvasW
                val h = w / ASPECT
                Rect(Offset(0f, (canvasH - h) / 2f), Size(w, h))
            }
    }
}
