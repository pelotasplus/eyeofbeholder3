package dev.pelotasplus.eob3.engine.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class XmiTest {
    @Test fun `parses FORM XDIR + CAT XMID with intervals, program change and timed note`() {
        // EVNT:
        // t=0: Program Change ch0 -> prog 5 (0xC0 0x05)
        // delay 127 + 3 = 130 ticks (0x7F, 0x03)
        // t=130: Note On ch0, note 60, vel 100, duration 200 (VLQ: 0x81, 0x48 = 128 + 72 = 200)
        // delay 10 (0x0A)
        // t=140: End of Track (0xFF 0x2F 0x00)
        val evnt = byteArrayOf(
            0xC0.toByte(), 0x05,
            0x7F, 0x03,
            0x90.toByte(), 60, 100, 0x81.toByte(), 0x48,
            0x0A,
            0xFF.toByte(), 0x2F, 0x00,
        )
        val xmiBytes = form("XDIR", chunk("INFO", byteArrayOf(1, 0))) +
            cat("XMID", form("XMID", chunk("EVNT", evnt)))

        val sequences = parseXmi(xmiBytes)
        assertEquals(1, sequences.size)
        val events = sequences[0].events
        // Program Change at 0, Note On at 130, Note Off at 330 (130 + 200)
        assertEquals(3, events.size)
        assertEquals(0, events[0].tick)
        assertEquals(0xC0, events[0].status)
        assertEquals(5, events[0].data1)

        assertEquals(130, events[1].tick)
        assertEquals(0x90, events[1].status)
        assertEquals(60, events[1].data1)
        assertEquals(100, events[1].data2)

        assertEquals(330, events[2].tick)
        assertEquals(0x80, events[2].status)
        assertEquals(60, events[2].data1)
        assertEquals(0, events[2].data2)
    }

    @Test fun `a LIST XMID chunk is walked like a FORM`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val xmi = chunk("LIST", "XMID".encodeToByteArray() + chunk("EVNT", evnt))
        val seqs = parseXmi(xmi)
        assertEquals(1, seqs.size)
        assertEquals(10, seqs[0].durationTicks)
    }

    @Test fun `a top-level CAT XDIR is walked`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val xmi = cat("XDIR", chunk("EVNT", evnt))
        assertEquals(listOf(10), parseXmi(xmi).map { it.durationTicks })
    }

    @Test fun `two EVNT chunks yield two sequences`() {
        val first = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val second = byteArrayOf(0x14, 0xFF.toByte(), 0x2F, 0)
        val xmi = form("XMID", chunk("EVNT", first), chunk("EVNT", second))
        assertEquals(listOf(10, 20), parseXmi(xmi).map { it.durationTicks })
    }

    @Test fun `an EVNT chunk with only end of track has no events`() {
        val seqs = parseXmi(form("XMID", chunk("EVNT", byteArrayOf(0xFF.toByte(), 0x2F, 0))))
        assertEquals(1, seqs.size)
        assertEquals(emptyList(), seqs[0].events)
        assertEquals(0, seqs[0].durationTicks)
    }

    @Test fun `an EVNT without end of track keeps the last event tick`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x01, 0x01, 0x7F, 0x05)
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        assertEquals(10, seq.durationTicks)
        assertEquals(listOf<Byte>(0x7F), seq.events.single().data!!.toList())
    }

    @Test fun `a FORM of another subtype is ignored`() {
        val evnt = chunk("EVNT", byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        assertEquals(emptyList(), parseXmi(form("ABCD", evnt)))
        assertEquals(1, parseXmi(form("XMID", evnt)).size)
    }

    @Test fun `a LIST of another subtype is ignored`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val list = chunk("LIST", "INFO".encodeToByteArray() + chunk("EVNT", evnt))
        assertEquals(emptyList(), parseXmi(list))
    }

    @Test fun `a FORM shorter than a subtype is skipped and parsing continues`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val xmi = chunk("FORM", ByteArray(0)) + chunk("FORM", "XMI".encodeToByteArray()) +
            form("XMID", chunk("EVNT", evnt))
        assertEquals(listOf(10), parseXmi(xmi).map { it.durationTicks })
    }

    @Test fun `empty XDIR and XMID forms have no sequences`() {
        assertEquals(emptyList(), parseXmi(form("XDIR")))
        assertEquals(emptyList(), parseXmi(form("XMID")))
    }

    @Test fun `trailing bytes after a form are ignored`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val xmi = form("XMID", chunk("EVNT", evnt)) + byteArrayOf(1, 2, 3)
        assertEquals(listOf(10), parseXmi(xmi).map { it.durationTicks })
        val junk = xmi + "JUNK".encodeToByteArray() + be32(Int.MAX_VALUE)
        assertEquals(listOf(10), parseXmi(junk).map { it.durationTicks })
    }

    @Test fun `a top-level EVNT chunk is parsed`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        assertEquals(listOf(10), parseXmi(chunk("EVNT", evnt)).map { it.durationTicks })
    }

    @Test fun `an odd-sized chunk skips its pad byte before the next chunk`() {
        val bytes = "INFO".encodeToByteArray() + be32(1) + byteArrayOf(7, 0) +
            chunk("EVNT", byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        val seq = parseXmi(bytes).single()
        assertEquals(emptyList(), seq.events)
    }

    @Test fun `unknown chunks are skipped and parsing continues`() {
        val evnt = byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)
        val xmi = form("XMID", chunk("INFO", byteArrayOf(1, 2, 3)), chunk("EVNT", evnt))
        assertEquals(listOf(10), parseXmi(xmi).map { it.durationTicks })
    }

    @Test fun `empty bytes produce no sequences`() {
        assertEquals(emptyList(), parseXmi(ByteArray(0)))
    }

    @Test fun `returns empty list for non-XMI bytes`() {
        assertEquals(emptyList(), parseXmi(byteArrayOf(1, 2, 3, 4)))
    }

    @Test fun `a truncated chunk header returns no sequences`() {
        assertEquals(emptyList(), parseXmi("FORM".encodeToByteArray() + byteArrayOf(1, 2, 3)))
    }

    @Test fun `truncated events are dropped without reading past the end`() {
        val cases = listOf(
            byteArrayOf(0xFF.toByte()),
            byteArrayOf(0xFF.toByte(), 0x01),
            byteArrayOf(0xFF.toByte(), 0x01, 0x81.toByte()),
            byteArrayOf(0xF0.toByte()),
            byteArrayOf(0xF0.toByte(), 0x81.toByte()),
            byteArrayOf(0xF7.toByte()),
            byteArrayOf(0x90.toByte(), 60),
            byteArrayOf(0x90.toByte(), 60, 100),
            byteArrayOf(0x90.toByte(), 60, 100, 0x81.toByte()),
            byteArrayOf(0xB0.toByte(), 7),
            byteArrayOf(0xC0.toByte()),
            byteArrayOf(0xF1.toByte()),
        )
        for (evnt in cases) {
            val seq = parseXmi(form("XMID", chunk("EVNT", evnt)))
            assertEquals(emptyList(), seq[0].events, evnt.joinToString(",") { (it.toInt() and 0xFF).toString(16) })
        }
    }

    @Test fun `a chunk with negative size is ignored`() {
        assertEquals(emptyList(), parseXmi("EVNT".encodeToByteArray() + be32(-1)))
    }

    @Test fun `a chunk with a huge size is ignored instead of looping`() {
        val bytes = "FORM".encodeToByteArray() + be32(Int.MAX_VALUE) + "XMID".encodeToByteArray()
        assertEquals(emptyList(), parseXmi(bytes))
    }

    @Test fun `an end of track meta stops parsing trailing events`() {
        val evnt = byteArrayOf(
            0xFF.toByte(), 0x2F, 0x00, 0x00, 0x90.toByte(), 60, 100, 0x00, 0xFF.toByte(), 0x2F, 0x00,
        )
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        assertEquals(emptyList(), seq.events)
        assertEquals(0, seq.durationTicks)
    }

    @Test fun `a multi-byte VLQ meta length reads its whole payload`() {
        val payload = ByteArray(128) { (it and 0x7F).toByte() }
        val evnt = byteArrayOf(0xFF.toByte(), 0x01, 0x81.toByte(), 0x00) + payload +
            byteArrayOf(0xFF.toByte(), 0x2F, 0x00)
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        val meta = seq.events.single()
        assertEquals(0x01, meta.metaType)
        assertEquals(128, meta.data!!.size)
        assertEquals(payload.toList(), meta.data!!.toList())
    }

    @Test fun `a sysex length larger than the remaining bytes is clamped`() {
        val evnt = byteArrayOf(
            0xF0.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F, 0x01, 0x02,
        )
        val sequences = parseXmi(form("XMID", chunk("EVNT", evnt)))
        assertEquals(1, sequences.size)
        assertEquals(0xF0, sequences[0].events[0].status)
        assertEquals(listOf<Byte>(1, 2), sequences[0].events[0].data!!.toList())
    }

    @Test fun `a meta event with zero length keeps an empty payload`() {
        val evnt = byteArrayOf(0xFF.toByte(), 0x01, 0x00, 0xFF.toByte(), 0x2F, 0x00)
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        val meta = seq.events.single()
        assertEquals(0x01, meta.metaType)
        assertEquals(0, meta.data!!.size)
    }

    @Test fun `a meta length larger than the remaining bytes is clamped`() {
        val evnt = byteArrayOf(0xFF.toByte(), 0x01, 0x05, 0x41, 0x42)
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        val meta = seq.events.single()
        assertEquals(0x01, meta.metaType)
        assertEquals(listOf<Byte>(0x41, 0x42), meta.data!!.toList())
    }

    @Test fun `a wrapping VLQ length saturates instead of parsing payload as events`() {
        val vlq = byteArrayOf(0x90.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x01)
        val sysex = byteArrayOf(0xF0.toByte()) + vlq + byteArrayOf(0x01, 0x02)
        val sysexSeq = parseXmi(form("XMID", chunk("EVNT", sysex)))
        assertEquals(1, sysexSeq.size)
        assertEquals(0xF0, sysexSeq[0].events[0].status)
        assertEquals(listOf<Byte>(1, 2), sysexSeq[0].events[0].data!!.toList())

        val meta = byteArrayOf(0xFF.toByte(), 0x01) + vlq + byteArrayOf(0x01, 0x02)
        val metaSeq = parseXmi(form("XMID", chunk("EVNT", meta)))
        assertEquals(1, metaSeq.size)
        assertEquals(0xFF, metaSeq[0].events[0].status)
        assertEquals(0x01, metaSeq[0].events[0].metaType)
        assertEquals(listOf<Byte>(1, 2), metaSeq[0].events[0].data!!.toList())

        val note = byteArrayOf(0x0A, 0x90.toByte(), 60, 100) + vlq + byteArrayOf(0xFF.toByte(), 0x2F, 0)
        val noteSeq = parseXmi(form("XMID", chunk("EVNT", note)))
        assertEquals(listOf(10, Int.MAX_VALUE), noteSeq[0].events.map { it.tick })
    }

    @Test fun `note on masks its note and velocity to seven bits`() {
        val evnt = byteArrayOf(0x90.toByte(), 0xE0.toByte(), 0xFF.toByte(), 0x00, 0xFF.toByte(), 0x2F, 0)
        val events = parseXmi(form("XMID", chunk("EVNT", evnt))).single().events
        assertEquals(listOf(0x90, 0x80), events.map { it.status })
        assertEquals(0x60, events[0].data1)
        assertEquals(0x7F, events[0].data2)
        assertEquals(0x60, events[1].data1)
    }

    @Test fun `parses 0x80 note off and 0xA0 poly pressure with two data bytes`() {
        val evnt = byteArrayOf(
            0x80.toByte(), 0x3C, 0x40,
            0xA0.toByte(), 0x3D, 0x41,
            0xFF.toByte(), 0x2F, 0x00,
        )
        val events = parseXmi(form("XMID", chunk("EVNT", evnt))).single().events
        assertEquals(listOf(0x80, 0xA0), events.map { it.status })
        assertEquals(listOf(0x3C, 0x3D), events.map { it.data1 })
        assertEquals(listOf(0x40, 0x41), events.map { it.data2 })
    }

    @Test fun `a note on keeps its channel in the inserted note off`() {
        val evnt = byteArrayOf(0x93.toByte(), 60, 100, 0x0A, 0xFF.toByte(), 0x2F, 0x00)
        val events = parseXmi(form("XMID", chunk("EVNT", evnt))).single().events
        assertEquals(2, events.size)
        assertEquals(0x93, events[0].status)
        assertEquals(0x83, events[1].status)
        assertEquals(60, events[1].data1)
        assertEquals(10, events[1].tick)
    }

    @Test fun `note events are sorted by tick around their note off`() {
        val evnt = byteArrayOf(
            0x90.toByte(), 60, 100, 0x81.toByte(), 0x48.toByte(),
            0x0A, 0xC0.toByte(), 5,
            0xFF.toByte(), 0x2F, 0,
        )
        val events = parseXmi(form("XMID", chunk("EVNT", evnt))).single().events
        assertEquals(listOf(0, 10, 200), events.map { it.tick })
        assertEquals(listOf(0x90, 0xC0, 0x80), events.map { it.status })
    }

    @Test fun `parses an F7 sysex event payload at its tick`() {
        val evnt = byteArrayOf(0x05, 0xF7.toByte(), 0x02, 0x7E, 0xF7.toByte(), 0xFF.toByte(), 0x2F, 0x00)
        val seq = parseXmi(form("XMID", chunk("EVNT", evnt))).single()
        val event = seq.events.single()
        assertEquals(0xF7, event.status)
        assertEquals(5, event.tick)
        assertEquals(listOf<Byte>(0x7E, 0xF7.toByte()), event.data!!.toList())
        assertEquals(5, seq.durationTicks)
    }

    @Test fun `parses control change, pitch bend, channel pressure, sysex and multiple sequences`() {
        val evnt1 = byteArrayOf(
            0xB1.toByte(), 0x07, 0x64, // CC7 vol=100 ch1
            0xD1.toByte(), 0x40,       // channel pressure
            0xE1.toByte(), 0x00, 0x40, // pitch bend center
            0xF0.toByte(), 0x02, 0x7E, 0xF7.toByte(), // SysEx 2 bytes
            0xFF.toByte(), 0x2F, 0x00,
        )
        val evnt2 = byteArrayOf(
            0x92.toByte(), 64, 90, 12,
            0xFF.toByte(), 0x2F, 0x00,
        )
        val xmiBytes = cat(
            "XMID",
            form("XMID", chunk("EVNT", evnt1)),
            form("XMID", chunk("EVNT", evnt2)),
        )
        val seqs = parseXmi(xmiBytes)
        assertEquals(2, seqs.size)
        assertEquals(listOf(0xB1, 0xD1, 0xE1, 0xF0), seqs[0].events.map { it.status })
        assertEquals(2, seqs[0].events[3].data!!.size)
        assertEquals(2, seqs[1].events.size)
        assertEquals(12, seqs[1].durationTicks)
    }
}
