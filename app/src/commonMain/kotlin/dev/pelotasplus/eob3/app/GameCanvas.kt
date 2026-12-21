package dev.pelotasplus.eob3.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.pelotasplus.eob3.engine.host.Session
import kotlin.math.roundToInt

@Composable
fun GameCanvas(
    image: ImageBitmap,
    session: Session,
    modifier: Modifier = Modifier,
    integerScale: Boolean = false,
    takeFocus: Boolean = true,
    onToggleMute: () -> Unit = {},
    onToggleFullscreen: () -> Unit = {},
) {
    val focusRequester = remember { FocusRequester() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val viewport = remember(canvasSize, integerScale) {
        Viewport(canvasSize.width.toFloat(), canvasSize.height.toFloat(), integerScale)
    }

    LaunchedEffect(takeFocus) {
        if (takeFocus) focusRequester.requestFocus()
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .hideOsCursor()
            .focusRequester(focusRequester)
            .onFocusChanged { if (!it.isFocused) session.button(left = false, right = false) }
            .focusable()
            .onSizeChanged { canvasSize = it }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (event.key == Key.F11) {
                    onToggleFullscreen()
                    return@onKeyEvent true
                }
                if (event.key == Key.F12) {
                    onToggleMute()
                    return@onKeyEvent true
                }
                val ch = event.utf16CodePoint.takeIf { it > 0 }?.toChar()
                val code = biosKey(event.key, ch) ?: return@onKeyEvent false
                session.key(code)
                true
            }
            .pointerInput(session, viewport) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Exit -> {
                                session.button(left = false, right = false)
                            }
                            PointerEventType.Press, PointerEventType.Release, PointerEventType.Move -> {
                                if (event.type == PointerEventType.Press) {
                                    focusRequester.requestFocus()
                                }
                                val change = event.changes.firstOrNull()
                                if (change != null) {
                                    val pt = viewport.toGame(change.position.x, change.position.y)
                                    session.move(pt.x, pt.y)
                                }
                                session.button(
                                    left = event.buttons.isPrimaryPressed,
                                    right = event.buttons.isSecondaryPressed,
                                )
                            }
                            else -> Unit
                        }
                    }
                }
            },
    ) {
        val dst = viewport.rect
        if (dst.width > 0f && dst.height > 0f) {
            drawImage(
                image = image,
                dstOffset = IntOffset(dst.left.roundToInt(), dst.top.roundToInt()),
                dstSize = IntSize(dst.width.roundToInt(), dst.height.roundToInt()),
                filterQuality = FilterQuality.None,
            )
        }
    }
}
