package dev.pelotasplus.eob3.engine.audio

data class MidiEvent(
    val tick: Int,
    val status: Int,
    val data1: Int = 0,
    val data2: Int = 0,
    val metaType: Int = -1,
    val data: ByteArray? = null,
) {
    val isMeta: Boolean get() = status == 0xFF
    val isSysEx: Boolean get() = status == 0xF0 || status == 0xF7
}

data class XmiSequence(
    val events: List<MidiEvent>,
    val durationTicks: Int,
)

fun parseXmi(bytes: ByteArray): List<XmiSequence> {
    val sequences = mutableListOf<XmiSequence>()
    walkChunks(bytes, 0, bytes.size, sequences)
    return sequences
}

private fun walkChunks(bytes: ByteArray, start: Int, end: Int, out: MutableList<XmiSequence>) {
    var pos = start
    while (pos + 8 <= end) {
        val tag = fourCc(bytes, pos)
        val size = be32(bytes, pos + 4)
        val bodyStart = pos + 8
        if (size < 0 || bodyStart.toLong() + size > end) break
        val bodyEnd = bodyStart + size
        when (tag) {
            "FORM", "CAT ", "LIST" -> {
                if (size >= 4) {
                    val subType = fourCc(bytes, bodyStart)
                    if (subType == "XMID" || subType == "XDIR") {
                        walkChunks(bytes, bodyStart + 4, bodyEnd, out)
                    }
                }
            }
            "EVNT" -> {
                out += parseEvnt(bytes, bodyStart, bodyEnd)
            }
        }
        pos = bodyEnd + (size and 1)
    }
}

private fun parseEvnt(bytes: ByteArray, start: Int, end: Int): XmiSequence {
    val events = mutableListOf<MidiEvent>()
    var pos = start
    var tick = 0
    var maxTick = 0

    while (pos < end) {
        val b = bytes[pos].toInt() and 0xFF
        if (b < 0x80) {
            tick += b
            pos++
            continue
        }
        pos++
        if (b == 0xFF) {
            if (pos >= end) break
            val metaType = bytes[pos++].toInt() and 0xFF
            if (pos >= end) break
            val (len, nextPos) = readVlq(bytes, pos, end) ?: break
            pos = nextPos
            val payloadEnd = clampEnd(pos, len, end)
            if (metaType == 0x2F) {
                if (tick > maxTick) maxTick = tick
                break
            }
            events += MidiEvent(
                tick = tick,
                status = 0xFF,
                metaType = metaType,
                data = bytes.copyOfRange(pos, payloadEnd),
            )
            pos = payloadEnd
            if (tick > maxTick) maxTick = tick
        } else if (b == 0xF0 || b == 0xF7) {
            if (pos >= end) break
            val (len, nextPos) = readVlq(bytes, pos, end) ?: break
            pos = nextPos
            val payloadEnd = clampEnd(pos, len, end)
            events += MidiEvent(
                tick = tick,
                status = b,
                data = bytes.copyOfRange(pos, payloadEnd),
            )
            pos = payloadEnd
            if (tick > maxTick) maxTick = tick
        } else {
            val high = b and 0xF0
            when (high) {
                0x80, 0xA0, 0xB0, 0xE0 -> {
                    if (pos + 2 > end) break
                    val d1 = bytes[pos++].toInt() and 0x7F
                    val d2 = bytes[pos++].toInt() and 0x7F
                    events += MidiEvent(tick = tick, status = b, data1 = d1, data2 = d2)
                    if (tick > maxTick) maxTick = tick
                }
                0xC0, 0xD0 -> {
                    if (pos + 1 > end) break
                    val d1 = bytes[pos++].toInt() and 0x7F
                    events += MidiEvent(tick = tick, status = b, data1 = d1)
                    if (tick > maxTick) maxTick = tick
                }
                0x90 -> {
                    if (pos + 2 > end) break
                    val note = bytes[pos++].toInt() and 0x7F
                    val vel = bytes[pos++].toInt() and 0x7F
                    if (pos >= end) break
                    val (dur, nextPos) = readVlq(bytes, pos, end) ?: break
                    pos = nextPos
                    events += MidiEvent(tick = tick, status = b, data1 = note, data2 = vel)
                    val offTick = if (dur > Int.MAX_VALUE - tick) Int.MAX_VALUE else tick + dur
                    events += MidiEvent(tick = offTick, status = 0x80 or (b and 0x0F), data1 = note, data2 = 0)
                    if (offTick > maxTick) maxTick = offTick
                }
                else -> break
            }
        }
    }

    // Stable sort by tick so Note Offs inserted ahead of later events land in chronological order.
    events.sortBy { it.tick }
    return XmiSequence(events = events, durationTicks = maxTick)
}

private fun clampEnd(start: Int, len: Int, end: Int): Int =
    if (len < 0 || start.toLong() + len > end) end else start + len

private fun readVlq(bytes: ByteArray, start: Int, end: Int): Pair<Int, Int>? {
    var pos = start
    var value = 0L
    while (pos < end) {
        val b = bytes[pos++].toInt() and 0xFF
        if (value <= Int.MAX_VALUE) value = (value shl 7) or (b and 0x7F).toLong()
        if ((b and 0x80) == 0) return value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() to pos
    }
    return null
}

private fun fourCc(bytes: ByteArray, offset: Int): String =
    charArrayOf(
        (bytes[offset].toInt() and 0xFF).toChar(),
        (bytes[offset + 1].toInt() and 0xFF).toChar(),
        (bytes[offset + 2].toInt() and 0xFF).toChar(),
        (bytes[offset + 3].toInt() and 0xFF).toChar(),
    ).concatToString()

private fun be32(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
