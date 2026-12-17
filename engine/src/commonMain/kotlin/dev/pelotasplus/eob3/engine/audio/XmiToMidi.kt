package dev.pelotasplus.eob3.engine.audio

fun xmiToSmf(xmiBytes: ByteArray, sequenceIndex: Int = 0): ByteArray? {
    val seqs = parseXmi(xmiBytes)
    val seq = seqs.getOrNull(sequenceIndex) ?: return null
    return seq.toSmf()
}

fun XmiSequence.toSmf(): ByteArray {
    val track = ByteSink()
    // 500,000 us/quarter note (120 BPM) at 60 ticks/quarter note = 120 ticks/second.
    track.vlq(0)
    track.u8(0xFF)
    track.u8(0x51)
    track.u8(0x03)
    track.u8(0x07)
    track.u8(0xA1)
    track.u8(0x20)

    var lastTick = 0
    for (ev in events) {
        if (ev.isMeta && ev.metaType == 0x51) continue
        val delta = maxOf(0, ev.tick - lastTick)
        lastTick = maxOf(lastTick, ev.tick)
        track.vlq(delta)
        when {
            ev.isMeta -> {
                val payload = ev.data ?: ByteArray(0)
                track.u8(0xFF)
                track.u8(ev.metaType and 0xFF)
                track.vlq(payload.size)
                track.bytes(payload)
            }
            ev.isSysEx -> {
                val payload = ev.data ?: ByteArray(0)
                track.u8(ev.status)
                track.vlq(payload.size)
                track.bytes(payload)
            }
            else -> {
                val high = ev.status and 0xF0
                track.u8(ev.status)
                track.u8(ev.data1 and 0x7F)
                if (high != 0xC0 && high != 0xD0) {
                    track.u8(ev.data2 and 0x7F)
                }
            }
        }
    }

    // End of track
    track.vlq(maxOf(0, durationTicks - lastTick))
    track.u8(0xFF)
    track.u8(0x2F)
    track.u8(0x00)

    val trackBytes = track.toByteArray()
    val out = ByteSink(14 + 8 + trackBytes.size)
    out.ascii("MThd")
    out.be32(6)
    out.be16(0)
    out.be16(1)
    out.be16(60)
    out.ascii("MTrk")
    out.be32(trackBytes.size)
    out.bytes(trackBytes)
    return out.toByteArray()
}

private class ByteSink(initialCapacity: Int = 256) {
    private var buf = ByteArray(initialCapacity)
    private var size = 0

    private fun grow(extra: Int) {
        val needed = size + extra
        if (needed <= buf.size) return
        var cap = buf.size
        while (cap < needed) cap *= 2
        buf = buf.copyOf(cap)
    }

    fun u8(v: Int) {
        grow(1)
        buf[size++] = v.toByte()
    }

    fun be16(v: Int) {
        grow(2)
        buf[size++] = (v ushr 8).toByte()
        buf[size++] = v.toByte()
    }

    fun be32(v: Int) {
        grow(4)
        buf[size++] = (v ushr 24).toByte()
        buf[size++] = (v ushr 16).toByte()
        buf[size++] = (v ushr 8).toByte()
        buf[size++] = v.toByte()
    }

    fun ascii(s: String) {
        grow(s.length)
        for (c in s) buf[size++] = c.code.toByte()
    }

    fun bytes(src: ByteArray) {
        if (src.isEmpty()) return
        grow(src.size)
        src.copyInto(buf, size)
        size += src.size
    }

    fun vlq(value: Int) {
        var v = maxOf(0, value)
        var n = 1
        var tmp = v ushr 7
        while (tmp != 0) {
            n++
            tmp = tmp ushr 7
        }
        grow(n)
        for (i in n - 1 downTo 0) {
            var b = (v ushr (i * 7)) and 0x7F
            if (i != 0) b = b or 0x80
            buf[size++] = b.toByte()
        }
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}
