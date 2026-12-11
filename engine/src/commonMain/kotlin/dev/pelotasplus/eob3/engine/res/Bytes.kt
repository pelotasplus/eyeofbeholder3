package dev.pelotasplus.eob3.engine.res

/** Little-endian reads that fail with [ResFormatException] instead of running off the end. */
class Bytes(val data: ByteArray, private val what: String) {

    fun u8(at: Int): Int {
        need(at, 1)
        return data[at].toInt() and 0xFF
    }

    fun u16(at: Int): Int {
        need(at, 2)
        return (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
    }

    fun u32(at: Int): Long {
        need(at, 4)
        return u16(at).toLong() or (u16(at + 2).toLong() shl 16)
    }

    /** A u32 that is used as an offset or a size into this array, so it must fit in it. */
    fun offset(at: Int): Int {
        val value = u32(at)
        if (value > data.size) fail("offset $value at $at is past the end (${data.size})")
        return value.toInt()
    }

    /** A u32 naming a resource, so it must fit an Int. */
    fun id(at: Int): Int {
        val value = u32(at)
        if (value > Int.MAX_VALUE) fail("resource id $value at $at is out of range")
        return value.toInt()
    }

    fun slice(at: Int, length: Int): ByteArray {
        need(at, length)
        return data.copyOfRange(at, at + length)
    }

    /** A NUL-terminated string inside [length] bytes at [at]. */
    fun cString(at: Int, length: Int): String {
        val raw = slice(at, length)
        val end = raw.indexOf(0).let { if (it < 0) raw.size else it }
        return latin1(raw, end)
    }

    fun need(at: Int, length: Int) {
        if (at < 0 || length < 0 || at.toLong() + length > data.size) {
            fail("needs $length bytes at $at, has ${data.size}")
        }
    }

    fun fail(message: String): Nothing = throw ResFormatException("$what: $message")
}

/** Each byte is the character of the same number: the game's strings are 8-bit, not UTF-8. */
fun latin1(bytes: ByteArray, length: Int = bytes.size): String =
    CharArray(length) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()
