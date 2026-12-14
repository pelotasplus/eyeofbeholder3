package dev.pelotasplus.eob3.app

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals

class TouchControlsTest {
    @Test fun `touch movement layout matches BIOS movement scan codes`() {
        val byLabel = TouchKeyLayout.movementRows.flatten().associate { it.label to it.biosKey }
        assertEquals(biosKey(Key.MoveHome, null), byLabel["TL"])
        assertEquals(biosKey(Key.DirectionUp, null), byLabel["^"])
        assertEquals(biosKey(Key.PageUp, null), byLabel["TR"])
        assertEquals(biosKey(Key.DirectionLeft, null), byLabel["<"])
        assertEquals(biosKey(Key.DirectionDown, null), byLabel["v"])
        assertEquals(biosKey(Key.DirectionRight, null), byLabel[">"])
    }

    @Test fun `touch utility layout matches Camp and Escape BIOS codes`() {
        val byLabel = TouchKeyLayout.utilityRow.associate { it.label to it.biosKey }
        assertEquals(biosKey(Key.C, 'c'), byLabel["Camp"])
        assertEquals(biosKey(Key.Escape, null), byLabel["Esc"])
    }
}
