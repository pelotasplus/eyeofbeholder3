package dev.pelotasplus.eob3.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.pelotasplus.eob3.engine.gfx.Bitmap8

actual fun Bitmap8.toImageBitmap(palette: IntArray): ImageBitmap {
    val src = pixels
    val argb = IntArray(src.size) { palette[src[it].toInt() and 0xFF] }
    return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}
