package dev.pelotasplus.eob3.app

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeysTest {
    @Test fun `Down is 0x5000 and lower-case a is 0x1E61`() {
        assertEquals(0x5000, biosKey(Key.DirectionDown, null))
        assertEquals(0x1E61, biosKey(Key.A, 'a'))
    }

    @Test fun `Enter is 0x1C0D whatever character comes with it`() {
        assertEquals(0x1C0D, biosKey(Key.Enter, '\n'))
        assertEquals(0x1C0D, biosKey(Key.Enter, '\r'))
        assertEquals(0x1C0D, biosKey(Key.Enter, null))
        assertEquals(0x1C0D, biosKey(Key.NumPadEnter, '\n'))
    }

    @Test fun `a key with no BIOS code is null`() {
        assertNull(biosKey(Key.F12, null))
        assertNull(biosKey(Key.Unknown, 'é'))
        assertNull(biosKey(Key.ShiftLeft, null))
    }
}
