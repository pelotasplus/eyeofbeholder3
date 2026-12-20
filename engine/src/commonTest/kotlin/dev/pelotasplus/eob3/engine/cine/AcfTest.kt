package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.ResFormatException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AcfTest {
    @Test fun `each instruction is as long as its first byte says`() {
        val bytes = Le()
            .bytes(6, 0x14, 21, 2, 15, 63)
            .bytes(2, 0x15)
            .bytes(4, 0x64).u16(1)
            .bytes(2, 0x05)
            .bytes(4, 0x06).u16(41)
            .bytes(6, 0x28).u16(1).u16(5)
            .bytes(8, 0x2A).u16(1).u16(3).u16(-4)
            .bytes(4, 0x29).u16(1)
            .bytes(2, 0x2B)
            .bytes(4, 0x3C).u16(15)
            .bytes(6, 0x5A).u16(1).u16(8)
            .bytes(14, 0x3F).u16(0).u16(255).u16(4).u16(8).u16(12).u16(14)
            .bytes(6, 0x40).u16(1).u16(15)
            .bytes(6, 0x08).u16(10).u16(1)
            .bytes(8, 0x01).u16(0).u16(21).u16(0xD928)
            .bytes(2, 0x00)
            .toByteArray()
        assertEquals(
            listOf(
                AcfOp.SetColour(2, r = 21, g = 63, b = 15),
                AcfOp.ApplyPalette,
                AcfOp.PlayMusic(1),
                AcfOp.NextFrame,
                AcfOp.Wait(41),
                AcfOp.LoadPicture(slot = 1, picture = 5),
                AcfOp.Place(slot = 1, x = 3, y = -4),
                AcfOp.Free(slot = 1),
                AcfOp.Present,
                AcfOp.Dissolve(units = 15),
                AcfOp.Dissolve(units = 8),
                AcfOp.FadeTo(first = 0, last = 255, r = 1, g = 2, b = 3, units = 14),
                AcfOp.FadeToPalette(palette = 1, units = 15),
                AcfOp.DriverCall(code = 10, thenWait = 1),
                AcfOp.Segment(0, frames = 21),
                AcfOp.End,
            ),
            decodeAcf(bytes),
        )
    }

    @Test fun `an op the player does not know keeps its number and arguments`() {
        assertEquals(listOf(AcfOp.Other(0x5B, listOf(2, 16))), decodeAcf(Le().bytes(6, 0x5B).u16(2).u16(16).toByteArray()))
    }

    @Test fun `a length too short for its op is rejected`() {
        assertFailsWith<ResFormatException> { decodeAcf(byteArrayOf(1, 0x05)) }
    }

    @Test fun `an instruction running past the end is rejected`() {
        assertFailsWith<ResFormatException> { decodeAcf(byteArrayOf(6, 0x28, 0, 0)) }
    }
}
