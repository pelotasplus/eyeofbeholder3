package dev.pelotasplus.eob3.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import dev.pelotasplus.eob3.engine.gfx.Bitmap8

expect fun Bitmap8.toImageBitmap(palette: IntArray): ImageBitmap

expect fun Modifier.hideOsCursor(): Modifier
