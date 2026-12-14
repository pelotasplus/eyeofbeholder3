package dev.pelotasplus.eob3.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

private val blankPointerIcon: PointerIcon by lazy {
    val img = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    val cursor = Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "blank")
    PointerIcon(cursor)
}

actual fun Modifier.hideOsCursor(): Modifier = pointerHoverIcon(blankPointerIcon)
