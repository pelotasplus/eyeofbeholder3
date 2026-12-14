package dev.pelotasplus.eob3.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.singleWindowApplication

fun main() = singleWindowApplication(
    title = "Eye of the Beholder III",
    state = WindowState(width = 960.dp, height = 720.dp),
) {
    App()
}
