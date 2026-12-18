package dev.pelotasplus.eob3.engine.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val TRACK_START = 29

class XmiToMidiTest {
    @Test fun `converts XmiSequence to valid SMF Type 0 header and track`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 0, status = 0xC0, data1 = 5),
                MidiEvent(tick = 120, status = 0x90, data1 = 60, data2 = 100),
                MidiEvent(tick = 240, status = 0x80, data1 = 60, data2 = 0),
            ),
            durationTicks = 240,
        )
        val smf = seq.toSmf()

        // MThd header: "MThd", len=6, format=0, ntrks=1, division=60
        assertContentEquals(
            byteArrayOf(
                'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
                0, 0, 0, 6,
                0, 0,
                0, 1,
                0, 60,
            ),
            smf.copyOfRange(0, 14),
        )
        // MTrk tag at offset 14
        assertEquals("MTrk", smf.copyOfRange(14, 18).decodeToString())
        val trackLen = ((smf[18].toInt() and 0xFF) shl 24) or
            ((smf[19].toInt() and 0xFF) shl 16) or
            ((smf[20].toInt() and 0xFF) shl 8) or
            (smf[21].toInt() and 0xFF)
        assertEquals(smf.size - 22, trackLen)
        // Ends with delta 0 + FF 2F 00
        assertContentEquals(
            byteArrayOf(0x00, 0xFF.toByte(), 0x2F, 0x00),
            smf.copyOfRange(smf.size - 4, smf.size),
        )
    }

    @Test fun `xmiToSmf returns null for invalid bytes`() {
        assertNull(xmiToSmf(byteArrayOf(1, 2, 3)))
        assertNull(xmiToSmf(ByteArray(0)))
    }

    @Test fun `xmiToSmf returns null for an XMI with no EVNT chunk`() {
        assertNull(xmiToSmf(form("XMID", chunk("INFO", byteArrayOf(1, 2)))))
    }

    @Test fun `xmiToSmf returns null for a sequence index past the first`() {
        val xmi = form("XMID", chunk("EVNT", byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0)))
        assertNull(xmiToSmf(xmi, 1))
        assertNull(xmiToSmf(xmi, -1))
        assertEquals(1, parseXmi(xmi).size)
        val smf = xmiToSmf(xmi, 0)
        assertNotNull(smf)
        assertEquals("MThd", smf.copyOfRange(0, 4).decodeToString())
    }

    @Test fun `xmiToSmf converts the selected sequence among several`() {
        val first = chunk("EVNT", byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0))
        val second = chunk("EVNT", byteArrayOf(0x14, 0xFF.toByte(), 0x2F, 0))
        val xmi = form("XMID", first, second)
        val smf0 = xmiToSmf(xmi, 0)!!
        val smf1 = xmiToSmf(xmi, 1)!!
        assertContentEquals(byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0x00), smf0.copyOfRange(smf0.size - 4, smf0.size))
        assertContentEquals(byteArrayOf(0x14, 0xFF.toByte(), 0x2F, 0x00), smf1.copyOfRange(smf1.size - 4, smf1.size))
    }

    @Test fun `xmiToSmf defaults to the first sequence`() {
        val first = chunk("EVNT", byteArrayOf(0x0A, 0xFF.toByte(), 0x2F, 0))
        val second = chunk("EVNT", byteArrayOf(0x14, 0xFF.toByte(), 0x2F, 0))
        val xmi = form("XMID", first, second)
        assertContentEquals(xmiToSmf(xmi, 0)!!, xmiToSmf(xmi)!!)
        assertFalse(xmiToSmf(xmi, 0)!!.contentEquals(xmiToSmf(xmi, 1)!!))
    }

    @Test fun `toSmf of an empty sequence emits tempo then end of track`() {
        val smf = XmiSequence(emptyList(), 0).toSmf()
        assertEquals(33, smf.size)
        assertContentEquals(
            byteArrayOf(
                0x00, 0xFF.toByte(), 0x51, 0x03, 0x07, 0xA1.toByte(), 0x20,
                0x00, 0xFF.toByte(), 0x2F, 0x00,
            ),
            smf.copyOfRange(22, 33),
        )
    }

    @Test fun `toSmf encodes an F7 sysex event`() {
        val seq = XmiSequence(listOf(MidiEvent(tick = 0, status = 0xF7, data = byteArrayOf(1))), 1)
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xF7.toByte(), 0x01, 0x01, 0x01, 0xFF.toByte(), 0x2F, 0),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf keeps events at the same tick in input order`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 0, status = 0xC0, data1 = 5),
                MidiEvent(tick = 0, status = 0x90, data1 = 60, data2 = 100),
                MidiEvent(tick = 0, status = 0x80, data1 = 60, data2 = 0),
            ),
            durationTicks = 0,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(
                0, 0xC0.toByte(), 5,
                0, 0x90.toByte(), 60, 100,
                0, 0x80.toByte(), 60, 0,
                0, 0xFF.toByte(), 0x2F, 0,
            ),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf encodes program change one data byte`() {
        val seq = XmiSequence(listOf(MidiEvent(tick = 0, status = 0xC0, data1 = 5)), 1)
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xC0.toByte(), 5, 1, 0xFF.toByte(), 0x2F, 0),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf encodes one-data-byte channel pressure`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xD0, data1 = 0x40)),
            durationTicks = 1,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xD0.toByte(), 0x40, 1, 0xFF.toByte(), 0x2F, 0),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf encodes note status and both data bytes`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0x90, data1 = 60, data2 = 100)),
            durationTicks = 10,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0x90.toByte(), 60, 100),
            smf.copyOfRange(TRACK_START, 33),
        )
    }

    @Test fun `toSmf preserves trailing silence until durationTicks`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xC0, data1 = 5)),
            durationTicks = 480,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0x83.toByte(), 0x60, 0xFF.toByte(), 0x2F, 0x00),
            smf.copyOfRange(smf.size - 5, smf.size),
        )
    }

    @Test fun `toSmf encodes multi-byte tick deltas`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 128, status = 0xC0, data1 = 5)),
            durationTicks = 128,
        )
        val smf = seq.toSmf()
        val track = 22
        assertEquals(0x81, smf[track + 7].toInt() and 0xFF)
        assertEquals(0x00, smf[track + 8].toInt() and 0xFF)
        assertEquals(0xC0, smf[track + 9].toInt() and 0xFF)
        assertEquals(5, smf[track + 10].toInt() and 0xFF)
    }

    @Test fun `toSmf encodes a five-byte tick delta`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0x10000000, status = 0xC0, data1 = 5)),
            durationTicks = 0x10000000,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0x81.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x00, 0xC0.toByte(), 5),
            smf.copyOfRange(TRACK_START, TRACK_START + 7),
        )
    }

    @Test fun `toSmf encodes an Int MAX duration as a five-byte VLQ`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xC0, data1 = 5)),
            durationTicks = Int.MAX_VALUE,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0x87.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F, 0xFF.toByte(), 0x2F, 0x00),
            smf.copyOfRange(smf.size - 8, smf.size),
        )
    }

    @Test fun `toSmf writes a meta payload larger than the initial buffer`() {
        val payload = ByteArray(300) { (it and 0x7F).toByte() }
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xFF, metaType = 0x01, data = payload)),
            durationTicks = 0,
        )
        val smf = seq.toSmf()
        assertContentEquals(byteArrayOf(0, 0xFF.toByte(), 0x01, 0x82.toByte(), 0x2C), smf.copyOfRange(TRACK_START, TRACK_START + 5))
        assertContentEquals(payload, smf.copyOfRange(TRACK_START + 5, TRACK_START + 5 + 300))
    }

    @Test fun `toSmf preserves non-tempo meta event payloads`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xFF, metaType = 0x01, data = "hi".encodeToByteArray())),
            durationTicks = 1,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xFF.toByte(), 0x01, 0x02, 'h'.code.toByte(), 'i'.code.toByte()),
            smf.copyOfRange(TRACK_START, 35),
        )
    }

    @Test fun `toSmf masks channel event data bytes to seven bits`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 0, status = 0x90, data1 = 0xE1, data2 = 0x1FF),
                MidiEvent(tick = 0, status = 0xC0, data1 = 0x1C5),
            ),
            durationTicks = 0,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(
                0, 0x90.toByte(), 0x61, 0x7F,
                0, 0xC0.toByte(), 0x45,
                0, 0xFF.toByte(), 0x2F, 0,
            ),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf writes empty payloads for meta and sysex events with no data`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 0, status = 0xFF, metaType = 0x01, data = null),
                MidiEvent(tick = 0, status = 0xF0, data = null),
            ),
            durationTicks = 0,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(
                0, 0xFF.toByte(), 0x01, 0,
                0, 0xF0.toByte(), 0,
                0, 0xFF.toByte(), 0x2F, 0,
            ),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf clamps a negative event tick to zero delta`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = -5, status = 0xC0, data1 = 1)),
            durationTicks = 10,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xC0.toByte(), 1, 0x0A, 0xFF.toByte(), 0x2F, 0),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf clamps a negative duration to a zero end delta`() {
        val seq = XmiSequence(
            events = listOf(MidiEvent(tick = 0, status = 0xC0, data1 = 1)),
            durationTicks = -5,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0, 0xC0.toByte(), 1, 0, 0xFF.toByte(), 0x2F, 0),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf clamps out-of-order ticks and duration shorter than the last event`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 10, status = 0xC0, data1 = 5),
                MidiEvent(tick = 5, status = 0xC0, data1 = 6),
            ),
            durationTicks = 8,
        )
        val smf = seq.toSmf()
        assertContentEquals(
            byteArrayOf(0x0A, 0xC0.toByte(), 5, 0x00, 0xC0.toByte(), 6, 0x00, 0xFF.toByte(), 0x2F, 0x00),
            smf.copyOfRange(TRACK_START, smf.size),
        )
    }

    @Test fun `toSmf strips embedded XMI tempo meta events and preserves channel and sysex events`() {
        val seq = XmiSequence(
            events = listOf(
                MidiEvent(tick = 0, status = 0xFF, metaType = 0x51, data = byteArrayOf(0x01, 0x02, 0x03)),
                MidiEvent(tick = 0, status = 0xB0, data1 = 7, data2 = 100),
                MidiEvent(tick = 10, status = 0xF0, data = byteArrayOf(0x7E, 0xF7.toByte())),
            ),
            durationTicks = 10,
        )
        val smf = seq.toSmf()
        // Only one FF 51 tempo event (the 120 BPM header we emit), not the stripped 01 02 03 one
        var tempoCount = 0
        for (i in 22 until smf.size - 2) {
            if (smf[i] == 0xFF.toByte() && smf[i + 1] == 0x51.toByte()) tempoCount++
        }
        assertEquals(1, tempoCount)
        assertContentEquals(
            byteArrayOf(
                0, 0xB0.toByte(), 0x07, 0x64,
                0x0A, 0xF0.toByte(), 0x02, 0x7E, 0xF7.toByte(),
            ),
            smf.copyOfRange(TRACK_START, 38),
        )
    }
}
