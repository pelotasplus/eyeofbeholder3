package dev.pelotasplus.eob3.app

import androidx.compose.ui.input.key.Key

fun biosKey(key: Key, char: Char?): Int? {
    namedKey(key)?.let { return it }
    if (char != null) {
        val code = char.code
        if (code in 0x20..0x7E) {
            val scan = scanCodeForAscii(char) ?: return null
            return (scan shl 8) or code
        }
        return null
    }
    return fallbackAsciiKey(key)
}

private fun namedKey(key: Key): Int? = when (key) {
    Key.Enter, Key.NumPadEnter -> 0x1C0D
    Key.Escape -> 0x011B
    Key.Backspace -> 0x0E08
    Key.Tab -> 0x0F09
    Key.Spacebar -> 0x3920
    Key.DirectionUp -> 0x4800
    Key.DirectionDown -> 0x5000
    Key.DirectionLeft -> 0x4B00
    Key.DirectionRight -> 0x4D00
    Key.MoveHome -> 0x4700
    Key.MoveEnd -> 0x4F00
    Key.PageUp -> 0x4900
    Key.PageDown -> 0x5100
    Key.F1 -> 0x3B00
    Key.F2 -> 0x3C00
    Key.F3 -> 0x3D00
    Key.F4 -> 0x3E00
    Key.F5 -> 0x3F00
    Key.F6 -> 0x4000
    Key.F7 -> 0x4100
    Key.F8 -> 0x4200
    Key.F9 -> 0x4300
    Key.F10 -> 0x4400
    else -> null
}

private fun scanCodeForAscii(c: Char): Int? = when (c.uppercaseChar()) {
    '1', '!' -> 0x02
    '2', '@' -> 0x03
    '3', '#' -> 0x04
    '4', '$' -> 0x05
    '5', '%' -> 0x06
    '6', '^' -> 0x07
    '7', '&' -> 0x08
    '8', '*' -> 0x09
    '9', '(' -> 0x0A
    '0', ')' -> 0x0B
    '-', '_' -> 0x0C
    '=', '+' -> 0x0D
    'Q' -> 0x10
    'W' -> 0x11
    'E' -> 0x12
    'R' -> 0x13
    'T' -> 0x14
    'Y' -> 0x15
    'U' -> 0x16
    'I' -> 0x17
    'O' -> 0x18
    'P' -> 0x19
    '[', '{' -> 0x1A
    ']', '}' -> 0x1B
    'A' -> 0x1E
    'S' -> 0x1F
    'D' -> 0x20
    'F' -> 0x21
    'G' -> 0x22
    'H' -> 0x23
    'J' -> 0x24
    'K' -> 0x25
    'L' -> 0x26
    ';', ':' -> 0x27
    '\'', '"' -> 0x28
    '`', '~' -> 0x29
    '\\', '|' -> 0x2B
    'Z' -> 0x2C
    'X' -> 0x2D
    'C' -> 0x2E
    'V' -> 0x2F
    'B' -> 0x30
    'N' -> 0x31
    'M' -> 0x32
    ',', '<' -> 0x33
    '.', '>' -> 0x34
    '/', '?' -> 0x35
    ' ' -> 0x39
    else -> null
}

private fun fallbackAsciiKey(key: Key): Int? {
    val ch = when (key) {
        Key.Zero -> '0'
        Key.One -> '1'
        Key.Two -> '2'
        Key.Three -> '3'
        Key.Four -> '4'
        Key.Five -> '5'
        Key.Six -> '6'
        Key.Seven -> '7'
        Key.Eight -> '8'
        Key.Nine -> '9'
        Key.A -> 'a'
        Key.B -> 'b'
        Key.C -> 'c'
        Key.D -> 'd'
        Key.E -> 'e'
        Key.F -> 'f'
        Key.G -> 'g'
        Key.H -> 'h'
        Key.I -> 'i'
        Key.J -> 'j'
        Key.K -> 'k'
        Key.L -> 'l'
        Key.M -> 'm'
        Key.N -> 'n'
        Key.O -> 'o'
        Key.P -> 'p'
        Key.Q -> 'q'
        Key.R -> 'r'
        Key.S -> 's'
        Key.T -> 't'
        Key.U -> 'u'
        Key.V -> 'v'
        Key.W -> 'w'
        Key.X -> 'x'
        Key.Y -> 'y'
        Key.Z -> 'z'
        else -> return null
    }
    val scan = scanCodeForAscii(ch) ?: return null
    return (scan shl 8) or ch.code
}
