package dev.pelotasplus.eob3.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

actual fun Bitmap8.toImageBitmap(palette: IntArray): ImageBitmap {
    val bgra = ByteArray(width * height * 4)
    val src = pixels
    var out = 0
    for (i in src.indices) {
        val argb = palette[src[i].toInt() and 0xFF]
        bgra[out++] = (argb and 0xFF).toByte()
        bgra[out++] = ((argb ushr 8) and 0xFF).toByte()
        bgra[out++] = ((argb ushr 16) and 0xFF).toByte()
        bgra[out++] = ((argb ushr 24) and 0xFF).toByte()
    }
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
    return Image.makeRaster(info, bgra, width * 4).toComposeImageBitmap()
}
