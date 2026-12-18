package dev.pelotasplus.eob3.app

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeysTest {
    @Test fun `Down is 0x5000 and lower-case a is 0x1E61`() {
        assertEquals(0x5000, biosKey(Key.DirectionDown, null))
        assertEquals(0x5000, biosKey(Key.DirectionDown, 'x'))
        assertEquals(0x1E61, biosKey(Key.A, 'a'))
    }

    @Test fun `a shifted letter key keeps its uppercase character`() {
        assertEquals(0x1E41, biosKey(Key.A, 'A'))
        assertEquals(0x2C5A, biosKey(Key.Z, 'Z'))
        assertEquals(0x1E41, biosKey(Key.Unknown, 'A'))
    }

    @Test fun `letters and digits without a character fall back to lowercase ASCII`() {
        assertEquals(0x1E61, biosKey(Key.A, null))
        assertEquals(0x2C7A, biosKey(Key.Z, null))
        assertEquals(0x0B30, biosKey(Key.Zero, null))
        assertEquals(0x0A39, biosKey(Key.Nine, null))
    }

    @Test fun `every letter falls back to its lowercase ASCII BIOS code`() {
        val expected = mapOf(
            Key.A to 0x1E61, Key.B to 0x3062, Key.C to 0x2E63, Key.D to 0x2064, Key.E to 0x1265,
            Key.F to 0x2166, Key.G to 0x2267, Key.H to 0x2368, Key.I to 0x1769, Key.J to 0x246A,
            Key.K to 0x256B, Key.L to 0x266C, Key.M to 0x326D, Key.N to 0x316E, Key.O to 0x186F,
            Key.P to 0x1970, Key.Q to 0x1071, Key.R to 0x1372, Key.S to 0x1F73, Key.T to 0x1474,
            Key.U to 0x1675, Key.V to 0x2F76, Key.W to 0x1177, Key.X to 0x2D78, Key.Y to 0x1579,
            Key.Z to 0x2C7A,
        )
        assertEquals(26, expected.size)
        for ((key, code) in expected) assertEquals(code, biosKey(key, null), key.toString())
    }

    @Test fun `every digit falls back to its ASCII BIOS code`() {
        val expected = mapOf(
            Key.Zero to 0x0B30, Key.One to 0x0231, Key.Two to 0x0332, Key.Three to 0x0433,
            Key.Four to 0x0534, Key.Five to 0x0635, Key.Six to 0x0736, Key.Seven to 0x0837,
            Key.Eight to 0x0938, Key.Nine to 0x0A39,
        )
        assertEquals(10, expected.size)
        for ((key, code) in expected) assertEquals(code, biosKey(key, null), key.toString())
    }

    @Test fun `Enter is 0x1C0D whatever character comes with it`() {
        assertEquals(0x1C0D, biosKey(Key.Enter, '\n'))
        assertEquals(0x1C0D, biosKey(Key.Enter, '\r'))
        assertEquals(0x1C0D, biosKey(Key.Enter, null))
        assertEquals(0x1C0D, biosKey(Key.NumPadEnter, '\n'))
        assertEquals(0x1C0D, biosKey(Key.NumPadEnter, null))
        assertEquals(0x1C0D, biosKey(Key.Enter, 'x'))
    }

    @Test fun `space maps to its BIOS code when no character arrives`() {
        assertEquals(0x3920, biosKey(Key.Spacebar, null))
    }

    @Test fun `Spacebar ignores whatever character comes with it`() {
        assertEquals(0x3920, biosKey(Key.Spacebar, 'x'))
    }

    @Test fun `Backspace maps to its BIOS code without a character`() {
        assertEquals(0x0E08, biosKey(Key.Backspace, null))
    }

    @Test fun `Backspace ignores whatever character comes with it`() {
        assertEquals(0x0E08, biosKey(Key.Backspace, 'x'))
    }

    @Test fun `Tab maps to its BIOS code without a character`() {
        assertEquals(0x0F09, biosKey(Key.Tab, null))
        assertEquals(0x0F09, biosKey(Key.Tab, 'x'))
    }

    @Test fun `punctuation, space and editing keys map to BIOS scan codes`() {
        assertEquals(0x0C2D, biosKey(Key.Minus, '-'))
        assertEquals(0x0C5F, biosKey(Key.Minus, '_'))
        assertEquals(0x342E, biosKey(Key.Period, '.'))
        assertEquals(0x3920, biosKey(Key.Spacebar, ' '))
        assertEquals(0x0E08, biosKey(Key.Backspace, '\b'))
        assertEquals(0x0F09, biosKey(Key.Tab, '\t'))
    }

    @Test fun `letters and punctuation use PC scan codes`() {
        val expected = mapOf(
            'q' to 0x10, 'z' to 0x2C, 'A' to 0x1E, '1' to 0x02, '#' to 0x04, '0' to 0x0B,
            '>' to 0x34,
            '[' to 0x1A, ']' to 0x1B, ';' to 0x27, '\'' to 0x28,
            ' ' to 0x39, '`' to 0x29, '~' to 0x29, '\\' to 0x2B, ',' to 0x33, '/' to 0x35,
        )
        for ((c, scan) in expected) {
            assertEquals((scan shl 8) or c.code, biosKey(Key.Unknown, c), c.toString())
        }
    }

    @Test fun `every punctuation symbol maps to its PC scan code`() {
        val expected = mapOf(
            '!' to 0x02, '@' to 0x03, '#' to 0x04, '$' to 0x05, '%' to 0x06, '^' to 0x07,
            '&' to 0x08, '*' to 0x09, '(' to 0x0A, ')' to 0x0B, '-' to 0x0C, '_' to 0x0C,
            '=' to 0x0D, '+' to 0x0D, '[' to 0x1A, '{' to 0x1A, ']' to 0x1B, '}' to 0x1B,
            ';' to 0x27, ':' to 0x27, '\'' to 0x28, '"' to 0x28, '`' to 0x29, '~' to 0x29,
            '\\' to 0x2B, '|' to 0x2B, ',' to 0x33, '<' to 0x33, '.' to 0x34, '>' to 0x34,
            '/' to 0x35, '?' to 0x35, ' ' to 0x39,
        )
        for ((c, scan) in expected) {
            assertEquals((scan shl 8) or c.code, biosKey(Key.Unknown, c), c.toString())
        }
    }

    @Test fun `F1 to F10 map to consecutive BIOS scan codes`() {
        val keys = listOf(
            Key.F1, Key.F2, Key.F3, Key.F4, Key.F5,
            Key.F6, Key.F7, Key.F8, Key.F9, Key.F10,
        )
        for ((i, key) in keys.withIndex()) {
            assertEquals(0x3B00 + (i shl 8), biosKey(key, null))
        }
    }

    @Test fun `F1 to F10 ignore a character argument`() {
        val keys = listOf(
            Key.F1, Key.F2, Key.F3, Key.F4, Key.F5,
            Key.F6, Key.F7, Key.F8, Key.F9, Key.F10,
        )
        for ((i, key) in keys.withIndex()) {
            assertEquals(0x3B00 + (i shl 8), biosKey(key, 'x'))
        }
    }

    @Test fun `home, end and page keys ignore a character argument`() {
        assertEquals(0x4700, biosKey(Key.MoveHome, 'x'))
        assertEquals(0x4F00, biosKey(Key.MoveEnd, 'x'))
        assertEquals(0x4900, biosKey(Key.PageUp, 'x'))
        assertEquals(0x5100, biosKey(Key.PageDown, 'x'))
    }

    @Test fun `printable ASCII ends at tilde and DEL is not mapped`() {
        assertEquals(0x297E, biosKey(Key.Unknown, '~'))
        assertEquals(0x3920, biosKey(Key.Unknown, ' '))
        assertNull(biosKey(Key.Unknown, '\u007F'))
    }

    @Test fun `Escape maps to its BIOS code`() {
        assertEquals(0x011B, biosKey(Key.Escape, null))
        assertEquals(0x011B, biosKey(Key.Escape, 'x'))
    }

    @Test fun `named keys win over control characters`() {
        assertEquals(0x1C0D, biosKey(Key.Enter, '\u0001'))
        assertEquals(0x3920, biosKey(Key.Spacebar, '\t'))
        assertEquals(0x011B, biosKey(Key.Escape, '\u0000'))
    }

    @Test fun `a key with no BIOS code is null`() {
        assertNull(biosKey(Key.F11, null))
        assertNull(biosKey(Key.F12, null))
        assertNull(biosKey(Key.Unknown, 'é'))
        assertNull(biosKey(Key.Unknown, null))
        assertNull(biosKey(Key.ShiftLeft, null))
    }

    @Test fun `control characters and punctuation without a character are not mapped`() {
        assertNull(biosKey(Key.A, '\u0001'))
        assertNull(biosKey(Key.Unknown, '\u0000'))
        assertNull(biosKey(Key.Minus, null))
    }

    @Test fun `dungeon movement and function keys map to BIOS scan codes`() {
        assertEquals(0x4800, biosKey(Key.DirectionUp, null))
        assertEquals(0x4800, biosKey(Key.DirectionUp, 'x'))
        assertEquals(0x4B00, biosKey(Key.DirectionLeft, null))
        assertEquals(0x4B00, biosKey(Key.DirectionLeft, 'x'))
        assertEquals(0x4D00, biosKey(Key.DirectionRight, null))
        assertEquals(0x4D00, biosKey(Key.DirectionRight, 'x'))
        assertEquals(0x4700, biosKey(Key.MoveHome, null))
        assertEquals(0x4F00, biosKey(Key.MoveEnd, null))
        assertEquals(0x4900, biosKey(Key.PageUp, null))
        assertEquals(0x5100, biosKey(Key.PageDown, null))
        assertEquals(0x3B00, biosKey(Key.F1, null))
        assertEquals(0x4400, biosKey(Key.F10, null))
    }
}
