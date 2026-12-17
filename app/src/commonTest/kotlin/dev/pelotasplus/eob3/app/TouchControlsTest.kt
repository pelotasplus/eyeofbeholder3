package dev.pelotasplus.eob3.app

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test fun `touch labels are all nonempty`() {
        val labels = TouchKeyLayout.movementRows.flatten().map { it.label } + TouchKeyLayout.utilityRow.map { it.label }
        assertTrue(labels.all { it.isNotEmpty() })
    }

    @Test fun `touch layout has six movement buttons and two utility buttons with unique labels`() {
        val movement = TouchKeyLayout.movementRows.flatten()
        assertEquals(6, movement.size)
        assertEquals(2, TouchKeyLayout.utilityRow.size)
        val labels = movement.map { it.label } + TouchKeyLayout.utilityRow.map { it.label }
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test fun `touch buttons all map to distinct BIOS codes`() {
        val codes = TouchKeyLayout.movementRows.flatten().map { it.biosKey } +
            TouchKeyLayout.utilityRow.map { it.biosKey }
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test fun `movement rows have expected left-to-right order`() {
        assertEquals(listOf("TL", "^", "TR"), TouchKeyLayout.movementRows[0].map { it.label })
        assertEquals(listOf("<", "v", ">"), TouchKeyLayout.movementRows[1].map { it.label })
    }

    @Test fun `movement rows each contain three buttons`() {
        assertEquals(listOf(3, 3), TouchKeyLayout.movementRows.map { it.size })
    }

    @Test fun `touch utility buttons are ordered Camp then Escape`() {
        assertEquals(listOf("Camp", "Esc"), TouchKeyLayout.utilityRow.map { it.label })
    }

    @Test fun `touch utility layout matches Camp and Escape BIOS codes`() {
        val byLabel = TouchKeyLayout.utilityRow.associate { it.label to it.biosKey }
        assertEquals(biosKey(Key.C, 'c'), byLabel["Camp"])
        assertEquals(biosKey(Key.Escape, null), byLabel["Esc"])
    }
}
