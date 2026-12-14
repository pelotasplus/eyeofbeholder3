package dev.pelotasplus.eob3.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    val state = rememberWindowState(width = 960.dp, height = 720.dp)
    Window(
        onCloseRequest = ::exitApplication,
        title = "Eye of the Beholder III",
        state = state,
    ) {
        App(
            onToggleFullscreen = {
                state.placement = if (state.placement == WindowPlacement.Fullscreen) {
                    WindowPlacement.Floating
                } else {
                    WindowPlacement.Fullscreen
                }
            },
        )
    }
}
