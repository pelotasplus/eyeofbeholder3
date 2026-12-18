package dev.pelotasplus.eob3.engine.gfx

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class DacTest {
    @Test fun `a set colour reads back six-bit and expands to 8 bits as (v shl 2) or (v shr 4)`() {
        val dac = Dac()
        dac.set(3, 63, 16, 1)
        assertEquals(listOf<Byte>(63, 16, 1), dac.rgb.slice(9..11))
        assertEquals(0xFFFF4104.toInt(), dac.argb(3))
        assertEquals(0xFF000000.toInt(), dac.argb(0))
        assertEquals(0xFF000000.toInt(), dac.argb(255))
        dac.set(4, 1, 2, 3)
        dac.set(4, 0, 0, 0)
        assertEquals(0xFF000000.toInt(), dac.argb(4))
        dac.set(5, 63, 63, 63)
        assertEquals(0xFFFFFFFF.toInt(), dac.argb(5))
        dac.set(6, 63, 0, 32)
        assertEquals(0xFFFF0082.toInt(), dac.argb(6))
        dac.set(7, 0, 0, 63)
        assertEquals(0xFF0000FF.toInt(), dac.argb(7))
    }

    @Test fun `set at the last index writes the final rgb bytes`() {
        val dac = Dac()
        dac.set(255, 63, 0, 1)
        assertEquals(listOf<Byte>(63, 0, 1), dac.rgb.slice(765..767))
        assertEquals(0xFFFF0004.toInt(), dac.argb(255))
    }

    @Test fun `argb expands known six-bit channels independently`() {
        val dac = Dac()
        for ((v, expanded) in listOf(0 to 0x00, 1 to 0x04, 32 to 0x82, 63 to 0xFF)) {
            dac.set(1, v, 0, 0)
            assertEquals((0xFF shl 24) or (expanded shl 16), dac.argb(1), "r=$v")
            dac.set(1, 0, v, 0)
            assertEquals((0xFF shl 24) or (expanded shl 8), dac.argb(1), "g=$v")
            dac.set(1, 0, 0, v)
            assertEquals((0xFF shl 24) or expanded, dac.argb(1), "b=$v")
        }
        dac.set(1, 63, 0, 1)
        assertEquals(0xFFFF0004.toInt(), dac.argb(1))
    }

    @Test fun `version bumps on a change and not on the same colour`() {
        val dac = Dac()
        val v0 = dac.version
        dac.set(255, 1, 2, 3)
        val v1 = dac.version
        assertEquals(v0 + 1, v1)
        dac.set(255, 1, 2, 3)
        assertEquals(v1, dac.version)
        dac.set(0, 0, 0, 0)
        assertEquals(v1, dac.version)
        dac.set(255, 1, 2, 4)
        assertEquals(v1 + 1, dac.version)
        dac.set(255, 1, 3, 4)
        assertEquals(v1 + 2, dac.version)
        dac.set(255, 2, 3, 4)
        assertEquals(v1 + 3, dac.version)
    }

    @Test fun `the DAC has a 768 byte RGB buffer`() {
        val dac = Dac()
        assertEquals(768, dac.rgb.size)
        assertContentEquals(ByteArray(Dac.COLOURS * 3), dac.rgb)
    }

    @Test fun `light_fade accepts the last DAC colour`() {
        val dac = Dac()
        dac.set(255, 10, 20, 30)
        dac.lightFade(255)
        for (i in 0 until Dac.COLOURS) {
            assertEquals(listOf<Byte>(10, 20, 30), dac.rgb.slice(i * 3..i * 3 + 2), "colour $i")
        }
    }

    @Test fun `untouched DAC colours are opaque black`() {
        val dac = Dac()
        for (i in 0 until Dac.COLOURS) assertEquals(0xFF000000.toInt(), dac.argb(i), "colour $i")
    }

    @Test fun `light_fade bumps the version when it changes colours`() {
        val dac = Dac()
        dac.set(0, 1, 2, 3)
        val before = dac.version
        dac.lightFade(0)
        // Entry 0 already holds (1,2,3), so set skips it and only the other 255 bump the version.
        assertEquals(before + Dac.COLOURS - 1, dac.version)
    }

    @Test fun `light_fade to the same colour twice leaves the version unchanged the second time`() {
        val dac = Dac()
        dac.set(0, 1, 2, 3)
        val before = dac.version
        dac.lightFade(0)
        val version = dac.version
        assertNotEquals(before, version)
        dac.lightFade(0)
        assertEquals(version, dac.version)
    }

    @Test fun `lightFade rejects an index outside 0 to 255 without changing the DAC`() {
        val dac = Dac()
        dac.set(5, 1, 2, 3)
        val before = dac.rgb.copyOf()
        val version = dac.version
        val low = assertFailsWith<VmFault> { dac.lightFade(-1) }
        assertEquals("colour -1 is not in 0..255", low.message)
        val high = assertFailsWith<VmFault> { dac.lightFade(256) }
        assertEquals("colour 256 is not in 0..255", high.message)
        assertEquals(before.toList(), dac.rgb.toList())
        assertEquals(version, dac.version)
    }

    @Test fun `a channel past six bits or an index past 255 is refused`() {
        val dac = Dac()
        dac.set(5, 1, 2, 3)
        val before = dac.rgb.copyOf()
        val version = dac.version
        val low = assertFailsWith<VmFault> { dac.set(-1, 0, 0, 0) }
        assertEquals("colour -1 is not in 0..255", low.message)
        val high = assertFailsWith<VmFault> { dac.set(256, 0, 0, 0) }
        assertEquals("colour 256 is not in 0..255", high.message)
        val channel = assertFailsWith<VmFault> { dac.set(0, 64, 0, 0) }
        assertEquals("colour 0 channels (64,0,0) are not in 0..63", channel.message)
        val red = assertFailsWith<VmFault> { dac.set(0, -1, 0, 0) }
        assertEquals("colour 0 channels (-1,0,0) are not in 0..63", red.message)
        val green = assertFailsWith<VmFault> { dac.set(0, 0, -1, 0) }
        assertEquals("colour 0 channels (0,-1,0) are not in 0..63", green.message)
        val greenHigh = assertFailsWith<VmFault> { dac.set(0, 0, 64, 0) }
        assertEquals("colour 0 channels (0,64,0) are not in 0..63", greenHigh.message)
        val blue = assertFailsWith<VmFault> { dac.set(0, 0, 0, -1) }
        assertEquals("colour 0 channels (0,0,-1) are not in 0..63", blue.message)
        val blueHigh = assertFailsWith<VmFault> { dac.set(0, 0, 0, 64) }
        assertEquals("colour 0 channels (0,0,64) are not in 0..63", blueHigh.message)
        val lowArg = assertFailsWith<VmFault> { dac.argb(-1) }
        assertEquals("colour -1 is not in 0..255", lowArg.message)
        val highArg = assertFailsWith<VmFault> { dac.argb(256) }
        assertEquals("colour 256 is not in 0..255", highArg.message)
        assertEquals(
            "colour 5 channels (64,0,0) are not in 0..63",
            assertFailsWith<VmFault> { dac.set(5, 64, 0, 0) }.message,
        )
        assertEquals(
            "colour 300 is not in 0..255",
            assertFailsWith<VmFault> { dac.set(300, 0, 0, 0) }.message,
        )
        assertEquals(before.toList(), dac.rgb.toList())
        assertEquals(version, dac.version)
    }

    @Test fun `set changes only the target colour`() {
        val dac = Dac()
        dac.set(1, 1, 2, 3)
        val before = dac.rgb.copyOf()
        dac.set(2, 9, 8, 7)
        assertEquals(listOf<Byte>(1, 2, 3), dac.rgb.slice(3..5))
        assertEquals(listOf<Byte>(9, 8, 7), dac.rgb.slice(6..8))
        for (i in dac.rgb.indices) if (i !in 6..8) assertEquals(before[i], dac.rgb[i], "byte $i")
    }

    @Test fun `setting black on a fresh DAC leaves the version at zero`() {
        val dac = Dac()
        dac.set(0, 0, 0, 0)
        assertEquals(0L, dac.version)
    }

    @Test fun `DAC has 256 colours`() {
        assertEquals(256, Dac.COLOURS)
    }

    @Test fun `setting black back from a colour updates argb and version`() {
        val dac = Dac()
        dac.set(0, 1, 2, 3)
        val version = dac.version
        dac.set(0, 0, 0, 0)
        assertEquals(0xFF000000.toInt(), dac.argb(0))
        assertEquals(version + 1, dac.version)
    }

    @Test fun `set last colour white expands to white argb`() {
        val dac = Dac()
        dac.set(255, 63, 63, 63)
        assertEquals(0xFFFFFFFF.toInt(), dac.argb(255))
    }

    @Test fun `argb expands green channel max`() {
        val dac = Dac()
        dac.set(3, 0, 63, 0)
        assertEquals(0xFF00FF00.toInt(), dac.argb(3))
    }

    @Test fun `lightFade of default colour zero copies black to others`() {
        val dac = Dac()
        dac.set(1, 1, 2, 3)
        dac.lightFade(0)
        assertEquals(0xFF000000.toInt(), dac.argb(1))
    }
}
