package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.gfx.Bitmap8
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

fun encodePng(frame: Bitmap8, palette: IntArray): ByteArray {
    require(palette.size >= 256) { "palette has ${palette.size} entries, needs 256" }
    val img = BufferedImage(frame.width, frame.height, BufferedImage.TYPE_INT_RGB)
    val src = frame.pixels
    val rgb = IntArray(src.size) { palette[src[it].toInt() and 0xFF] and 0xFFFFFF }
    img.setRGB(0, 0, frame.width, frame.height, rgb, 0, frame.width)
    val out = ByteArrayOutputStream()
    ImageIO.write(img, "png", out)
    return out.toByteArray()
}
